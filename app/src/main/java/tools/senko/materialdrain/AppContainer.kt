package tools.senko.materialdrain

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import tools.senko.materialdrain.auth.SessionManager
import tools.senko.materialdrain.download.DownloadManager
import tools.senko.materialdrain.hosts.HostHealth
import tools.senko.materialdrain.provider.ProviderConfigStore
import tools.senko.materialdrain.provider.api.Credentials
import tools.senko.materialdrain.provider.importBundledPixeldrainConfig
import tools.senko.materialdrain.provider.refreshBundledPixeldrainConfig
import tools.senko.materialdrain.ui.media.HostRequestAuth
import tools.senko.materialdrain.provider.ProviderRegistry
import tools.senko.materialdrain.provider.ProviderUpdater
import tools.senko.materialdrain.provider.pixeldrain.PixeldrainStorageProvider
import tools.senko.materialdrain.provider.pixeldrain.internal.PixeldrainHttpClient
import tools.senko.materialdrain.provider.pixeldrain.internal.PixeldrainUserApi
import tools.senko.materialdrain.search.AppSearchHosts
import tools.senko.materialdrain.search.GlobalSearch
import tools.senko.materialdrain.settings.AppSettings
import tools.senko.materialdrain.transfer.TransferRegistry

/**
 * Manual dependency container, shared by the whole process so that the ViewModels and the UI always
 * see the same HTTP clients and the same [SessionManager].
 */
class AppContainer private constructor(application: Application) {
    val sessionManager = SessionManager(application)

    /** Pixeldrain stays the hardcoded default. This is the one place its HTTP client is created. */
    val pixeldrainProvider = PixeldrainStorageProvider(
        apiKeyProvider = { sessionManager.currentApiKey() },
        // The headers of its calls in the log, in a debug build only
        httpClient = PixeldrainHttpClient(logRequests = BuildConfig.DEBUG)
    )

    // Login is the one thing that stays Pixeldrain-only (it's the account of the built-in host), everything else
    // goes through the active StorageProvider
    val userApi: PixeldrainUserApi = pixeldrainProvider.userApi

    val transferRegistry = TransferRegistry(application)
    val appSettings = AppSettings(application)

    /** Custom hosts configured in Advanced settings (Nextcloud/WebDAV, S3, or a generic REST config). */
    val providerConfigStore = ProviderConfigStore(application)
    val providerRegistry = ProviderRegistry(providerConfigStore, pixeldrainProvider) { Credentials(apiKey = sessionManager.currentApiKey()) }

    /** The client of the API, media players stream over it too so they reuse its connections. */
    val okHttpClient get() = pixeldrainProvider.okHttpClient

    /** The backups made and opened in Settings, Backups. */
    val backupStore = tools.senko.materialdrain.backup.BackupStore(application, appSettings, providerConfigStore)

    /** Checks and applies updates of configs that have an update URL. */
    val providerUpdater = ProviderUpdater(
        resources = application.resources,
        store = providerConfigStore,
        baseClient = okHttpClient,
        appVersion = application.packageManager.getPackageInfo(application.packageName, 0).longVersionCode.toInt()
    )

    /** Work which belongs to the process rather than to a screen. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The snackbar messages of the ViewModels, see UiMessages. */
    val uiMessages = UiMessages()

    /** Locks the app behind a fingerprint, face or screen lock, when the setting is on. */
    val appLock = tools.senko.materialdrain.auth.AppLock(appSettings, uiMessages)

    /** Starts the app fresh after a long time away (Look and feel, Start fresh after). */
    val awayReset = tools.senko.materialdrain.settings.AwayReset(appSettings)

    /** Files another app shared with Materialdrain, waiting for the screen they go into (see App.kt's sharedUpload). */
    val pendingShares = kotlinx.coroutines.flow.MutableStateFlow<List<android.net.Uri>>(emptyList())

    /** A link, a shortcut or shared text the app was opened with, waiting for the screen (and the unlock), see PendingOpen. */
    val pendingOpen = kotlinx.coroutines.flow.MutableStateFlow<PendingOpen?>(null)


    /** Files which were changed, so the screens showing them reload, see ContentChanges. */
    val contentChanges = ContentChanges()

    /** Downloads into the device's Downloads folder, for every screen, see DownloadManager. */
    val downloadManager = DownloadManager(application, providerRegistry, providerConfigStore, transferRegistry, uiMessages, appSettings)

    /** What the app would load by itself waits to be asked for, when it's on, see DataSaver. */
    val dataSaver = tools.senko.materialdrain.settings.DataSaver(application, appSettings, appScope)

    /** Newer versions of the app, from its GitHub releases (Settings → About, and the check on opening). */
    val appUpdates = tools.senko.materialdrain.update.AppUpdates(application, appSettings, uiMessages, holdBackground = { dataSaver.active.value })

    /** Whether each host answers, for the host switcher. With the data saver, only when asked (see HostHealth.checkAll). */
    val hostHealth = HostHealth(application, providerConfigStore, appScope, holdBackground = { dataSaver.holdHostChecks.value })

    /** The search through every page of a host, or of every host (Settings, Search), see GlobalSearch. */
    val globalSearch = GlobalSearch(appScope, AppSearchHosts(providerRegistry, providerConfigStore, sessionManager, appSettings, hostHealth))

    /** What the search has found is looked up again once it may have changed, and let go of when memory is short. */
    private fun keepSearchFresh(application: Application) {
        appScope.launch { contentChanges.changes.collect { globalSearch.forget(providerConfigStore.activeProviderId.value) } }
        appScope.launch { contentChanges.folderChanges.collect { globalSearch.forget(it) } }
        appScope.launch { sessionManager.apiKey.drop(1).collect { globalSearch.forget() } }
        // A host's config or login; not another host only being made the active one
        appScope.launch {
            var active = providerConfigStore.activeProviderId.value
            providerConfigStore.changes.drop(1).collect {
                val now = providerConfigStore.activeProviderId.value
                if (now == active) globalSearch.forget()
                active = now
            }
        }
        application.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) globalSearch.trim()
            }
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = globalSearch.trim()
        })
    }

    init {
        keepSearchFresh(application)
        importBundledPixeldrainConfig(application, providerConfigStore)
        refreshBundledPixeldrainConfig(application, providerConfigStore)
        // Planned when the setting is turned on, but a device restored from a backup has only the setting
        if (appSettings.checkUpdatesInBackground.value) tools.senko.materialdrain.update.UpdateWorker.schedule(application, true)
        // The image loader of the whole app, with album covers and video frames read out of the files as their thumbnails
        // (see MediaCovers), and GIFs and animated WebP moving wherever they're shown (see AnimatedImages)
        // A thumbnail's read timeout, which the API's client goes without for long downloads, so a stalled one gives up
        val thumbnailClient = okHttpClient.newBuilder().readTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build()
        coil3.SingletonImageLoader.setSafe {
            coil3.ImageLoader.Builder(application)
                .components {
                    // The API's own client, sharing its connections and threads: thumbnails reuse the HTTP/2 connection the
                    // app already has open to the host instead of opening their own. A thumbnail on disk is shown from
                    // there, whatever the host's cache headers say (Coil's default): a file's thumbnail doesn't change
                    // unless the file does, and a changed file has its own cache key (see FileIcon)
                    add(coil3.network.okhttp.OkHttpNetworkFetcherFactory(callFactory = { thumbnailClient }))
                    add(tools.senko.materialdrain.ui.media.MediaCovers.Factory(application))
                    add(tools.senko.materialdrain.ui.media.AnimatedImages.Factory())
                }
                .build()
        }
        // Thumbnails of files on SMB shares are made on this device, and kept here between runs
        tools.senko.materialdrain.provider.smb.SmbContentServer.cacheDir = java.io.File(application.cacheDir, "smb-thumbnails")
        // Song covers and tags and video frames, read by the media framework, come through it too (see HttpMediaDataSource)
        HostRequestAuth.client = thumbnailClient
        HostRequestAuth.headersFor = { url ->
            providerRegistry.resolve(providerConfigStore.activeProviderId.value).requestHeaders(url)
        }
        // Auto-update happens at app start only (at most once a day per config), there's no background job. With the data
        // saver it waits for "Check all for updates" on the hosts' page
        if (!dataSaver.holdConfigUpdates.value) appScope.launch { providerUpdater.runAutoUpdates() }
    }

    /**
     * Owner for the ViewModels which run uploads and downloads. Being tied to the process instead of the
     * activity, they (and the transfers in their scope) survive the activity being closed while a
     * transfer is running in the background.
     */
    val transferViewModelStoreOwner: ViewModelStoreOwner = object : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        fun get(application: Application): AppContainer =
            instance ?: synchronized(this) {
                instance ?: AppContainer(application).also { instance = it }
            }
    }
}
