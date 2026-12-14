package tools.senko.materialdrain.filesystem

import tools.senko.materialdrain.provider.api.StorageRef
import tools.senko.materialdrain.files.isInArchive
import tools.senko.materialdrain.files.browseOf
import tools.senko.materialdrain.files.ArchivePath
import tools.senko.materialdrain.files.ArchiveIndexes
import tools.senko.materialdrain.provider.api.ErrorCodes
import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import tools.senko.materialdrain.ContentChanges
import tools.senko.materialdrain.UiMessages
import tools.senko.materialdrain.auth.SessionManager
import tools.senko.materialdrain.files.filteredAndSortedOf
import tools.senko.materialdrain.provider.PIXELDRAIN_PROVIDER_ID
import tools.senko.materialdrain.provider.ProviderConfigStore
import tools.senko.materialdrain.provider.ProviderRegistry
import tools.senko.materialdrain.provider.api.ApiResponse
import tools.senko.materialdrain.provider.forDisplay
import tools.senko.materialdrain.provider.api.BrowseOps
import tools.senko.materialdrain.provider.api.ProviderError
import tools.senko.materialdrain.provider.api.ProviderKind
import tools.senko.materialdrain.provider.api.ProviderLog
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageProvider
import tools.senko.materialdrain.settings.AppSettings
import tools.senko.materialdrain.settings.isSearchIndex
import tools.senko.materialdrain.transfer.TransferInfo
import tools.senko.materialdrain.transfer.TransferKind
import tools.senko.materialdrain.transfer.TransferOutcome
import tools.senko.materialdrain.transfer.TransferRegistry
import tools.senko.materialdrain.transfer.TransferSpeedTracker
import tools.senko.materialdrain.transfer.estimateEtaSeconds
import tools.senko.materialdrain.util.readContentUriInfo
import tools.senko.materialdrain.R
import androidx.annotation.PluralsRes

private const val TAG_FS_VM = "FilesystemViewModel"
/** How many folders are listed at once while indexing the folder tree: quick, without flooding the host. */
private const val TREE_INDEX_PARALLEL_LISTINGS = 4
/** How often the folder tree index shows what it has found so far while it's still going. */
private const val TREE_INDEX_PUBLISH_MS = 250L
const val FILESYSTEM_ROOT_PATH = "me"

data class FilesystemUiState(
    val hostName: String = "",
    // Loading from the start: until the tab is first shown and lists its folder, it has nothing to show, which isn't empty
    val isLoading: Boolean = true,
    val currentPath: String = "",
    /** Whether [currentPath] was opened by the user (a folder, a crumb, up): only those slide in, see BrowserContent */
    val openedByUser: Boolean = false,
    val pathSegments: List<PathSegment> = emptyList(), // Name and full path for breadcrumbs
    val children: List<StorageNode> = emptyList(),
    val canWrite: Boolean = false,
    val canDelete: Boolean = false,
    val canImport: Boolean = false,
    val errorMessage: String? = null,
    val apiKeyMissingError: Boolean = false,
    val apiKey: String = "", // Exposed API Key, only the built-in Pixeldrain needs it

    // Modifications (create folder, rename, move, delete, import); their outcome goes to the snackbar (see UiMessages)
    val isModifying: Boolean = false,

    // Uploads into the current directory (their progress is FilesystemViewModel.uploadProgress)
    val pendingUpload: PendingFilesystemUpload? = null, // Waiting for the user to confirm overwriting existing files

    // The pixeldrain search index is useless to nearly everyone, hidden unless the user turns that off in the settings
    val hideSearchIndex: Boolean = true,

    // Filtering state; reset whenever the folder changes
    val filterQuery: String = ""
) {
    /**
     * [children] without the entries which are hidden by the settings. Computed once per state, so the screen gets the same
     * list between recompositions (a new list each time would restart everything which depends on it).
     */
    val visibleChildren: List<StorageNode> by lazy {
        if (hideSearchIndex) children.filterNot { it.isSearchIndex() } else children
    }
}

/**
 * Everything found so far under [root] (the folder the search was opened in) and all its subfolders, for the search to
 * match against. Filled in level by level while [done] is false: the folders closest to [root] come first.
 */
data class FolderTreeIndex(
    val root: String,
    val nodes: List<StorageNode> = emptyList(),
    val foldersScanned: Int = 0,
    val foldersFailed: Int = 0,
    val done: Boolean = false
)

data class PathSegment(
    val name: String,
    val fullPath: String
)

/** @param lastModifiedMillis when the file was last changed on the device, for uploading in that order */
data class FilesystemUploadItem(val uri: Uri, val name: String, val sizeBytes: Long?, val lastModifiedMillis: Long? = null)

/**
 * An archive to open as a folder, by its [ref] on the host. Opened again later ([openedAt]) it's another one, so it starts
 * at its top.
 */
data class OpenArchive(val ref: StorageRef, val name: String, val openedAt: Long = System.currentTimeMillis())

/**
 * Files picked to go into the folder [dir], waiting for what to do with the ones whose name it already has
 * ([conflictingNames], of all its [existingNames]).
 */
data class PendingFilesystemUpload(
    val dir: String,
    val items: List<FilesystemUploadItem>,
    val conflictingNames: List<String>,
    val existingNames: List<String>
)

data class FilesystemUploadProgress(
    val currentFileName: String,
    val currentIndex: Int,
    val totalFiles: Int,
    val uploadedBytes: Long,
    val totalBytes: Long?,
    val bytesPerSecond: Long = 0L,
    val etaSeconds: Long? = null
)

/**
 * The universal file browser: folders, files, upload, rename, move, delete. Everything goes through
 * [StorageProvider.browse], so a host with the BROWSE capability shows here with the actions its capabilities and
 * permissions allow.
 *
 * One of these per Filesystem tab of a host (see [bind]): a host can have several, each with its own root, and each
 * keeps its own folder, listing and upload, so switching between them (or to another host and back) shows each where it
 * was at once. Only the tab on screen ([show]) loads anything; one that isn't catches up when it's shown again.
 */
class FilesystemViewModel(
    private val application: Application,
    private val registry: ProviderRegistry,
    private val configStore: ProviderConfigStore,
    private val sessionManager: SessionManager,
    private val transfers: TransferRegistry,
    private val appSettings: AppSettings,
    private val messages: UiMessages,
    contentChanges: ContentChanges
) : ViewModel() {

    /** Said when Pixeldrain needs a login or an API key and has neither. */
    private val apiKeyMissing: String get() = application.getString(R.string.browser_log_in_or_add_an)

    private val _uiState = MutableStateFlow(FilesystemUiState())
    val uiState: StateFlow<FilesystemUiState> = _uiState.asStateFlow()

    private val _displayedChildren = MutableStateFlow<List<StorageNode>>(emptyList())
    /** [FilesystemUiState.visibleChildren], filtered and sorted by the shared sort order. Folders always come first. */
    val displayedChildren: StateFlow<List<StorageNode>> = _displayedChildren.asStateFlow()

    private val _displayedPath = MutableStateFlow("")
    /** The folder [displayedChildren] are of: they come a moment after a folder is opened, as they're sorted first. */
    val displayedPath: StateFlow<String> = _displayedPath.asStateFlow()

    private val _uploadProgress = MutableStateFlow<FilesystemUploadProgress?>(null)
    /**
     * The upload into the current folder, null when none runs. Kept out of [uiState]: it changes with every progress tick,
     * and the screens which only read the UI state shouldn't be redrawn for each of those.
     */
    val uploadProgress: StateFlow<FilesystemUploadProgress?> = _uploadProgress.asStateFlow()

    private var uploadJob: Job? = null

    // --- Searching the folder tree ---

    private val _treeIndex = MutableStateFlow<FolderTreeIndex?>(null)
    /** What [indexFolderTree] has found; null when it hasn't run since the last change. */
    val treeIndex: StateFlow<FolderTreeIndex?> = _treeIndex.asStateFlow()
    private var treeIndexJob: Job? = null
    // The listings of the folders seen, by path: a search opened again (or from a folder already crawled) reuses them
    // instead of listing everything again. Of this tab's host only, and dropped whenever something may have changed
    private val folderCache = ConcurrentHashMap<String, List<StorageNode>>()

    /** A folder as it was listed the last time: shown at once when it's opened again, while it's listed anew. */
    private class ListedFolder(val children: List<StorageNode>, val canWrite: Boolean, val canDelete: Boolean)
    // By path, of this tab's host; dropped with folderCache, whenever something may have changed
    private val listedFolders = ConcurrentHashMap<String, ListedFolder>()
    private var listingJob: Job? = null
    private val speedTracker = TransferSpeedTracker()
    private var nextTransferNumber = 0

    // ---- The host and tab this browser is for (see bind) ----

    private var hostId: String = configStore.activeProviderId.value
    private var tabId: String = DEFAULT_TAB_ID
    /** The tab's own root under the host's top, "" for the whole host (see ScreenConfig.root). */
    private var tabRoot: String = ""
    private var bound = false
    /** The archive this is the browser of instead, opened from a file that's in no folder (see [bindArchive]); null for a tab. */
    private var boundArchive: OpenArchive? = null
    /** The folder to open once the host is loaded, instead of the one last open: an archive opened before the tab was. */
    private var openFirst: String? = null
    /** Whether the tab is on screen: only then is anything loaded. */
    private var shown = false
    /** Something changed while the tab wasn't on screen; when it's shown again, the host is loaded again or the folder refreshed. */
    private var pendingReload = true
    private var pendingRefresh = false

    /**
     * Makes this the browser of [tabId] on the host [hostId], rooted at [root] (see ScreenConfig.root); only the first
     * call counts, a browser stays with its tab. Nothing is loaded until it's [show]n.
     */
    fun bind(hostId: String, tabId: String, root: String) {
        if (bound) return
        bound = true
        this.hostId = hostId
        this.tabId = tabId
        this.tabRoot = root.trim().trim('/')
    }

    /**
     * Makes this the browser of one archive on the host [hostId], with the archive's top as its root: one opened from the
     * Files or Lists tab, whose files are in no folder. Called again with another, it starts over with that one.
     */
    fun bindArchive(hostId: String, archive: OpenArchive) {
        if (boundArchive == archive) return
        bound = true
        boundArchive = archive
        this.hostId = hostId
        listingJob?.cancel()
        forgetFolders()
        val root = ArchivePath(archive.ref, "").path
        _uiState.value = FilesystemUiState(currentPath = root, pathSegments = generatePathSegments(root, provider()), isLoading = true, hideSearchIndex = _uiState.value.hideSearchIndex)
        pendingReload = true
        pendingRefresh = false
        if (shown) show()
    }

    /** Opens [archive], which is in one of this tab's folders, as a folder: at once, or when the tab is next shown. */
    fun openArchive(archive: StorageRef) {
        val path = ArchivePath(archive, "").path
        if (pendingReload) openFirst = path else fetchPathContent(path, byUser = true)
    }

    /** The tab is on screen: it loads what it hasn't yet, or what changed since it was last shown. */
    fun show() {
        shown = true
        when {
            pendingReload -> loadHost()
            pendingRefresh -> refreshCurrentPath()
        }
        pendingReload = false
        pendingRefresh = false
    }

    /** The tab left the screen: changes from now on wait until it's shown again. */
    fun hide() {
        shown = false
    }

    /** Where the folder open in this tab is kept: the host's id for its usual tab, as it always was, else with the tab's. */
    private val pathKey: String get() = if (tabId == DEFAULT_TAB_ID && tabRoot.isEmpty()) hostId else "$hostId#$tabId"

    init {
        viewModelScope.launch {
            appSettings.hideSearchIndex.collect { hide -> _uiState.update { it.copy(hideSearchIndex = hide) } }
        }
        // The host's config or credentials changed: the folders are listed again, now if the tab is on screen. Another host
        // being made the active one changes nothing for this tab's own host
        viewModelScope.launch {
            configStore.changes.drop(1).collect {
                ArchiveIndexes.forget(hostId)
                if (shown && configStore.activeProviderId.value == hostId) loadHost() else pendingReload = true
            }
        }
        // A login, a logout or a saved API key: the folders are listed again with it
        viewModelScope.launch {
            sessionManager.apiKey.drop(1).collect {
                ArchiveIndexes.forget(hostId)
                if (shown) loadHost() else pendingReload = true
            }
        }
        // Back after a long time away: the tab's root again, as its saved folder is forgotten (see AwayReset)
        viewModelScope.launch {
            appSettings.freshStartAt.drop(1).collect {
                if (!bound) return@collect
                if (shown) loadHost() else pendingReload = true
            }
        }
        // Files deleted or added to a folder from another screen: the folder shown may have changed
        viewModelScope.launch {
            contentChanges.changes.collect { if (shown) refreshCurrentPath() else pendingRefresh = true }
        }

        // Recomputes displayedChildren whenever the folder's contents, the filter, or the shared sorting changes
        viewModelScope.launch {
            filteredAndSortedOf(
                uiState.map { it.currentPath to it.visibleChildren },
                uiState.map { it.filterQuery },
                appSettings.sortField,
                appSettings.sortAscending,
                directoriesFirst = appSettings.foldersFirst
            ).collect { (path, sortedAndFiltered) ->
                _displayedChildren.value = sortedAndFiltered
                _displayedPath.value = path
            }
        }
    }

    fun onFilterQueryChanged(query: String) {
        _uiState.update { it.copy(filterQuery = query) }
    }

    /** The host of this tab (see [bind]), which need not be the active one. */
    private fun provider(): StorageProvider = registry.resolve(hostId)

    /** The host's folders, and those inside its archives (see ArchiveBrowse); null when it has neither. */
    private fun browse(): BrowseOps? = browseOf(provider(), application.resources)

    /**
     * The top of this tab: the provider's own root (Pixeldrain's "me" bucket, a config's browse_root) and, under it, the
     * tab's root when it has one.
     */
    private fun rootPath(provider: StorageProvider): String {
        boundArchive?.let { return ArchivePath(it.ref, "").path }
        if (tabRoot.isEmpty()) return provider.rootPath
        val base = provider.rootPath.trim('/')
        return if (base.isEmpty()) tabRoot else "$base/$tabRoot"
    }

    /** Whether [path] is the tab's top or a folder under it. */
    private fun isWithinRoot(path: String, root: String): Boolean =
        root.trim('/').isEmpty() || path == root || path.startsWith(root.trimEnd('/') + "/")

    /** Lists the host from scratch, at the folder last open in this tab: when it's first shown, or the host changed. */
    private fun loadHost() {
        forgetFolders()
        val provider = provider()
        val apiKey = if (provider.kind == ProviderKind.PIXELDRAIN) sessionManager.currentApiKey() else ""
        _uiState.update {
            it.copy(
                hostName = provider.displayName,
                apiKey = apiKey,
                apiKeyMissingError = provider.kind == ProviderKind.PIXELDRAIN && apiKey.isBlank(),
                errorMessage = if (provider.kind == ProviderKind.PIXELDRAIN && apiKey.isBlank()) apiKeyMissing else null,
                isLoading = if (provider.kind == ProviderKind.PIXELDRAIN && apiKey.isBlank()) false else it.isLoading,
                canWrite = false,
                canDelete = false
            )
        }
        if (provider.browse == null && boundArchive == null) {
            _uiState.update { it.copy(isLoading = false, errorMessage = application.getString(R.string.filesystem_this_host_can_t_browse)) }
        } else if (provider.kind != ProviderKind.PIXELDRAIN || sessionManager.currentApiKey().isNotBlank()) {
            // The folder last open in this tab, or its root when there is none (or it can't be listed any more)
            val saved = if (boundArchive == null) appSettings.filesystemPath(pathKey) else null
            val asked = openFirst
            openFirst = null
            // An archive just asked for says why it can't be opened, instead of the top being there
            fetchPathContent(asked ?: saved ?: rootPath(provider), fallbackToRoot = asked == null && saved != null)
        }
    }

    fun refreshCurrentPath() {
        forgetFolderTree()
        val provider = provider()
        if (provider.kind == ProviderKind.PIXELDRAIN && sessionManager.currentApiKey().isBlank()) {
            _uiState.update { it.copy(apiKeyMissingError = true, errorMessage = apiKeyMissing, isLoading = false, children = emptyList()) }
            return
        }
        fetchPathContent(uiState.value.currentPath)
    }

    /** [path] without slashes around it, or [root] for the top. */
    private fun normalizePath(path: String, root: String): String = path.trim('/').ifEmpty { root }

    private fun generatePathSegments(fullPath: String, provider: StorageProvider): List<PathSegment> {
        val root = rootPath(provider)
        // Inside an archive: the folders down to it, the archive as one of them (its crumb is its top), then its own
        ArchivePath.parse(fullPath)?.let { inArchive ->
            val top = ArchivePath(inArchive.archive, "").path
            val before = boundArchive?.let { listOf(PathSegment(it.name, top)) }
                ?: generatePathSegments(inArchive.archivePath, provider).let { it.dropLast(1) + PathSegment(it.last().name, top) }
            var inside = top
            return before + inArchive.inside.split('/').filter { it.isNotEmpty() }.map { name ->
                inside = "$inside/$name"
                PathSegment(name, inside)
            }
        }
        var built = ""
        val segments = fullPath.split('/').filter { it.isNotEmpty() }.map { name ->
            built = if (built.isEmpty()) name else "$built/$name"
            PathSegment(name, built)
        }
            // A tab with its own root starts at it: the folders above aren't its to go to
            .filter { tabRoot.isEmpty() || isWithinRoot(it.fullPath, root) }
        // A host rooted at its very top ("") has no folder name for the root, so it gets its own crumb to go back to
        return if (root.isEmpty()) listOf(PathSegment(provider.rootName, "")) + segments else segments
    }

    fun fetchPathContent(path: String, fallbackToRoot: Boolean = false, byUser: Boolean = false) {
        val provider = provider()
        val browse = browse() ?: run {
            _uiState.update { it.copy(isLoading = false, errorMessage = application.getString(R.string.filesystem_this_host_can_t_browse)) }
            return
        }
        val root = rootPath(provider)
        // Never above the tab's root (a folder saved before the root was set, a move's destination)
        val normalized = normalizePath(path, root).let { if (tabRoot.isEmpty() || isWithinRoot(it, root)) it else normalizePath(root, root) }
        ProviderLog.d("Filesystem", "listing '$normalized' on '${provider.displayName}' (${provider.kind})")
        // Another folder is shown at once: as it was listed the last time, or empty (the screen's placeholder rows) until
        // its listing comes, instead of the folder left staying on screen until then
        val opening = normalized != normalizePath(_uiState.value.currentPath, root)
        val known = if (opening) listedFolders[normalized] else null
        val inArchive = ArchivePath.parse(normalized) != null
        _uiState.update {
            if (!opening) it.copy(isLoading = true, errorMessage = null, apiKeyMissingError = false)
            else it.copy(
                isLoading = true,
                errorMessage = null,
                apiKeyMissingError = false,
                currentPath = normalized,
                openedByUser = byUser,
                pathSegments = generatePathSegments(normalized, provider),
                children = known?.children.orEmpty(),
                // As the folder left until it's listed, but for an archive, where nothing can be changed
                canWrite = known?.canWrite ?: (it.canWrite && !inArchive),
                canDelete = known?.canDelete ?: (it.canDelete && !inArchive),
                // A filter from the folder just left doesn't carry over into this one
                filterQuery = ""
            )
        }
        // A folder opened while another was still being listed: that one's listing would be of no use any more
        listingJob?.cancel()
        listingJob = viewModelScope.launch {
            when (val response = browse.list(normalized)) {
                is ApiResponse.Success -> {
                    val sortedChildren = response.data.children.sortedWith(
                        compareBy<StorageNode> { !it.isDirectory }
                            .thenBy { it.name.lowercase() }
                    )
                    folderCache[normalized] = response.data.children
                    listedFolders[normalized] = ListedFolder(sortedChildren, response.data.canWrite, response.data.canDelete)
                    if (boundArchive == null) appSettings.setFilesystemPath(pathKey, normalized)
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            currentPath = normalized,
                            pathSegments = generatePathSegments(normalized, provider),
                            children = sortedChildren,
                            canWrite = response.data.canWrite,
                            canDelete = response.data.canDelete,
                            canImport = provider.kind == ProviderKind.PIXELDRAIN,
                            errorMessage = null,
                            // A filter from the folder just left doesn't carry over into this one
                            filterQuery = ""
                        )
                    }
                }
                is ApiResponse.Error -> {
                    ProviderLog.e("Filesystem", "listing '$normalized' failed (${response.error.code}): ${response.error.message}")
                    if (fallbackToRoot) {
                        fetchPathContent(rootPath(provider))
                        return@launch
                    }
                    _uiState.update { it.copy(isLoading = false, errorMessage = response.error.forDisplay(application.resources)) }
                }
            }
        }
    }

    /** The preview image of a node, from this tab's host; null when it has none. */
    fun thumbnailFor(node: StorageNode): String? = if (node.isInArchive) null else provider().thumbnailUrl(node)

    fun navigateToChild(node: StorageNode) {
        if (node.isDirectory) fetchPathContent(node.ref.path, byUser = true)
    }

    fun navigateToPathSegment(segment: PathSegment) {
        fetchPathContent(segment.fullPath, byUser = true)
    }

    /** The folder above the current one, or null when the current one is the top of the host. */
    private fun parentPath(): String? {
        val root = rootPath(provider())
        val current = normalizePath(uiState.value.currentPath, root)
        if (current == root) return null
        // Out of the top of an archive: to the folder the archive is in
        ArchivePath.parse(current)?.takeIf { it.inside.isEmpty() }?.let { return it.archivePath.substringBeforeLast('/', "").ifEmpty { root } }
        // A folder right under a "" root has "" as its parent: that's the root, not "no parent"
        return current.substringBeforeLast('/', "").ifEmpty { root }.takeIf { it != current }
    }

    /** Whether there is a folder above the current one (false at the top of the host). */
    fun canNavigateToParent(): Boolean = parentPath() != null

    fun navigateToParentPath(): Boolean {
        val parent = parentPath()
        if (parent == null) {
            Log.d(TAG_FS_VM, "Already at root. Cannot navigate to parent.")
            return false
        }
        fetchPathContent(parent, byUser = true)
        return true
    }

    /**
     * Lists the current folder and every folder under it, level by level, into [treeIndex], so a search can find what's
     * anywhere below. Folders already listed are taken from the cache; a few are listed at a time. Started again for
     * another folder, or after a change, it starts over; for the same folder it carries on from what's known.
     */
    fun indexFolderTree() {
        val browse = browse() ?: return
        val root = currentDir()
        val known = _treeIndex.value
        if (known != null && known.root == root && (known.done || treeIndexJob?.isActive == true)) return
        treeIndexJob?.cancel()
        _treeIndex.value = FolderTreeIndex(root)
        treeIndexJob = viewModelScope.launch {
            val hideSearchIndex = _uiState.value.hideSearchIndex
            val permits = Semaphore(TREE_INDEX_PARALLEL_LISTINGS)
            val lock = Mutex()
            val nodes = ArrayList<StorageNode>()
            val visited = HashSet<String>().apply { add(root) }
            var scanned = 0
            var failed = 0
            var lastPublished = 0L
            fun publish(done: Boolean) {
                _treeIndex.value = FolderTreeIndex(root, nodes.toList(), scanned, failed, done)
            }
            var level = listOf(root)
            while (level.isNotEmpty()) {
                val next = ArrayList<String>()
                coroutineScope {
                    level.forEach { folder ->
                        launch {
                            val children = folderCache[folder] ?: permits.withPermit {
                                when (val response = browse.list(folder)) {
                                    is ApiResponse.Success -> response.data.children.also { folderCache[folder] = it }
                                    is ApiResponse.Error -> null
                                }
                            }
                            lock.withLock {
                                if (children == null) {
                                    failed++
                                } else {
                                    scanned++
                                    children.forEach { child ->
                                        if (hideSearchIndex && child.isSearchIndex()) return@forEach
                                        nodes += child
                                        // A folder reachable twice (a link back up the tree) is only listed once
                                        if (child.isDirectory && visited.add(child.ref.path)) next += child.ref.path
                                    }
                                }
                                // Often enough to feel live, not so often that copying a big list each time adds up
                                val now = SystemClock.uptimeMillis()
                                if (now - lastPublished >= TREE_INDEX_PUBLISH_MS) {
                                    lastPublished = now
                                    publish(done = false)
                                }
                            }
                        }
                    }
                }
                level = next
            }
            lock.withLock { publish(done = true) }
        }
    }

    /** Forgets every folder listed and what's inside the archives, for after something may have changed on the host. */
    private fun forgetFolderTree() {
        forgetFolders()
        ArchiveIndexes.forget(hostId)
    }

    /** Stops indexing the folder tree and forgets what was found. */
    private fun forgetFolders() {
        treeIndexJob?.cancel()
        treeIndexJob = null
        _treeIndex.value = null
        folderCache.clear()
        listedFolders.clear()
    }

    /** Stops indexing, keeping what was found and listed so far for the next search. */
    fun pauseFolderTreeIndex() {
        if (treeIndexJob?.isActive == true) {
            treeIndexJob?.cancel()
            // Not done: the next search of this folder starts over, quickly, from the listings cached so far
            _treeIndex.value = null
        }
    }

    // --- Modifications ---

    fun createFolder(name: String) {
        val folderName = name.trim()
        if (!isValidNodeName(folderName)) {
            reportOperationError(application.getString(R.string.filesystem_a_folder_name_can_t))
            return
        }
        runModification { browse -> browse?.createDirectory(joinPath(currentDir(), folderName), makeParents = false) ?: notBrowsable() }
    }

    fun renameEntry(entry: StorageNode, newName: String) {
        val name = newName.trim()
        if (!isValidNodeName(name)) {
            reportOperationError(application.getString(R.string.filesystem_a_name_can_t_be))
            return
        }
        if (name == entry.name) return
        val parent = entry.ref.path.trim('/').substringBeforeLast('/', "")
        runModification { browse -> browse?.rename(entry.ref.path, joinPath(parent, name), makeParents = false)?.discard() ?: notBrowsable() }
    }

    fun moveEntry(entry: StorageNode, destinationDirectory: String) {
        val destination = normalizePath(destinationDirectory, rootPath(provider()))
        val source = entry.ref.path.trim('/')
        if (destination == source || destination.startsWith("$source/")) {
            reportOperationError(application.getString(R.string.filesystem_a_folder_can_t_be))
            return
        }
        if (destination == source.substringBeforeLast('/', "")) return // already there
        runModification { browse -> browse?.rename(entry.ref.path, joinPath(destination, entry.name), makeParents = false)?.discard() ?: notBrowsable() }
    }

    fun deleteEntry(entry: StorageNode) {
        // Deleting a folder always removes what is inside it, the UI asks for confirmation first
        runModification { browse -> browse?.delete(entry.ref.path, recursive = entry.isDirectory) ?: notBrowsable() }
    }

    /** There is no endpoint to delete several nodes everywhere, so this deletes them one by one. */
    fun deleteEntries(entries: List<StorageNode>) {
        runBulkModification(entries, R.plurals.filesystem_items_deleted) { browse, entry -> browse.delete(entry.ref.path, recursive = entry.isDirectory) }
    }

    private val _pendingMove = MutableStateFlow<List<StorageNode>>(emptyList())

    /**
     * Entries of this tab on their way to another of its folders, which the user browses to in the tab itself (see
     * BrowserScreen's move bar), until they're moved there ([moveHere]) or left where they are ([cancelMove]); empty for
     * none. Kept while other tabs are visited, as the tab's folder is.
     */
    val pendingMove: StateFlow<List<StorageNode>> = _pendingMove.asStateFlow()

    fun startMove(entries: List<StorageNode>) {
        _pendingMove.value = entries
    }

    fun cancelMove() {
        _pendingMove.value = emptyList()
    }

    /** Moves the [pendingMove] entries into the folder that's open. */
    fun moveHere() {
        val entries = _pendingMove.value
        if (entries.isEmpty() || _uiState.value.isModifying) return
        _pendingMove.value = emptyList()
        val here = _uiState.value.currentPath
        if (entries.size == 1) moveEntry(entries.first(), here) else moveEntries(entries, here)
    }

    fun moveEntries(entries: List<StorageNode>, destinationDirectory: String) {
        val destination = normalizePath(destinationDirectory, rootPath(provider()))
        runBulkModification(entries, R.plurals.filesystem_items_moved) { browse, entry ->
            val source = entry.ref.path.trim('/')
            when {
                destination == source || destination.startsWith("$source/") ->
                    ApiResponse.Error(ProviderError("circular_dependency", application.getString(R.string.filesystem_a_folder_can_t_be)))
                destination == source.substringBeforeLast('/', "") ->
                    ApiResponse.Success(Unit) // already in that folder
                else -> browse.rename(entry.ref.path, joinPath(destination, entry.name), makeParents = false).discard()
            }
        }
    }

    private fun runBulkModification(
        entries: List<StorageNode>,
        /** "N items deleted." and the like, said of the ones which worked */
        @PluralsRes doneMessage: Int,
        operation: suspend (browse: BrowseOps, entry: StorageNode) -> ApiResponse<Unit>
    ) {
        if (entries.isEmpty()) return
        val browse = provider().browse ?: return
        if (_uiState.value.isModifying) return
        val dir = currentDir()
        _uiState.update { it.copy(isModifying = true) }
        viewModelScope.launch {
            var succeeded = 0
            val failures = mutableListOf<String>()
            for (entry in entries) {
                when (val response = modifying { operation(browse, entry) }) {
                    is ApiResponse.Success -> succeeded++
                    is ApiResponse.Error -> failures.add("${entry.name}: ${describeError(response.error)}")
                }
            }
            _uiState.update { it.copy(isModifying = false) }
            if (succeeded > 0) messages.show(application.resources.getQuantityString(doneMessage, succeeded, succeeded))
            if (failures.isNotEmpty()) {
                messages.show(failures.take(3).joinToString("\n") + if (failures.size > 3) application.getString(R.string.filesystem_and_more_failed, failures.size - 3) else "", long = true)
            }
            forgetFolderTree()
            fetchPathContent(dir)
        }
    }

    /** The top of this tab's folders, as the folder picker starts and stops at it (see StorageProvider.rootPath). */
    val browseRootPath: String get() = rootPath(provider())

    /** What the folder picker's path calls [browseRootPath]: its own name, or the host's name for its top (an SMB share's). */
    val browseRootName: String
        get() = provider().let { provider -> rootPath(provider).substringAfterLast('/').ifEmpty { provider.rootName } }

    /** The folders inside [path], for the folder picker. */
    suspend fun listSubdirectories(path: String): ApiResponse<List<StorageNode>> {
        val provider = provider()
        val browse = provider.browse ?: return ApiResponse.Error(ProviderError("not_browsable", application.getString(R.string.filesystem_this_host_can_t_browse)))
        return when (val response = browse.list(normalizePath(path, rootPath(provider)))) {
            is ApiResponse.Success -> ApiResponse.Success(
                response.data.children.filter { it.isDirectory }.sortedBy { it.name.lowercase() }
            )
            is ApiResponse.Error -> ApiResponse.Error(response.error)
        }
    }

    /** Pixeldrain's import from the file list into a folder: the one action no other host has, so it goes through the built-in API. */
    fun importFilesById(fileIds: List<String>) {
        val ids = fileIds.map { it.trim() }.filter { it.isNotEmpty() }
        if (ids.isEmpty()) {
            reportOperationError(application.getString(R.string.filesystem_enter_at_least_one_file))
            return
        }
        val dir = currentDir()
        runModification { browse -> browse?.importFiles(dir, ids) ?: notBrowsable() }
    }

    private fun currentDir(): String = normalizePath(_uiState.value.currentPath, rootPath(provider()))

    private fun joinPath(dir: String, name: String) = if (dir.isEmpty()) name else "$dir/$name"

    private fun isValidNodeName(name: String) = name.isNotEmpty() && !name.contains('/') && name != "." && name != ".."

    private fun runModification(operation: suspend (browse: BrowseOps?) -> ApiResponse<Unit>) {
        val browse = provider().browse
        if (_uiState.value.isModifying) return
        val dir = currentDir()
        _uiState.update { it.copy(isModifying = true) }
        viewModelScope.launch {
            val response = modifying { operation(browse) }
            _uiState.update { it.copy(isModifying = false) }
            when (response) {
                is ApiResponse.Success -> messages.show(application.getString(R.string.filesystem_done))
                is ApiResponse.Error -> messages.show(describeError(response.error), long = true)
            }
            forgetFolderTree()
            fetchPathContent(dir)
        }
    }

    /**
     * Runs one change on the host (delete, rename, move, new folder). Never throws but for a cancel: a failure of the host
     * or the network is an error result, so it's reported, and in a batch the next items still go, instead of the app
     * crashing on it.
     */
    private suspend fun modifying(operation: suspend () -> ApiResponse<Unit>): ApiResponse<Unit> =
        try {
            operation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            ProviderLog.e("Filesystem", "a change failed: ${e.message}", e)
            ApiResponse.Error(ProviderError(ErrorCodes.NETWORK_ERROR, e.message ?: application.getString(R.string.files_the_host_couldn_t_be)))
        }

    private fun notBrowsable(): ApiResponse<Unit> = ApiResponse.Error(ProviderError("not_browsable", application.getString(R.string.filesystem_this_host_can_t_browse)))

    private fun <T> ApiResponse<T>.discard(): ApiResponse<Unit> = when (this) {
        is ApiResponse.Success -> ApiResponse.Success(Unit)
        is ApiResponse.Error -> this
    }

    private fun reportOperationError(message: String) {
        messages.show(message, long = true)
    }

    private fun describeError(error: ProviderError): String {
        val hint = when (error.code) {
            "node_already_exists", ErrorCodes.ALREADY_EXISTS -> application.getString(R.string.filesystem_an_item_with_this_name)
            ErrorCodes.DIRECTORY_NOT_EMPTY -> application.getString(R.string.filesystem_the_folder_is_not_empty)
            "permission_denied", ErrorCodes.ACCESS_DENIED -> application.getString(R.string.filesystem_you_don_t_have_permission)
            "path_not_found", ErrorCodes.NOT_FOUND -> application.getString(R.string.filesystem_the_path_does_not_exist)
            "cannot_modify_root_dir" -> application.getString(R.string.filesystem_the_root_folder_can_t)
            "circular_dependency" -> application.getString(R.string.filesystem_a_folder_can_t_be)
            ErrorCodes.AUTHENTICATION_REQUIRED -> application.getString(R.string.filesystem_log_in_or_check_your)
            "user_out_of_space" -> application.getString(R.string.filesystem_your_account_has_run_out)
            "list_file_not_found" -> application.getString(R.string.filesystem_one_of_the_file_ids)
            else -> null
        }
        return hint ?: error.message.ifBlank { application.getString(R.string.filesystem_unknown_error) }
    }

    // --- Uploading ---

    fun onFilesPickedForUpload(uris: List<Uri>, context: Context) {
        if (uris.isEmpty() || _uploadProgress.value != null) return
        // Where they go is settled now: another folder may be opened before the upload starts
        val dir = currentDir()
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) {
                uris.map { uri ->
                    val info = readContentUriInfo(context, uri)
                    FilesystemUploadItem(
                        uri = uri,
                        name = (info.displayName ?: uri.lastPathSegment ?: "upload_${System.currentTimeMillis()}").replace('/', '_'),
                        sizeBytes = info.sizeBytes,
                        lastModifiedMillis = info.lastModifiedMillis
                    )
                }.let { picked ->
                    // They go one after another anyway: in the order they were last changed, oldest first, when that's
                    // set (files whose date Android doesn't know go last, as they were picked)
                    if (appSettings.uploadInModifiedOrder.value) picked.sortedBy { it.lastModifiedMillis ?: Long.MAX_VALUE } else picked
                }
            }
            val existing = namesIn(dir) ?: return@launch
            val conflicts = takenNames(items.map { it.name }, existing, ignoresCase())
            val pending = PendingFilesystemUpload(dir, items, conflicts, existing)
            if (conflicts.isEmpty()) startUpload(pending, keepBoth = false) else _uiState.update { it.copy(pendingUpload = pending) }
        }
    }

    /** The names in the folder [dir], which the files to upload are checked against; null (and said so) when it can't be listed. */
    private suspend fun namesIn(dir: String): List<String>? {
        val shown = _uiState.value
        if (currentDir() == dir && !shown.isLoading && shown.errorMessage == null) return shown.children.map { it.name }
        // Not listed yet, or not the folder that's open any more: what's shown would say that every name is free
        val browse = provider().browse ?: return null
        var names: List<String>? = null
        val response = modifying {
            when (val listing = browse.list(dir)) {
                is ApiResponse.Success -> {
                    names = listing.data.children.map { it.name }
                    ApiResponse.Success(Unit)
                }
                is ApiResponse.Error -> listing
            }
        }
        if (response is ApiResponse.Error) reportOperationError(describeError(response.error))
        return names
    }

    /** Whether the host takes "Photo.jpg" and "photo.jpg" for the same file, as SMB shares do. */
    private fun ignoresCase(): Boolean = provider().kind == ProviderKind.SMB

    /** Uploads the files which waited: over the ones already there, or with [keepBoth] beside them under a free name. */
    fun confirmPendingUpload(keepBoth: Boolean) {
        val pending = _uiState.value.pendingUpload ?: return
        _uiState.update { it.copy(pendingUpload = null) }
        startUpload(pending, keepBoth)
    }

    fun cancelPendingUpload() {
        _uiState.update { it.copy(pendingUpload = null) }
    }

    fun cancelUpload() {
        uploadJob?.cancel()
    }

    private fun startUpload(pending: PendingFilesystemUpload, keepBoth: Boolean) {
        // Another one may have started while this one's folder was listed
        if (_uploadProgress.value != null) return
        val browse = provider().browse ?: return
        val dir = pending.dir
        val names = uploadNames(pending.items.map { it.name }, pending.existingNames, keepBoth, ignoresCase())
        val items = pending.items.zip(names) { item, name -> item.copy(name = name) }
        val totalBytes = items.sumOf { it.sizeBytes ?: 0L }.takeIf { it > 0 && items.all { item -> item.sizeBytes != null } }
        speedTracker.reset()
        _uploadProgress.value = FilesystemUploadProgress(items.first().name, 1, items.size, 0L, totalBytes)

        val transferId = "filesystem-upload-${nextTransferNumber++}"
        transfers.start(
            TransferInfo(transferId, TransferKind.UPLOAD, if (items.size == 1) items.first().name else application.resources.getQuantityString(R.plurals.common_files, items.size, items.size), totalBytes = totalBytes),
            onCancel = { cancelUpload() }
        )

        uploadJob = viewModelScope.launch {
            var completedBytes = 0L
            val failures = mutableListOf<String>()
            var uploaded = 0
            var outcome = TransferOutcome.FAILED
            var outcomeMessage: String? = null
            val job = coroutineContext[Job]
            try {
                items.forEachIndexed { index, item ->
                    val response = uploadOne(browse, joinPath(dir, item.name), item.uri) { sent ->
                        // Called from inside the host's sending loop: a cancelled upload stops there
                        if (job?.isActive == false) throw kotlinx.coroutines.CancellationException(application.getString(R.string.filesystem_the_upload_was_cancelled))
                        val overall = completedBytes + sent
                        val speed = speedTracker.update(overall)
                        transfers.progress(transferId, overall, totalBytes, speed, estimateEtaSeconds(totalBytes, overall, speed))
                        _uploadProgress.value = FilesystemUploadProgress(
                            currentFileName = item.name,
                            currentIndex = index + 1,
                            totalFiles = items.size,
                            uploadedBytes = overall,
                            totalBytes = totalBytes,
                            bytesPerSecond = speed,
                            etaSeconds = estimateEtaSeconds(totalBytes, overall, speed)
                        )
                    }
                    completedBytes += item.sizeBytes ?: 0L
                    // A host which reports the connection cut under a cancelled upload as an error: that's the cancel
                    ensureActive()
                    when (response) {
                        is ApiResponse.Success -> uploaded++
                        is ApiResponse.Error -> failures.add("${item.name}: ${describeError(response.error)}")
                    }
                }
                if (failures.isEmpty()) {
                    outcome = TransferOutcome.COMPLETED
                    outcomeMessage = if (uploaded == 1) application.getString(R.string.filesystem_1_file_was_uploaded_to, dir) else application.getString(R.string.filesystem_files_were_uploaded_to, uploaded, dir)
                } else {
                    outcomeMessage = application.getString(R.string.filesystem_of_uploads_failed, failures.size, items.size, failures.first())
                }
                _uploadProgress.value = null
                if (uploaded > 0) messages.show(if (uploaded == 1) application.getString(R.string.filesystem_1_file_uploaded) else application.getString(R.string.filesystem_files_uploaded, uploaded))
                if (failures.isNotEmpty()) messages.show(failures.joinToString("\n"), long = true)
            } catch (e: CancellationException) {
                outcome = TransferOutcome.CANCELLED
                _uploadProgress.value = null
                messages.show(if (uploaded > 0) application.getString(R.string.filesystem_cancelled_after_uploads, uploaded) else application.getString(R.string.filesystem_upload_cancelled))
                throw e
            } finally {
                transfers.finish(transferId, outcome, outcomeMessage)
                forgetFolderTree()
                if (currentDir() == dir) fetchPathContent(dir)
            }
        }
    }

    /**
     * Uploads one file to [path]. Never throws but for a cancel: a failure of the host or the network is an error result,
     * like any the host reports itself, so it fails that file and the next ones still go.
     */
    private suspend fun uploadOne(browse: BrowseOps, path: String, uri: Uri, onProgress: (sent: Long) -> Unit): ApiResponse<StorageNode> =
        try {
            browse.upload(path, uri, application, makeParents = false) { sent, _ -> onProgress(sent) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            ProviderLog.e("Filesystem", "uploading to '$path' failed: ${e.message}", e)
            ApiResponse.Error(ProviderError("upload_failed", e.message ?: application.getString(R.string.filesystem_the_upload_failed)))
        }

    companion object {
        /** The id of a host's Filesystem tab when its config gives it none (see ScreenConfig.tabId). */
        const val DEFAULT_TAB_ID = "filesystem"
    }
}
