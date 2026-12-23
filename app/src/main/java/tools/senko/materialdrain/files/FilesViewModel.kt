package tools.senko.materialdrain.files

import tools.senko.materialdrain.provider.api.ErrorCodes
import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext
import tools.senko.materialdrain.ContentChanges
import tools.senko.materialdrain.UiMessages
import tools.senko.materialdrain.auth.SessionManager
import tools.senko.materialdrain.settings.AppSettings
import tools.senko.materialdrain.settings.DataSaver
import tools.senko.materialdrain.settings.SavedOpenedFile
import tools.senko.materialdrain.provider.ProviderConfigStore
import tools.senko.materialdrain.provider.ProviderRegistry
import tools.senko.materialdrain.provider.api.ApiResponse
import tools.senko.materialdrain.provider.forDisplay
import tools.senko.materialdrain.provider.api.ProviderCapability
import tools.senko.materialdrain.provider.api.FileList
import tools.senko.materialdrain.provider.api.ProviderError
import tools.senko.materialdrain.provider.api.ProviderKind
import tools.senko.materialdrain.provider.api.ProviderLog
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.ui.media.MediaCovers
import tools.senko.materialdrain.ui.media.QueueSong
import tools.senko.materialdrain.ui.media.SongQueue
import android.net.Uri
import tools.senko.materialdrain.provider.api.StorageProvider
import tools.senko.materialdrain.provider.api.StorageRef
import tools.senko.materialdrain.R
import tools.senko.materialdrain.archive.ArchiveIndexes
import tools.senko.materialdrain.archive.archiveRefOf
import tools.senko.materialdrain.archive.browseOf
import tools.senko.materialdrain.archive.isInArchive
import tools.senko.materialdrain.download.DownloadConfirmation
import tools.senko.materialdrain.download.DownloadManager
import tools.senko.materialdrain.download.DownloadStyle
import tools.senko.materialdrain.download.DownloadsState

/**
 * The file details, the files of the account and the actions on them (download, delete, filesystem, lists),
 * for whichever provider is active. Every action goes through the provider's operations; the API key is only
 * checked for the built-in Pixeldrain, which is the one host that needs it for the UI.
 */
class FilesViewModel(
    private val application: Application,
    private val registry: ProviderRegistry,
    private val configStore: ProviderConfigStore,
    private val sessionManager: SessionManager,
    private val downloadManager: DownloadManager,
    private val appSettings: AppSettings,
    private val messages: UiMessages,
    private val contentChanges: ContentChanges,
    private val dataSaver: DataSaver
) : ViewModel() {

    /** Said when Pixeldrain needs a login or an API key and has neither. */
    private val apiKeyMissing: String get() = application.getString(R.string.browser_log_in_or_add_an)

    private val _uiState = MutableStateFlow(FilesUiState(hostChange = configStore.changes.value))
    val uiState: StateFlow<FilesUiState> = _uiState.asStateFlow()

    // What's loading for the file details. Each is cancelled when another file is opened: a slow answer for the file
    // opened before would otherwise land on the details of the one opened after it
    private var fileInfoJob: Job? = null
    private var archiveJob: Job? = null

    private val previews = FilePreviewLoader(application, viewModelScope, _uiState, ::provider, hostId = { configStore.activeProviderId.value })

    private val listEditor = FileListEditor(application.resources, ::provider)

    private val _fileDeleted = Channel<Unit>(Channel.CONFLATED)
    /** A file was deleted with [confirmDeleteFile]: the details of it, when they're open, have nothing left to show. */
    val fileDeleted: Flow<Unit> = _fileDeleted.receiveAsFlow()

    private val _displayedFiles = MutableStateFlow<List<StorageNode>>(emptyList())
    val displayedFiles: StateFlow<List<StorageNode>> = _displayedFiles.asStateFlow()

    /** Whether the details' Download button asks to be tapped again (see AppSettings.confirmDownloadTap). */
    val confirmDownloadTap: StateFlow<Boolean> get() = appSettings.confirmDownloadTap

    init {
        loadApiKey()

        // Choosing another host as the active one reloads the files of that host
        viewModelScope.launch {
            configStore.changes.drop(1).collect { onActiveProviderChanged() }
        }
        // A login, a logout or a saved API key
        viewModelScope.launch {
            sessionManager.apiKey.drop(1).collect { loadApiKey() }
        }
        // Back after a long time away: the details close (see AwayReset)
        viewModelScope.launch {
            appSettings.freshStartAt.drop(1).collect { if (_uiState.value.fileInfo != null || _uiState.value.isLoadingFileInfo) clearFileInfoDisplay() }
        }

        // Recomputes displayedFiles whenever the list or the shared sorting changes
        viewModelScope.launch {
            sorted(
                uiState.map { it.userFilesList },
                appSettings.sortField,
                appSettings.sortAscending
            ).collect { _displayedFiles.value = it }
        }
    }

    private fun provider(): StorageProvider = registry.resolve(configStore.activeProviderId.value)

    /** The public link of a node, or null when the active host has none. */
    fun shareUrlFor(node: StorageNode): String? = if (node.isInArchive) null else provider().shareUrl(node)

    /** The public link of the list with [listId], or null when the active host's lists have none. */
    fun listShareUrlFor(listId: String): String? = provider().listShareUrl(listId)

    /** The preview image of a node, from the active host; null when it has none. */
    fun thumbnailFor(node: StorageNode): String? {
        // That would be reading the picture out of its archive for each row
        if (node.isInArchive) return null
        val provider = provider()
        val thumbnail = provider.thumbnailUrl(node)
        // A host whose thumbnails are made on the device already (SMB shares) has nothing to improve on
        if (provider.thumbnailsMadeOnDevice) return thumbnail
        // Songs show their album cover, read out of the file itself. One without a cover keeps the app's own music tile
        // (see FileIcon) rather than the host's generic picture
        if (!node.isDirectory && node.previewMimeType()?.startsWith("audio/") == true) {
            provider.rawContentUrl(node, attachment = false)?.let { raw ->
                return MediaCovers.audioCoverUrl(raw, fallback = null, version = node.modifiedAt ?: node.createdAt)
            }
        }
        // Videos show a frame read out of the file itself too: a host's thumbnailer can't read every video, and gives
        // those a generic picture instead. The host's thumbnail is kept for a video the device can't read either
        if (!node.isDirectory && node.previewMimeType()?.startsWith("video/") == true) {
            provider.rawContentUrl(node, attachment = false)?.let { raw ->
                return MediaCovers.videoFrameUrl(raw, fallback = thumbnail, version = node.modifiedAt ?: node.createdAt)
            }
        }
        // Photos in formats the hosts' own thumbnailers often can't read (HEIC from phones, AVIF): decoded on the device
        // from the file itself, scaled to the thumbnail's size, as the preview already does
        if (!node.isDirectory && node.name.substringAfterLast('.', "").lowercase() in DEVICE_THUMBNAIL_EXTENSIONS) {
            provider.rawContentUrl(node, attachment = false)?.let { return it }
        }
        // Only pictures and videos have a thumbnail worth showing: for everything else (text, archives, apps, unknown
        // kinds) the hosts hand out a generic picture, and the app's own tile for the kind of file is used instead
        val mime = node.previewMimeType().orEmpty()
        return thumbnail.takeIf { mime.startsWith("image/") || mime.startsWith("video/") }
    }

    /**
     * The content of a node itself (for previews and the full screen view), from the active host; of a file inside an
     * archive, its copy in the app once its details have read that.
     */
    fun rawUrlFor(node: StorageNode): String? = if (node.isInArchive) archiveCopyOf(node) else provider().rawContentUrl(node, attachment = false)

    /** Whether the active host lets [node] be deleted: not a file inside an archive, which is only read. */
    fun canDelete(node: StorageNode): Boolean = !node.isInArchive && canDeleteFiles()

    /** Whether the active host lets its files be deleted. */
    private fun canDeleteFiles(): Boolean = ProviderCapability.DELETE in provider().capabilities && ProviderCapability.DELETE !in tabLimits

    /** The key the UI needs, only the built-in Pixeldrain has one. */
    private fun apiKeyForUi(): String =
        if (provider().kind == ProviderKind.PIXELDRAIN) sessionManager.currentApiKey() else ""

    /** Pixeldrain's operations need the login: without it there's nothing to show or change. */
    private fun needsKeyButMissing(): Boolean = provider().kind == ProviderKind.PIXELDRAIN && apiKeyForUi().isBlank()

    /** The host whose files these are. */
    val activeHostId: String get() = configStore.activeProviderId.value

    private fun onActiveProviderChanged() {
        val current = provider()
        ProviderLog.i("Files", "active host is now '${current.displayName}' (${current.kind}), reloading its files")
        _uiState.update {
            it.copy(
                userFilesList = emptyList(),
                userFilesListErrorMessage = null,
                fileInfo = null,
                apiKeyMissingError = false,
                hostChange = configStore.changes.value
            )
        }
        loadApiKey()
    }

    private fun loadApiKey() {
        val key = apiKeyForUi()
        _uiState.update { it.copy(apiKey = key) }
        if (needsKeyButMissing()) {
            _uiState.update { it.copy(apiKeyMissingError = true, userFilesListErrorMessage = apiKeyMissing) }
            return
        }
        _uiState.update { it.copy(apiKeyMissingError = false, userFilesListErrorMessage = null) }
        val state = _uiState.value
        if (state.userFilesList.isEmpty() && !state.isLoadingUserFiles) fetchUserFiles()
    }

    /** Loads the copy the preview is shown from whatever its size (up to the most): tapped while it waited, or it left the cache. */
    fun loadCopy() = previews.loadCopy()

    /** The copy of [node], when it's the file inside an archive whose details are shown and it has been read out of it. */
    private fun archiveCopyOf(node: StorageNode): String? {
        val state = uiState.value
        return (state.archiveMedia as? FileCopyState.Ready)?.takeIf { state.fileInfo?.key == node.key }?.let { Uri.fromFile(it.file).toString() }
    }

    /** The picture the details of [node] show with its player, as [thumbnailFor]; of a file in an archive, out of its copy. */
    fun previewThumbnailFor(node: StorageNode): String? {
        if (!node.isInArchive) return thumbnailFor(node)
        val copy = archiveCopyOf(node) ?: return null
        val type = node.previewMimeType().orEmpty()
        return when {
            type.startsWith("audio/") -> MediaCovers.audioCoverUrl(copy, fallback = null, version = null)
            type.startsWith("video/") -> MediaCovers.videoFrameUrl(copy, fallback = null, version = null)
            else -> null
        }
    }

    // The files of the list the details were opened from, in its order, for a swipe to the next or previous one (Look and
    // feel, Swipe between files); [neighboursByNode] when they're shown from the node itself, as the filesystem's are
    private var neighbours: List<StorageNode> = emptyList()
    private var neighboursByNode = false

    /** The files beside the one about to be opened, see [openNeighbour]. */
    fun setNeighbours(files: List<StorageNode>, byNode: Boolean) {
        neighbours = files
        neighboursByNode = byNode
    }

    /**
     * The file after (or, not [next], before) the one shown, in the list it was opened from; [withinGroup], the nearest
     * one that's of the shown one's [FileGroup] (no folder), the others passed over. Null when there's none.
     */
    private fun neighbour(next: Boolean, withinGroup: Boolean = false): StorageNode? {
        val shown = _uiState.value.fileInfo ?: return null
        val index = neighbours.indexOfFirst { it.key == shown.key }
        if (index == -1) return null
        val group = if (withinGroup) shown.group() else null
        val step = if (next) 1 else -1
        var at = index + step
        while (at in neighbours.indices) {
            val candidate = neighbours[at]
            if (group == null || (!candidate.isDirectory && candidate.group() == group)) return candidate
            at += step
        }
        return null
    }

    private fun StorageNode.group(): FileGroup = fileGroup(name, previewMimeType())

    /** [node] as a song of the background player's queue, or null when it isn't a song (or has no address). */
    fun queueSongOf(node: StorageNode): QueueSong? {
        if (node.isDirectory || node.previewMimeType()?.startsWith("audio/") != true) return null
        val url = rawUrlFor(node) ?: return null
        return QueueSong(Uri.parse(url), node.name, thumbnailFor(node))
    }

    /**
     * The songs of the list [node] was opened from, in its order, to go on with after it when it's played in the
     * background (see SongDetailsPlayer); null when it wasn't opened from a list.
     */
    fun songQueueFor(node: StorageNode): SongQueue? {
        val songs = neighbours.filter { it.previewMimeType()?.startsWith("audio/") == true }
        val start = songs.indexOfFirst { it.key == node.key }
        if (start == -1) return null
        val queue = songs.mapNotNull { queueSongOf(it) }
        // A song without an address would shift the others: then it's played on its own
        return if (queue.size == songs.size) SongQueue(queue, start) else null
    }

    /** Whether there's a file to swipe to, see [openNeighbour]. */
    fun hasNeighbour(next: Boolean): Boolean = neighbour(next) != null

    /**
     * Opens the file after (or, not [next], before) the one shown, in the list it was opened from; [withinGroup] (the
     * fullscreen view), the nearest one of its kind (see [FileGroup]). False when there's none.
     */
    fun openNeighbour(next: Boolean, withinGroup: Boolean = false): Boolean {
        val target = neighbour(next, withinGroup) ?: return false
        // At once from the list's own entry, so the page comes in without waiting for the host; a host's file has its
        // full details (Pixeldrain's views and downloads) filled in once they come
        setFileInfoFromNode(target)
        if (!neighboursByNode) completeFileInfo(target)
        return true
    }

    /**
     * Replaces [node], shown from a list's entry, with the host's full details of it, without a loading state in between.
     * Its preview is only loaded again when the host gives it another type than the entry did.
     */
    private fun completeFileInfo(node: StorageNode) {
        val id = node.ref.id ?: return
        val store = provider().fileStore ?: return
        _uiState.update { it.copy(fileInfoCompleting = true) }
        fileInfoJob = viewModelScope.launch {
            val full = (store.fileInfo(StorageRef(id = id)) as? ApiResponse.Success)?.data
            if (_uiState.value.fileInfo?.key != node.key) return@launch
            if (full == null) {
                _uiState.update { it.copy(fileInfoCompleting = false) }
                return@launch
            }
            _uiState.update { it.copy(fileInfo = full, fileInfoCompleting = false) }
            if (full.previewMimeType() != node.previewMimeType()) showPreview(full)
        }
    }

    /** The details an archive was opened as a folder from, to go back to: its file, and the files beside that one. */
    private class KeptDetails(
        val archive: StorageRef, val node: StorageNode, val incomplete: Boolean, val neighbours: List<StorageNode>, val neighboursByNode: Boolean
    )

    /** By the tab the archive is open in. The archive opened last in it, so never one of an earlier visit. */
    private val keptDetails = HashMap<String, KeptDetails>()

    /** Keeps the details shown while [archive], the file they're of, is open as a folder in the tab [tabKey]. */
    fun keepDetails(tabKey: String, archive: StorageRef) {
        val state = _uiState.value
        val node = state.fileInfo ?: return dropKeptDetails(tabKey)
        keptDetails[tabKey] = KeptDetails(archive, node, state.fileInfoCompleting, neighbours, neighboursByNode)
    }

    /** An archive opened in the tab [tabKey] from somewhere else than its details. */
    fun dropKeptDetails(tabKey: String) {
        keptDetails.remove(tabKey)
    }

    /** Whether [archive], open in the tab [tabKey], was opened from its details. */
    fun hasKeptDetails(tabKey: String, archive: StorageRef): Boolean = keptDetails[tabKey]?.archive?.isSameFileAs(archive) == true

    /** Shows the details kept for the tab [tabKey] again, as they were: other files may have been shown since. */
    fun showKeptDetails(tabKey: String) {
        val kept = keptDetails.remove(tabKey) ?: return
        setNeighbours(kept.neighbours, kept.neighboursByNode)
        setFileInfoFromNode(kept.node)
        if (kept.incomplete) completeFileInfo(kept.node)
    }

    private fun StorageRef.isSameFileAs(other: StorageRef) = path.trim('/') == other.path.trim('/') && id == other.id

    /** Shows the file that was open when the app was closed. False when there is none, or it belongs to another host. */
    fun restoreOpenedFile(): Boolean {
        val saved = appSettings.openedFile ?: return false
        if (saved.hostId != configStore.activeProviderId.value) return false
        fetchFileInfo(saved.id)
        return true
    }

    fun fetchFileInfo(fileId: String) {
        if (fileId.isBlank()) {
            _uiState.update { it.copy(fileInfoErrorMessage = application.getString(R.string.files_enter_a_file_id), isLoadingFileInfo = false) }
            return
        }
        fileInfoJob?.cancel()
        _uiState.update { it.copy(isLoadingFileInfo = true, fileInfo = null, fileInfoErrorMessage = null) }
        previews.clear()
        fileInfoJob = viewModelScope.launch {
            val store = provider().fileStore
            if (store == null) {
                _uiState.update { it.copy(isLoadingFileInfo = false, fileInfoErrorMessage = application.getString(R.string.files_this_host_can_t_show)) }
                return@launch
            }
            when (val response = store.fileInfo(StorageRef(id = fileId))) {
                is ApiResponse.Success -> {
                    _uiState.update { it.copy(isLoadingFileInfo = false, fileInfo = response.data) }
                    appSettings.openedFile = SavedOpenedFile(configStore.activeProviderId.value, fileId, "")
                    // Only fetch text preview if the main file info call was successful
                    showPreview(response.data)
                }
                is ApiResponse.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoadingFileInfo = false,
                            fileInfoErrorMessage = response.error.message.ifBlank { application.getString(R.string.files_unknown_error_fetching_file_info) },
                            fileInfo = null
                        )
                    }
                }
            }
        }
    }

    /**
     * What the tab the files are opened from takes away (see ScreenConfig.disabledCapabilities): looking inside archives,
     * deleting. Set by the screen whenever another tab is shown.
     */
    private var tabLimits: Set<ProviderCapability> = emptySet()

    fun setTabLimits(disabled: Set<ProviderCapability>) {
        tabLimits = disabled
    }

    /**
     * How what's inside [node] can be browsed (see archiveRefOf): an archive the host can look inside (Pixeldrain only can
     * for the filesystem's, not the files of the account), or a zip the app can read in parts itself. Null when it can't,
     * or when the tab it's opened from leaves that out.
     */
    fun archiveRefOf(node: StorageNode): StorageRef? =
        if (ProviderCapability.ARCHIVE_BROWSE in tabLimits) null else archiveRefOf(provider(), node, application.resources)

    /** Looks through [archive] for what the details say of it, which makes browsing it quick as well (see ArchiveIndexes). */
    private fun loadArchive(archive: StorageRef) {
        archiveJob?.cancel()
        _uiState.update { it.copy(archive = ArchiveSummary(archive)) }
        archiveJob = viewModelScope.launch {
            val result = ArchiveIndexes.of(provider(), archive, application.resources)
            _uiState.update { state ->
                if (state.archive?.archive != archive) return@update state
                state.copy(
                    archive = when (result) {
                        is ApiResponse.Success -> ArchiveSummary(archive, result.data.fileCount, result.data.unpackedBytes)
                        is ApiResponse.Error -> ArchiveSummary(archive, error = result.error.message.ifBlank { application.getString(R.string.files_this_file_can_t_be) })
                    }
                )
            }
        }
    }

    /** Looks through the archive in the details again, after it couldn't be. */
    fun retryArchive() {
        uiState.value.archive?.let { loadArchive(it.archive) }
    }

    /** Shows the details of a file node (from the filesystem or the file list). Folders have no details. */
    fun setFileInfoFromNode(node: StorageNode) {
        fileInfoJob?.cancel()
        archiveJob?.cancel()
        if (node.isDirectory) {
            _uiState.update {
                it.copy(
                    isLoadingFileInfo = false,
                    fileInfo = null,
                    fileInfoErrorMessage = application.getString(R.string.files_folders_have_no_file_details)
                )
            }
            previews.clear()
            return
        }
        _uiState.update {
            it.copy(
                isLoadingFileInfo = false,
                fileInfo = node,
                fileInfoErrorMessage = null,
                fileInfoCompleting = false
            )
        }
        node.ref.id?.let { appSettings.openedFile = SavedOpenedFile(configStore.activeProviderId.value, it, node.ref.path) }
        _uiState.update { it.copy(archive = null) }
        showPreview(node)
    }

    /**
     * Loads what the details preview [node] with: its text, and of an archive, what it has inside. With the data saver
     * holding previews back, nothing is loaded yet: the details offer to (see [loadPreview]).
     */
    private fun showPreview(node: StorageNode) {
        if (dataSaver.holdPreviews.value) {
            previews.clear()
            _uiState.update { it.copy(previewHeld = true) }
            return
        }
        _uiState.update { it.copy(previewHeld = false) }
        previews.loadText(node)
        previews.loadPdf(node)
        previews.loadArchiveMedia(node)
        archiveRefOf(node)?.let { loadArchive(it) }
    }

    /** Loads a text that's too big for the preview anyway, up to [MAX_TEXT_LOAD_ANYWAY_BYTES]: asked for in its details. */
    fun loadWholeText() {
        uiState.value.fileInfo?.let { previews.loadText(it, limit = MAX_TEXT_LOAD_ANYWAY_BYTES) }
    }

    /** Loads the preview the data saver held back, see [showPreview]. */
    fun loadPreview() {
        val node = uiState.value.fileInfo ?: return
        _uiState.update { it.copy(previewHeld = false) }
        previews.loadText(node)
        // The held preview said how big the file is, and was tapped anyway
        previews.loadPdf(node, asked = true)
        previews.loadArchiveMedia(node, asked = true)
    }

    fun clearFileInfoDisplay() {
        fileInfoJob?.cancel()
        archiveJob?.cancel()
        appSettings.openedFile = null
        _uiState.update { it.copy(fileInfo = null, isLoadingFileInfo = false, archive = null, previewHeld = false) }
        previews.clear()
    }


    fun fetchUserFiles() {
        val files = provider().fileList
        if (files == null) {
            _uiState.update { it.copy(userFilesListErrorMessage = application.getString(R.string.files_this_host_has_no_list), isLoadingUserFiles = false) }
            return
        }
        if (needsKeyButMissing()) {
            _uiState.update { it.copy(userFilesListErrorMessage = apiKeyMissing, isLoadingUserFiles = false, userFilesList = emptyList(), apiKeyMissingError = true) }
            return
        }
        _uiState.update { it.copy(isLoadingUserFiles = true, userFilesListErrorMessage = null, apiKeyMissingError = false) }
        ProviderLog.d("Files", "loading the file list of '${provider().displayName}'")
        viewModelScope.launch {
            when (val response = files.list()) {
                is ApiResponse.Success -> {
                    ProviderLog.i("Files", "loaded ${response.data.children.size} files")
                    _uiState.update { it.copy(isLoadingUserFiles = false, userFilesList = response.data.children) }
                }
                is ApiResponse.Error -> {
                    val errorMsg = response.error.forDisplay(application.resources).ifBlank { application.getString(R.string.files_unknown_error_fetching_user_files) }
                    ProviderLog.e("Files", "loading the file list failed (${response.error.code}): $errorMsg")
                    _uiState.update {
                        it.copy(
                            isLoadingUserFiles = false,
                            userFilesListErrorMessage = errorMsg,
                            apiKeyMissingError = response.error.code == ErrorCodes.API_KEY_MISSING || response.error.code == ErrorCodes.AUTHENTICATION_REQUIRED
                        )
                    }
                }
            }
        }
    }

    fun clearUserFilesError() { _uiState.update { it.copy(userFilesListErrorMessage = null, apiKeyMissingError = false) } }

    fun initiateDeleteFile(node: StorageNode) {
        _uiState.update { it.copy(initiateDeleteFile = true, fileIdToDelete = node.key, nodeToDelete = node) }
    }

    fun cancelDeleteFile() { _uiState.update { it.copy(initiateDeleteFile = false, fileIdToDelete = null, nodeToDelete = null) } }

    fun confirmDeleteFile() {
        val node = _uiState.value.nodeToDelete ?: return
        if (needsKeyButMissing()) {
            _uiState.update { it.copy(initiateDeleteFile = false, apiKeyMissingError = true) }
            messages.show(application.getString(R.string.files_log_in_to_delete_files), long = true)
            return
        }
        _uiState.update { it.copy(isLoadingDeleteFile = true) }
        viewModelScope.launch {
            when (val response = deleteNode(node)) {
                is ApiResponse.Success -> {
                    downloadManager.forget(listOf(node.key))
                    val openedFileDeleted = _uiState.value.fileInfo?.key == node.key
                    if (openedFileDeleted) previews.clear()
                    _uiState.update {
                        it.copy(
                            isLoadingDeleteFile = false,
                            initiateDeleteFile = false,
                            fileIdToDelete = null,
                            nodeToDelete = null,
                            userFilesList = it.userFilesList.filterNot { item -> item.key == node.key },
                            fileInfo = if (it.fileInfo?.key == node.key) null else it.fileInfo
                        )
                    }
                    messages.show(application.getString(R.string.files_file_deleted_successfully))
                    _fileDeleted.trySend(Unit)
                    // A deleted file has to disappear from the folder or list it was shown in too
                    contentChanges.notifyChanged()
                }
                is ApiResponse.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoadingDeleteFile = false,
                            initiateDeleteFile = false,
                            fileIdToDelete = null,
                            nodeToDelete = null
                        )
                    }
                    messages.show(application.getString(R.string.files_delete_failed, response.error.message.ifBlank { application.getString(R.string.files_unknown_delete_error) }), long = true)
                }
            }
        }
    }

    /**
     * Deletes a file by its id when it has one, otherwise by its path (folders are only deleted from the filesystem).
     * Never throws but for a cancel: a failure of the host or the network is an error result, so it's reported (and in a
     * batch the next files still go) instead of crashing the app.
     */
    private suspend fun deleteNode(node: StorageNode): ApiResponse<Unit> {
        val current = provider()
        val id = node.ref.id
        return try {
            if (id != null) {
                val store = current.fileStore ?: return ApiResponse.Error(ProviderError(ErrorCodes.NOT_SUPPORTED, application.getString(R.string.files_this_host_can_t_delete)))
                store.delete(StorageRef(id = id))
            } else {
                val browse = browseOf(current, application.resources) ?: return ApiResponse.Error(ProviderError(ErrorCodes.NOT_SUPPORTED, application.getString(R.string.files_this_host_can_t_delete_2)))
                browse.delete(node.ref.path, recursive = node.isDirectory)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            coroutineContext.ensureActive()
            ProviderLog.e("Files", "deleting '${node.name}' failed: ${e.message}", e)
            ApiResponse.Error(ProviderError(ErrorCodes.NETWORK_ERROR, e.message ?: application.getString(R.string.files_the_host_couldn_t_be)))
        }
    }


    fun clearApiKeyMissingError() {
        _uiState.update {
            it.copy(
                apiKeyMissingError = false,
                userFilesListErrorMessage = if (it.userFilesListErrorMessage == apiKeyMissing) null else it.userFilesListErrorMessage
            )
        }
    }

    // --- Downloads (see DownloadManager) ---

    /** The downloads and their progress, see DownloadManager. */
    val downloads: StateFlow<DownloadsState> get() = downloadManager.downloads

    /** Starts the download of [node] and returns its job. */
    fun initiateDownloadFile(node: StorageNode): Job = downloadManager.download(node)

    /** Stops the download of [node] started on its own (not one of a batch); its unfinished file is deleted. */
    fun cancelDownload(node: StorageNode) = downloadManager.cancel(node)

    /** Stops every download, single files and batches alike. */
    fun cancelAllDownloads() = downloadManager.cancelAll()

    // --- Actions on several files at once ---

    /** Downloads the files one after another, several simultaneous downloads can run into the download limits. */
    fun downloadFilesSequentially(files: List<StorageNode>, title: String? = null) = downloadManager.downloadSequentially(files, title = title)

    /** Downloads the files as zip archive(s), made by the host where it can, see DownloadManager.downloadAsZip. */
    fun downloadFilesAsZip(files: List<StorageNode>, archiveName: String) = downloadManager.downloadAsZip(files, archiveName)

    /** Downloads files and folders of a folder browser, each file on its own or all in one zip, see DownloadManager.downloadItems. */
    fun downloadItems(items: List<StorageNode>, style: DownloadStyle, archiveName: String) =
        downloadManager.downloadItems(items, style, archiveName)

    /** A download of folders waiting to be confirmed for being big, see DownloadManager.confirmation. */
    val downloadConfirmation: StateFlow<DownloadConfirmation?> get() = downloadManager.confirmation

    fun confirmDownload() = downloadManager.confirmDownload()

    fun dismissDownloadConfirmation() = downloadManager.dismissConfirmation()

    /** Shares the file itself with another app, for a host whose files have no link, see DownloadManager.shareFile. */
    fun shareFile(node: StorageNode) = downloadManager.shareFile(node)

    /** Downloads the files of [list] (from the lists overview, where it isn't open), each on its own or all in one zip. */
    fun downloadList(list: FileList, style: DownloadStyle) {
        val lists = provider().lists ?: return
        viewModelScope.launch {
            when (val response = lists.listContents(list.id)) {
                is ApiResponse.Success -> {
                    val files = response.data.files
                    when {
                        files.isEmpty() -> messages.show(application.getString(R.string.files_has_no_files, list.title))
                        style == DownloadStyle.ZIP -> downloadManager.downloadAsZip(files, list.title)
                        else -> downloadManager.downloadSequentially(files, title = list.title)
                    }
                }
                is ApiResponse.Error -> messages.show(application.getString(R.string.files_couldn_t_open, list.title, response.error.message), long = true)
            }
        }
    }


    /** Checks the preconditions of an action on several files and marks it as running. */
    private fun beginBulkOperation(): Boolean {
        if (needsKeyButMissing()) {
            messages.show(apiKeyMissing, long = true)
            return false
        }
        if (_uiState.value.isBulkOperationRunning) return false
        _uiState.update { it.copy(isBulkOperationRunning = true) }
        return true
    }

    /**
     * Ends an action on several files: reports how it went (a partial failure may still have changed something), and lets
     * the other screens reload what it may have changed.
     */
    private fun finishBulkOperation(message: String) {
        _uiState.update { it.copy(isBulkOperationRunning = false) }
        messages.show(message, long = true)
        contentChanges.notifyChanged()
    }

    private fun failureSummary(failures: List<String>): String =
        failures.take(3).joinToString("; ") + if (failures.size > 3) application.resources.getQuantityString(R.plurals.common_and_more, failures.size - 3, failures.size - 3) else ""

    /** There is no endpoint to delete several files everywhere, so this deletes them one by one. */
    fun deleteFiles(files: List<StorageNode>) {
        val targets = files.distinctBy { it.key }
        if (targets.isEmpty() || !beginBulkOperation()) return
        viewModelScope.launch {
            val deletedKeys = mutableSetOf<String>()
            val failures = mutableListOf<String>()
            for (file in targets) {
                when (val response = deleteNode(file)) {
                    is ApiResponse.Success -> deletedKeys.add(file.key)
                    is ApiResponse.Error -> failures.add("${file.name} (${response.error.message.ifBlank { application.getString(R.string.common_unknown_error_lower) }})")
                }
            }
            downloadManager.forget(deletedKeys)
            _uiState.update {
                val openedFileDeleted = it.fileInfo?.key in deletedKeys
                it.copy(
                    userFilesList = it.userFilesList.filterNot { file -> file.key in deletedKeys },
                    fileInfo = if (openedFileDeleted) null else it.fileInfo
                )
            }
            finishBulkOperation(
                when {
                    failures.isNotEmpty() -> application.getString(R.string.files_deleted_of_files_failed, deletedKeys.size, targets.size, failureSummary(failures))
                    deletedKeys.size == 1 -> application.getString(R.string.files_file_deleted)
                    else -> application.getString(R.string.files_files_deleted, deletedKeys.size)
                }
            )
        }
    }

    /** The lists of the user which can be changed, for choosing the list to add files to. */
    suspend fun loadEditableLists(): ApiResponse<List<FileList>> {
        if (needsKeyButMissing()) return ApiResponse.Error(ProviderError(ErrorCodes.API_KEY_MISSING, apiKeyMissing))
        val lists = provider().lists ?: return ApiResponse.Error(ProviderError(ErrorCodes.NOT_SUPPORTED, application.getString(R.string.files_this_host_has_no_lists)))
        return when (val response = lists.lists()) {
            is ApiResponse.Success -> ApiResponse.Success(response.data.filter { it.canEdit })
            is ApiResponse.Error -> ApiResponse.Error(response.error)
        }
    }

    /** Copies the files into a folder, this is a single request for any number of files. */
    fun addFilesToFilesystem(fileIds: List<String>, directoryPath: String) =
        changeFiles(fileIds) { ids -> listEditor.addToFolder(directoryPath, ids) }

    fun createListFromFiles(fileIds: List<String>, title: String) = changeFiles(fileIds) { ids -> listEditor.create(title, ids) }

    /** Adds files to a list; files which are in it already stay where they are. */
    fun addFilesToList(list: FileList, fileIds: List<String>) = changeFiles(fileIds) { ids -> listEditor.add(list, ids) }

    /**
     * Removes files from a list, a list can't be empty so removing all of its files deletes the list. Files
     * are only taken out of the list, they are not deleted.
     */
    fun removeFilesFromList(list: FileList, fileIds: List<String>) = changeFiles(fileIds) { ids -> listEditor.remove(list, ids) }

    /** Runs [change] of the files with [fileIds], if there are any, and reports how it went. */
    private fun changeFiles(fileIds: List<String>, change: suspend (ids: List<String>) -> String) {
        val ids = fileIds.distinct()
        if (ids.isEmpty() || !beginBulkOperation()) return
        viewModelScope.launch { finishBulkOperation(change(ids)) }
    }
}
