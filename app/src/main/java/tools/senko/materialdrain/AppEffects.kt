package tools.senko.materialdrain

import kotlinx.coroutines.flow.first
import tools.senko.materialdrain.provider.api.FileList
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import tools.senko.materialdrain.download.openDownloadedFile
import tools.senko.materialdrain.files.FilesViewModel
import tools.senko.materialdrain.provider.PIXELDRAIN_PROVIDER_ID
import tools.senko.materialdrain.browser.SharedUpload
import tools.senko.materialdrain.lists.ListViewModel
import tools.senko.materialdrain.upload.UploadViewModel

/** How often the hosts are checked while the app is in front, see HostHealth. */
private const val HOST_RECHECK_MILLIS = 3 * 60_000L

/**
 * Ask for the notification permission (Android 13+) the first time a transfer runs. Transfers work without it,
 * the progress notification is just not shown.
 */
@Composable
internal fun AskForNotifications(appContainer: AppContainer) {
    val context = LocalContext.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { }
    )
    // Only whether any transfer runs matters here: a progress tick must not recompose the whole screen
    val hasActiveTransfers by remember {
        appContainer.transferRegistry.active.map { it.isNotEmpty() }.distinctUntilChanged()
    }.collectAsState(initial = false)
    LaunchedEffect(hasActiveTransfers) {
        if (hasActiveTransfers && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            if (!appContainer.appSettings.askedNotificationPermission) {
                appContainer.appSettings.askedNotificationPermission = true
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

/**
 * Every host is checked ahead of time, so the switcher knows which ones answer before it's opened: every few minutes
 * while the app is in front (HostHealth also checks them when the network changes), and a host that was added or
 * whose address changed right away
 */
@Composable
internal fun CheckHosts(appContainer: AppContainer, configChanges: Int) {
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                appContainer.hostHealth.checkAll()
                delay(HOST_RECHECK_MILLIS)
            }
        }
    }
    LaunchedEffect(configChanges) { appContainer.hostHealth.checkAll() }
}

/**
 * Files shared from another app (or picked with the Upload shortcut, see uploadPicker) wait for the screen they go
 * into, whichever the user goes to: a bar at the bottom of the browse screens uploads them there, into the folder
 * that's open or as new files of the host (see DestinationBar). A host with only an Upload tab, which has no other
 * place for them, takes them there as picked files. Nothing uploads before the button is pressed, nor while the app
 * is locked, which covers the screens
 */
@Composable
internal fun rememberSharedUpload(
    appContainer: AppContainer,
    navigator: AppNavigator,
    hostTabs: HostTabs,
    uploadViewModel: UploadViewModel,
    filesViewModel: FilesViewModel,
    listViewModel: ListViewModel
): SharedUpload? {
    val context = LocalContext.current
    val navBarOrder = hostTabs.tabs
    fun tabOf(screen: Screen): Tab? = hostTabs.tabOf(screen, navigator.tabId)
    val pendingShares by appContainer.pendingShares.collectAsState()
    val appLocked by appContainer.appLock.locked.collectAsState()
    val uploadOnlyHost = navBarOrder.isNotEmpty() && navBarOrder.none { it.screen == Screen.Files || it.screen == Screen.Filesystem }
    LaunchedEffect(pendingShares, appLocked, uploadOnlyHost) {
        if (pendingShares.isEmpty() || appLocked) return@LaunchedEffect
        if (uploadOnlyHost) {
            val uris = pendingShares
            appContainer.pendingShares.value = emptyList()
            tabOf(Screen.Upload)?.let(navigator::selectTab)
            uploadViewModel.onFilesSelected(uris, context)
        } else if (navigator.screen !in setOf(Screen.Files, Screen.Filesystem, Screen.Lists)) {
            // Opened on a page without the bar (the settings, a file's details): to the first place that takes them
            navBarOrder.firstOrNull { it.screen == Screen.Files || it.screen == Screen.Filesystem }?.let(navigator::selectTab)
        }
    }
    // The Upload shortcut and tile, on a host without an Upload tab: the files picked wait as shared ones do
    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) appContainer.pendingShares.value = uris
    }
    // A link, a shortcut or shared text (see PendingOpen), also once the app is unlocked. A Pixeldrain link opens on the
    // built-in Pixeldrain, whichever host is active
    val pendingOpen by appContainer.pendingOpen.collectAsState()
    LaunchedEffect(pendingOpen, appLocked) {
        val open = pendingOpen ?: return@LaunchedEffect
        if (appLocked) return@LaunchedEffect
        appContainer.pendingOpen.value = null
        when (open) {
            // Upload where the host has no Upload tab: the files are picked, then wait for their place as shared ones do
            is PendingOpen.ToScreen -> if (open.screen == Screen.Upload && tabOf(Screen.Upload) == null) {
                uploadPicker.launch("*/*")
            } else {
                tabOf(open.screen)?.let(navigator::selectTab) ?: navigator.navigateTo(open.screen)
            }
            is PendingOpen.PixeldrainFile -> {
                appContainer.providerConfigStore.setActive(PIXELDRAIN_PROVIDER_ID)
                filesViewModel.setNeighbours(emptyList(), byNode = false)
                filesViewModel.fetchFileInfo(open.id)
                navigator.navigateTo(Screen.FileDetail)
            }
            is PendingOpen.PixeldrainList -> {
                appContainer.providerConfigStore.setActive(PIXELDRAIN_PROVIDER_ID)
                // Its title and count come with its files
                listViewModel.openList(FileList(id = open.id, title = "", fileCount = 0, canEdit = false))
                navigator.navigateTo(Screen.Lists)
            }
            // Shared text: on an upload-only host, into its Upload tab's text; elsewhere a text file, which waits for its
            // place as shared files do
            is PendingOpen.Text -> if (tabOf(Screen.Upload) != null && uploadOnlyHost) {
                uploadViewModel.onTextToUploadChanged(open.text)
                tabOf(Screen.Upload)?.let(navigator::selectTab)
            } else {
                appContainer.pendingShares.value = listOf(sharedTextFile(context, open.text))
            }
        }
    }
    return pendingShares.takeIf { it.isNotEmpty() && !uploadOnlyHost }?.let { uris ->
        SharedUpload(
            uris,
            onSent = { appContainer.pendingShares.value = emptyList() },
            onCancel = { appContainer.pendingShares.value = emptyList() }
        )
    }
}

/**
 * The ViewModels' messages for the snackbar, one after another (see UiMessages), those of the app's texts read in
 * its language when they're shown
 */
@Composable
internal fun ShowMessages(appContainer: AppContainer, snackbarHostState: SnackbarHostState) {
    val context = LocalContext.current
    val resources = LocalResources.current
    LaunchedEffect(Unit) {
        appContainer.uiMessages.messages.collect { message ->
            val result = snackbarHostState.showSnackbar(
                message.textRes?.let { resources.getString(it) } ?: message.text,
                actionLabel = message.action?.let { resources.getString(it.labelRes) },
                duration = if (message.long) SnackbarDuration.Long else SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                when (val action = message.action) {
                    is UiMessageAction.OpenDownload -> openDownloadedFile(context, action.download)
                    is UiMessageAction.Undo -> action.undo()
                    is UiMessageAction.Retry -> action.retry()
                    null -> Unit
                }
            }
        }
    }
}
