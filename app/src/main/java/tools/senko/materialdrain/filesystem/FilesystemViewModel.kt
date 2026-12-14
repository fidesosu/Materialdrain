package tools.senko.materialdrain.filesystem

import tools.senko.materialdrain.provider.api.StorageRef
import tools.senko.materialdrain.archive.isInArchive
import tools.senko.materialdrain.archive.browseOf
import tools.senko.materialdrain.archive.ArchivePath
import tools.senko.materialdrain.archive.ArchiveIndexes
import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import tools.senko.materialdrain.ContentChanges
import tools.senko.materialdrain.UiMessages
import tools.senko.materialdrain.auth.SessionManager
import tools.senko.materialdrain.files.sortedOf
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
import tools.senko.materialdrain.transfer.TransferRegistry
import tools.senko.materialdrain.R
import androidx.annotation.PluralsRes

private const val TAG_FS_VM = "FilesystemViewModel"
/** How many folders are listed at once while indexing the folder tree: quick, without flooding the host. */
private const val TREE_INDEX_PARALLEL_LISTINGS = 4
/** How often the folder tree index shows what it has found so far while it's still going. */
private const val TREE_INDEX_PUBLISH_MS = 250L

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
    private val contentChanges: ContentChanges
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

    private val uploader = FilesystemUploader(
        application, viewModelScope, _uiState, transfers, appSettings, messages, ::provider, ::currentDir,
        whenUploaded = { dir ->
            forgetFolderTree()
            if (currentDir() == dir) fetchPathContent(dir)
        }
    )

    /** The upload into the current folder, see [FilesystemUploader.progress]. */
    val uploadProgress: StateFlow<FilesystemUploadProgress?> get() = uploader.progress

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
    /** The change of the hosts this tab has last taken in (see ProviderConfigStore.changes). */
    private var seenChanges = configStore.changes.value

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

    /**
     * Opens the folder [path] of this tab, found by a search everywhere: at once, or when the tab is next shown. Also right
     * after its host was made the active one, which loads the tab anew a moment later (see [seenChanges]): to this folder.
     */
    fun openFolder(path: String) {
        if (pendingReload || seenChanges != configStore.changes.value) openFirst = path else fetchPathContent(path, byUser = true)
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
            configStore.changes.drop(1).collect { change ->
                seenChanges = change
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

        // Recomputes displayedChildren whenever the folder's contents or the shared sorting changes
        viewModelScope.launch {
            sortedOf(
                uiState.map { it.currentPath to it.visibleChildren },
                appSettings.sortField,
                appSettings.sortAscending,
                directoriesFirst = appSettings.foldersFirst
            ).collect { (path, sorted) ->
                _displayedChildren.value = sorted
                _displayedPath.value = path
            }
        }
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
        return tabRootPath(provider, tabRoot)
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
                canDelete = known?.canDelete ?: (it.canDelete && !inArchive)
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
                            errorMessage = null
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

    /** The archive the current folder is the top of, where going up leaves it; null anywhere else. */
    internal fun archiveAtTop(): StorageRef? = ArchivePath.parse(uiState.value.currentPath)?.takeIf { it.inside.isEmpty() }?.archive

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
            val nodes = ArrayList<StorageNode>()
            var scanned = 0
            var failed = 0
            var lastPublished = 0L
            fun publish(done: Boolean) {
                _treeIndex.value = FolderTreeIndex(root, nodes.toList(), scanned, failed, done)
            }
            crawlFolders(
                root = root,
                list = { folder ->
                    folderCache[folder] ?: permits.withPermit {
                        when (val response = browse.list(folder)) {
                            is ApiResponse.Success -> response.data.children.also { folderCache[folder] = it }
                            is ApiResponse.Error -> null
                        }
                    }
                }
            ) { _, children ->
                if (children == null) failed++ else scanned++
                children?.filterTo(nodes) { !(hideSearchIndex && it.isSearchIndex()) }
                // Often enough to feel live, not so often that copying a big list each time adds up
                val now = SystemClock.uptimeMillis()
                if (now - lastPublished >= TREE_INDEX_PUBLISH_MS) {
                    lastPublished = now
                    publish(done = false)
                }
            }
            publish(done = true)
        }
    }

    /** Forgets every folder listed and what's inside the archives, for after something may have changed on the host. */
    private fun forgetFolderTree() {
        forgetFolders()
        ArchiveIndexes.forget(hostId)
        contentChanges.notifyFoldersChanged(hostId)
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
                when (val response = changing(application.resources) { operation(browse, entry) }) {
                    is ApiResponse.Success -> succeeded++
                    is ApiResponse.Error -> failures.add("${entry.name}: ${response.error.filesystemText(application.resources)}")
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

    private fun isValidNodeName(name: String) = name.isNotEmpty() && !name.contains('/') && name != "." && name != ".."

    private fun runModification(operation: suspend (browse: BrowseOps?) -> ApiResponse<Unit>) {
        val browse = provider().browse
        if (_uiState.value.isModifying) return
        val dir = currentDir()
        _uiState.update { it.copy(isModifying = true) }
        viewModelScope.launch {
            val response = changing(application.resources) { operation(browse) }
            _uiState.update { it.copy(isModifying = false) }
            when (response) {
                is ApiResponse.Success -> messages.show(application.getString(R.string.filesystem_done))
                is ApiResponse.Error -> messages.show(response.error.filesystemText(application.resources), long = true)
            }
            forgetFolderTree()
            fetchPathContent(dir)
        }
    }

    private fun notBrowsable(): ApiResponse<Unit> = ApiResponse.Error(ProviderError("not_browsable", application.getString(R.string.filesystem_this_host_can_t_browse)))

    private fun <T> ApiResponse<T>.discard(): ApiResponse<Unit> = when (this) {
        is ApiResponse.Success -> ApiResponse.Success(Unit)
        is ApiResponse.Error -> this
    }

    private fun reportOperationError(message: String) {
        messages.show(message, long = true)
    }

    // --- Uploading (see FilesystemUploader) ---

    fun onFilesPickedForUpload(uris: List<Uri>, context: Context) = uploader.onFilesPicked(uris, context)

    /** Uploads the files which waited: over the ones already there, or with [keepBoth] beside them under a free name. */
    fun confirmPendingUpload(keepBoth: Boolean) = uploader.confirmPending(keepBoth)

    fun cancelPendingUpload() = uploader.cancelPending()

    fun cancelUpload() = uploader.cancel()

    companion object {
        /** The id of a host's Filesystem tab when its config gives it none (see ScreenConfig.tabId). */
        const val DEFAULT_TAB_ID = "filesystem"
    }
}
