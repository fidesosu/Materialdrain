package tools.senko.materialdrain.browser

import tools.senko.materialdrain.search.GlobalSearch
import tools.senko.materialdrain.search.SearchHit
import tools.senko.materialdrain.filesystem.PathSegment
import tools.senko.materialdrain.filesystem.OpenArchive
import tools.senko.materialdrain.archive.ArchivePath
import tools.senko.materialdrain.ui.LocalListLook
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.automirrored.filled.DriveFileMove
import tools.senko.materialdrain.ui.icons.automirrored.filled.PlaylistAdd
import tools.senko.materialdrain.ui.icons.filled.CreateNewFolder
import tools.senko.materialdrain.ui.icons.filled.Delete
import tools.senko.materialdrain.ui.icons.filled.Download
import tools.senko.materialdrain.ui.icons.filled.FolderCopy
import tools.senko.materialdrain.ui.icons.filled.Remove
import tools.senko.materialdrain.ui.icons.filled.SelectAll
import tools.senko.materialdrain.ui.icons.filled.FolderZip
import tools.senko.materialdrain.ui.icons.filled.Link
import tools.senko.materialdrain.ui.icons.filled.Upload
import tools.senko.materialdrain.ui.components.PlaceholderList
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import android.app.Application
import androidx.compose.ui.platform.LocalInspectionMode
import tools.senko.materialdrain.AppContainer
import tools.senko.materialdrain.ui.LocalPlayerSettings
import tools.senko.materialdrain.ui.icons.filled.QueueMusic
import tools.senko.materialdrain.ui.media.addToQueue
import tools.senko.materialdrain.ui.media.rememberPlaceholderArt
import tools.senko.materialdrain.ui.media.rememberPlaybackController
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tools.senko.materialdrain.ui.icons.filled.Description
import tools.senko.materialdrain.files.FileActionRequest
import tools.senko.materialdrain.files.FilesViewModel
import tools.senko.materialdrain.download.DownloadStyle
import tools.senko.materialdrain.files.SelectionAction
import tools.senko.materialdrain.files.key
import tools.senko.materialdrain.files.fileComparator
import tools.senko.materialdrain.filesystem.FilesystemUploadProgress
import tools.senko.materialdrain.filesystem.FilesystemViewModel
import tools.senko.materialdrain.lists.ListViewModel
import tools.senko.materialdrain.provider.api.FileList
import tools.senko.materialdrain.provider.api.ProviderCapability
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageRef
import tools.senko.materialdrain.settings.AppSettings
import tools.senko.materialdrain.ui.icons.filled.CheckBox
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import android.content.res.Resources

private const val LOADING_START_GRACE_MS = 1500L

/** Which of the three views of the account the browser shows; the screen is the same for each, only what it lists and offers differs. */
enum class BrowserMode { FILES, LISTS, FILESYSTEM }

/** A list shown as a folder: opening it shows the files in it. */
private fun FileList.asFolder(): StorageNode = StorageNode(ref = StorageRef(id = id), name = title, isDirectory = true)

/**
 * The one screen behind the Files, Lists and Filesystem tabs. What the config provides decides which tabs exist (see
 * the navigation), and the mode decides what this screen lists and offers:
 * - FILES: the account's files, flat, sortable and filterable.
 * - LISTS: the lists as folders, one level deep, with the one that's open in the path at the top; opening one shows its files.
 * - FILESYSTEM: folders and files with the path at the top, and creating, moving, renaming and uploading.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    mode: BrowserMode,
    filesystemViewModel: FilesystemViewModel,
    filesViewModel: FilesViewModel,
    listViewModel: ListViewModel,
    appSettings: AppSettings,
    // Capabilities this screen's config entry takes away, on top of what the host itself can't do (see ScreenConfig)
    disabledCapabilities: Set<ProviderCapability> = emptySet(),
    // The search modal, opened by the magnifier at the top of the screen (see App.kt)
    showSearchModal: Boolean = false,
    onDismissSearchModal: () -> Unit = {},
    onFileSelected: () -> Unit,
    scrollState: LazyListState,
    /** The scroll position of each folder of the filesystem, by its path; without it, [scrollState] for all of them */
    folderScrollState: ((path: String) -> LazyListState)? = null,
    fabHeight: Dp,
    isFabVisible: Boolean,
    onSelectingChange: (Boolean) -> Unit,
    /** Told the screen's actions for the ⋮ menu at the top (see App.kt), e.g. the filesystem's upload. */
    onActionsChange: (List<ScreenAction>) -> Unit = {},
    /**
     * What the folders' own looks are kept by (see AppSettings.viewLooks): the host and the tab; the folder or the list
     * shown is added to it here
     */
    viewKey: String = "",
    /** Told how the list looks, for the View page of the ⋮ menu at the top (see App.kt) */
    onViewChange: (ViewChoice) -> Unit = {},
    /** Files shared from another app, waiting for the screen they go into (see App.kt): this one, where it takes them */
    sharedUpload: SharedUpload? = null,
    /**
     * Uploads files as new files of the host, for the Files screen's Upload (in the ⋮ menu) and shared files sent to it
     * (see UploadViewModel.uploadNow); null where the host can't take them there
     */
    onUploadFiles: ((List<Uri>) -> Unit)? = null,
    /** Told whether a bar is at the bottom of the screen (the selection's, or one waiting for a place), see App.kt */
    onBottomBarChange: (Boolean) -> Unit = {},
    /** Opens an archive as a folder: the ⋮ menu of one offers it (see FilesViewModel.archiveRefOf); null for no such */
    onBrowseArchive: ((OpenArchive) -> Unit)? = null,
    /** What going back from the top of an archive opened in this Filesystem tab does, when it's not going up a folder. */
    onLeaveArchive: (StorageRef) -> (() -> Unit)? = { null },
    /** The search everywhere, offered when it's on in the settings, and what opens a match of it (see App.kt). */
    globalSearch: GlobalSearch? = null,
    onOpenHit: (SearchHit) -> Unit = {},
    /**
     * The archive this is the browser of, with [mode] the filesystem's, when it was opened from a tab without folders:
     * null for a tab itself
     */
    archiveTab: ArchiveTab? = null
) {
    // The app's texts, for those its callbacks show
    val res = LocalResources.current
    val fsState by filesystemViewModel.uiState.collectAsState()
    val fsDisplayedChildren by filesystemViewModel.displayedChildren.collectAsState()
    val fsDisplayedPath by filesystemViewModel.displayedPath.collectAsState()
    val fileState by filesViewModel.uiState.collectAsState()
    val displayedFiles by filesViewModel.displayedFiles.collectAsState()
    val listState by listViewModel.uiState.collectAsState()
    val listDisplayedFiles by listViewModel.displayedListFiles.collectAsState()
    val openedList = listState.openedList.takeIf { mode == BrowserMode.LISTS }
    val context = LocalContext.current
    // Only whether a transfer runs (and which file an upload is on), not each of its progress ticks: those would redraw the
    // whole screen several times a second. The progress itself is the bar above (see App.kt's TransferBarSlot)
    val downloads = filesViewModel.downloads.collectAsState()
    val downloading by remember(filesViewModel) { derivedStateOf { downloads.value.isDownloading } }
    val fsUploadProgress = filesystemViewModel.uploadProgress.collectAsState()
    val fsUploadStatus by remember(filesystemViewModel) { derivedStateOf { fsUploadProgress.value?.statusLine(res) } }

    // The sort order: shared by every sortable list in the app (see AppSettings.sortField)
    val sortField by appSettings.sortField.collectAsState()
    val sortAscending by appSettings.sortAscending.collectAsState()
    val foldersFirst by appSettings.foldersFirst.collectAsState()

    // A folder just opened, before its files come back sorted (a moment later, off the main thread): sorted here at once,
    // so the screen goes to it with the path instead of the folder left staying a moment longer.
    // Also while a folder's listing has come but not yet sorted (its files still the empty ones it had while it loaded),
    // which would otherwise show it as empty for a moment
    val fsCaughtUp = fsDisplayedPath == fsState.currentPath &&
        !(fsDisplayedChildren.isEmpty() && fsState.visibleChildren.isNotEmpty())
    val fsJustOpened = remember(fsCaughtUp, fsState.currentPath, fsState.visibleChildren, sortField, sortAscending, foldersFirst) {
        if (fsCaughtUp) null else fsState.visibleChildren.sortedWith(fileComparator(sortField, sortAscending, foldersFirst))
    }

    // The lists as folders, sorted again only when the lists change
    val listFolders = remember(listState.lists) { listState.lists.sortedBy { it.title.lowercase() }.map { it.asFolder() } }
    // What this mode lists, and how it loads and fails
    val entries: List<StorageNode> = when (mode) {
        BrowserMode.FILESYSTEM -> fsJustOpened ?: fsDisplayedChildren
        BrowserMode.FILES -> displayedFiles
        BrowserMode.LISTS -> if (openedList == null) listFolders else listDisplayedFiles
    }
    val isLoading = when (mode) {
        BrowserMode.FILESYSTEM -> fsState.isLoading
        BrowserMode.FILES -> fileState.isLoadingUserFiles
        BrowserMode.LISTS -> if (openedList == null) listState.isLoading else listState.isLoadingListFiles
    }
    val errorMessage = when (mode) {
        BrowserMode.FILESYSTEM -> fsState.errorMessage
        BrowserMode.FILES -> fileState.userFilesListErrorMessage
        BrowserMode.LISTS -> if (openedList == null) listState.errorMessage else listState.listFilesErrorMessage
    }
    val keyMissing = when (mode) {
        BrowserMode.FILESYSTEM -> fsState.apiKeyMissingError
        BrowserMode.FILES -> fileState.apiKeyMissingError
        BrowserMode.LISTS -> listState.apiKeyMissingError
    }
    val refresh: () -> Unit = when (mode) {
        BrowserMode.FILESYSTEM -> { { filesystemViewModel.refreshCurrentPath() } }
        // What a search everywhere has kept of them is as old
        BrowserMode.FILES -> { { globalSearch?.forget(filesViewModel.activeHostId); filesViewModel.fetchUserFiles() } }
        BrowserMode.LISTS -> {
            {
                globalSearch?.forget(filesViewModel.activeHostId)
                if (openedList == null) listViewModel.fetchUserLists() else listViewModel.refreshOpenedList()
            }
        }
    }
    // What the body shows (a folder, a list, the lists, the files) and how deep it is, for the slide between them: into a
    // folder from the right, back up from the left (see BrowserContent)
    val pageKey = when (mode) {
        BrowserMode.FILESYSTEM -> "folder:" + fsState.currentPath.trim('/')
        BrowserMode.LISTS -> "list:" + openedList?.id.orEmpty()
        BrowserMode.FILES -> "files"
    }
    val pageDepth = when (mode) {
        BrowserMode.FILESYSTEM -> fsState.pathSegments.size
        BrowserMode.LISTS -> if (openedList != null) 1 else 0
        BrowserMode.FILES -> 0
    }
    // Only a folder the user opened slides in: not the one the tab opens by itself (its first load, a reload, the top
    // folder when the saved one is gone), which would slide in again after the tab already has
    val pageSlides = mode != BrowserMode.FILESYSTEM || fsState.openedByUser
    // Each folder keeps its own scroll position, so going back up is where the folder above was left
    val scrollStateOf: (String) -> LazyListState = { key ->
        if (mode == BrowserMode.FILESYSTEM && folderScrollState != null) folderScrollState(key.removePrefix("folder:")) else scrollState
    }
    // Only the filesystem can be changed here; the files of a list can be removed from it when the list allows
    val canWriteFs = mode == BrowserMode.FILESYSTEM && fsState.canWrite && ProviderCapability.RENAME !in disabledCapabilities
    val canUploadFs = ProviderCapability.UPLOAD !in disabledCapabilities
    val canMkdirFs = ProviderCapability.MKDIR !in disabledCapabilities
    val canDelete = ProviderCapability.DELETE !in disabledCapabilities
    val listCanEdit = openedList?.canEdit == true

    // The circle only when the user pulls to refresh: what's shown is listed again quietly, and a folder or list with
    // nothing to show yet has its placeholder rows (see BrowserContent)
    var userRefreshing by remember { mutableStateOf(false) }
    val isLoadingNow by rememberUpdatedState(isLoading)
    // The keys shown right before a refresh, so the list can tell whether it came back with something new. Null
    // except while a refresh triggered below is in flight (not set on the ViewModels' own initial load)
    var keysBeforeRefresh by remember { mutableStateOf<Set<String>?>(null) }
    // Refreshing keeps the scroll position, same as before — unless it turns up a file which wasn't there already,
    // in which case it's more useful at the top where the new file is than wherever the list happened to be scrolled to
    val triggerRefresh: () -> Unit = {
        keysBeforeRefresh = entries.mapTo(HashSet()) { it.key }
        refresh()
    }
    LaunchedEffect(isLoading) {
        if (!isLoading) userRefreshing = false
    }
    LaunchedEffect(userRefreshing) {
        // A refresh which never started loading (e.g. missing API key) must not leave the indicator stuck
        if (userRefreshing) {
            delay(LOADING_START_GRACE_MS)
            if (!isLoadingNow) userRefreshing = false
        }
    }

    // Selection: being in selection mode is separate from having something selected
    var selecting by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(selecting) { onSelectingChange(selecting) }
    var selectedKeys by rememberSaveable { mutableStateOf<Set<String>>(emptySet()) }
    val selectionMode = selecting
    val exitSelection = {
        selecting = false
        selectedKeys = emptySet()
    }
    val startSelecting = { key: String ->
        selecting = true
        selectedKeys = selectedKeys + key
    }
    val selectedEntries = remember(entries, selectedKeys) { entries.filter { it.key in selectedKeys } }
    // Entries which were deleted, moved or left the view can't stay selected
    LaunchedEffect(entries) {
        if (selectedKeys.isNotEmpty()) {
            val listed = entries.mapTo(HashSet()) { it.key }
            // In the order they were selected, which the songs go to the queue in
            val remaining = selectedKeys.filterTo(LinkedHashSet()) { it in listed }
            if (remaining.size != selectedKeys.size) selectedKeys = remaining
        }
    }
    // A refresh which turned up a file that wasn't shown before jumps to the top, instantly, so the new file is where
    // it's seen; one which didn't change what's new leaves the scroll position alone
    LaunchedEffect(entries) {
        val before = keysBeforeRefresh ?: return@LaunchedEffect
        keysBeforeRefresh = null
        if (entries.any { it.key !in before }) scrollStateOf(pageKey).scrollToItem(0)
    }

    val dialogs = remember { BrowserDialogState() }

    // The background player, for a song's "Add to queue" (only while songs play in the background). Not inside an archive,
    // whose songs have no address to stream from
    val inArchive = mode == BrowserMode.FILESYSTEM && ArchivePath.parse(fsState.currentPath) != null
    val playback = (if (LocalPlayerSettings.current.backgroundAudio && !LocalInspectionMode.current) rememberPlaybackController() else null)
        ?.takeIf { !inArchive }
    val placeholderArt = rememberPlaceholderArt()
    val messages = remember { AppContainer.get(context.applicationContext as Application).uiMessages }

    // The Filesystem screen's own upload button, scoped here (not a FAB) so it works the same whichever navigation
    // style is on
    val filesystemUploadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents(),
        onResult = { uris: List<Uri> -> filesystemViewModel.onFilesPickedForUpload(uris, context) }
    )

    // The Files screen's Upload: picked files go up right away as new files of the host (see onUploadFiles)
    val filesUploadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents(),
        onResult = { uris: List<Uri> -> if (uris.isNotEmpty()) onUploadFiles?.invoke(uris) }
    )

    // Entries of this tab being moved (see FilesystemViewModel.pendingMove): the user browses to the folder they go into,
    // where the bar at the bottom moves them. The folders among them can't be opened meanwhile, nor moved into themselves
    val pendingMove by filesystemViewModel.pendingMove.collectAsState()
    val moving = mode == BrowserMode.FILESYSTEM && pendingMove.isNotEmpty()
    val movedFolders = remember(pendingMove) { pendingMove.filter { it.isDirectory }.map { it.ref.path.trim('/') } }

    // Back: leaves the selection first, then the open list, then goes up a folder (filesystem); at the top, it leaves
    // the entries being moved where they are. At the top, the activity takes the press (see MainActivity).
    BackHandler(enabled = archiveTab != null) { archiveTab?.onBack?.invoke() }
    BackHandler(enabled = moving && !filesystemViewModel.canNavigateToParent()) { filesystemViewModel.cancelMove() }
    BackHandler(enabled = mode == BrowserMode.FILESYSTEM && filesystemViewModel.canNavigateToParent()) {
        filesystemViewModel.navigateToParentPath()
    }
    // Out of an archive opened from its details: back to those, not up to the folder it's in
    val leaveArchive = if (mode != BrowserMode.FILESYSTEM || archiveTab != null) null
        else remember(fsState.currentPath) { filesystemViewModel.archiveAtTop() }?.let(onLeaveArchive)
    BackHandler(enabled = leaveArchive != null) { leaveArchive?.invoke() }
    BackHandler(enabled = openedList != null) { listViewModel.closeList() }
    BackHandler(enabled = selectionMode) { exitSelection() }

    // What happens on tapping an entry
    val onOpen: (StorageNode) -> Unit = { node ->
        when {
            mode == BrowserMode.FILESYSTEM && node.isDirectory && moving && node.ref.path.trim('/') in movedFolders ->
                messages.show(res.getString(R.string.browser_is_being_moved, node.name))
            mode == BrowserMode.FILESYSTEM && node.isDirectory -> filesystemViewModel.navigateToChild(node)
            mode == BrowserMode.LISTS && openedList == null ->
                listState.lists.firstOrNull { it.id == node.ref.id }?.let { listViewModel.openList(it) }
            else -> {
                // The files beside it, in the order they're shown, for a swipe in the details (Look and feel)
                filesViewModel.setNeighbours(entries.filter { !it.isDirectory }, byNode = mode == BrowserMode.FILESYSTEM)
                if (mode == BrowserMode.FILESYSTEM) filesViewModel.setFileInfoFromNode(node)
                else filesViewModel.fetchFileInfo(node.key)
                onFileSelected()
            }
        }
    }

    BrowserDialogs(
        dialogs, mode, filesystemViewModel, filesViewModel, fsState, selectedEntries, onUploadFiles,
        onStarted = exitSelection, onListDeleted = { listViewModel.closeList() }
    )
    // Search: whichever list this mode shows, or everywhere (see GlobalSearch). Back closes it before anything else, as a
    // dialog takes the press itself
    // The last search of this screen, there again when the search is opened again (the list itself is never filtered)
    var searchQuery by rememberSaveable(mode) { mutableStateOf("") }
    if (showSearchModal) {
        BrowserSearch(
            mode, filesystemViewModel, filesViewModel, fsState, openedList,
            files = if (mode == BrowserMode.FILES) fileState.userFilesList else listState.listFiles,
            appSettings = appSettings,
            globalSearch = globalSearch,
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            onOpen = onOpen,
            onOpenHit = onOpenHit,
            onDismiss = onDismissSearchModal
        )
    }

    // What can be done with the selected entries, by mode. The first three are icons on the bar, the rest its menu.
    val files = selectedEntries.filter { !it.isDirectory }
    val allSelected = entries.isNotEmpty() && selectedEntries.size == entries.size
    // The ones already selected stay first, in their order, then the rest as they're shown
    val toggleAll = { selectedKeys = if (allSelected) emptySet() else selectedKeys + entries.map { it.key } }
    val selectAll = SelectionAction(
        label = if (allSelected) stringResource(R.string.browser_deselect_all) else stringResource(R.string.browser_select_all),
        icon = Icons.Filled.SelectAll,
        onClick = toggleAll
    )
    // The selected songs at the end of the background player's queue, in the order they were selected (selectedKeys
    // keeps it); the rest are left out
    val songs = remember(selectedEntries, selectedKeys, playback) {
        if (playback == null) {
            emptyList()
        } else {
            val byKey = selectedEntries.associateBy { it.key }
            selectedKeys.mapNotNull { byKey[it] }.mapNotNull { filesViewModel.queueSongOf(it) }
        }
    }
    val addSongsToQueue = playback?.let { player ->
        SelectionAction(stringResource(R.string.browser_add_to_queue), Icons.Filled.QueueMusic, {
            val wasEmpty = player.mediaItemCount == 0
            songs.forEach { player.addToQueue(it, placeholderArt) }
            messages.show(
                when {
                    wasEmpty -> res.getString(R.string.browser_playing, songs.first().title) + if (songs.size > 1) res.getQuantityString(R.plurals.common_and_more, songs.size - 1, songs.size - 1) else ""
                    songs.size == 1 -> res.getString(R.string.browser_added_to_the_queue)
                    else -> res.getString(R.string.browser_added_songs_to_the_queue, songs.size)
                }
            )
            exitSelection()
        }, enabled = songs.isNotEmpty())
    }
    // The open folder's name, for a zip of what's selected in it
    val folderName = fsState.pathSegments.lastOrNull()?.name ?: fsState.hostName
    val selectionActions: List<SelectionAction> = when (mode) {
        BrowserMode.FILESYSTEM -> buildList {
            // One file is only downloaded; a folder, or several things, each file on its own or all in one zip
            val single = selectedEntries.singleOrNull()
            if (single != null && !single.isDirectory) {
                add(SelectionAction(stringResource(R.string.browser_download), Icons.Filled.Download, { filesViewModel.initiateDownloadFile(single); exitSelection() }))
            } else {
                add(downloadChoices(res, enabled = selectedEntries.isNotEmpty()) { style ->
                    filesViewModel.downloadItems(selectedEntries, style, single?.name ?: folderName)
                    exitSelection()
                })
            }
            // Then browsed to the folder they go into, in this tab itself (see the move bar below)
            if (fsState.canWrite) add(SelectionAction(stringResource(R.string.browser_move), Icons.AutoMirrored.Filled.DriveFileMove, { filesystemViewModel.startMove(selectedEntries); exitSelection() }, enabled = selectedEntries.isNotEmpty() && !fsState.isModifying))
            if (fsState.canDelete && canDelete) add(SelectionAction(stringResource(R.string.browser_delete), Icons.Filled.Delete, { dialogs.deleteSelected = true }, enabled = selectedEntries.isNotEmpty() && !fsState.isModifying, destructive = true))
            addSongsToQueue?.let { add(it) }
            add(selectAll)
        }
        BrowserMode.FILES, BrowserMode.LISTS -> buildList {
            // Each file on its own, or all of them in one archive; one file is only downloaded
            if (files.size <= 1) {
                add(SelectionAction(stringResource(R.string.browser_download), Icons.Filled.Download, { filesViewModel.downloadFilesSequentially(files); exitSelection() }, enabled = files.isNotEmpty()))
            } else {
                add(downloadChoices(res, enabled = true) { style ->
                    if (style == DownloadStyle.ZIP) filesViewModel.downloadFilesAsZip(files, openedList?.title ?: res.getString(R.string.browser_pixeldrain_files))
                    else filesViewModel.downloadFilesSequentially(files)
                    exitSelection()
                })
            }
            if (canDelete) add(SelectionAction(stringResource(R.string.browser_delete), Icons.Filled.Delete, { dialogs.fileAction = FileActionRequest.Delete(files) }, enabled = files.isNotEmpty(), destructive = true))
            add(SelectionAction(stringResource(R.string.files_add_to_list), Icons.AutoMirrored.Filled.PlaylistAdd, { dialogs.fileAction = FileActionRequest.AddToList(files) }, enabled = files.isNotEmpty()))
            add(SelectionAction(stringResource(R.string.browser_add_to_filesystem), Icons.Filled.FolderCopy, { dialogs.fileAction = FileActionRequest.AddToFilesystem(files) }, enabled = files.isNotEmpty()))
            openedList?.takeIf { it.canEdit }?.let { list ->
                // The list's own file count, not the filtered entries (see the single-item action below)
                add(SelectionAction(stringResource(R.string.files_remove_from_this_list), Icons.Filled.Remove, { dialogs.fileAction = FileActionRequest.RemoveFromList(files, list, listState.listFiles.size) }, enabled = files.isNotEmpty()))
            }
            addSongsToQueue?.let { add(it) }
            add(selectAll)
        }
    }

    // The screen's actions in the ⋮ menu at the top (see ScreenMenuEntries for their order): an open list's downloads and
    // Select, for this page; behind New, the Filesystem's upload, new folder and import, while it can be written to
    val listFiles = listState.listFiles
    val screenActions = if (selectionMode) emptyList() else buildList {
        // Always the whole list, even while a filter narrows what's shown: each file on its own, or all in one archive
        if (openedList != null) {
            add(
                ScreenAction(
                    Icons.Filled.Download,
                    if (listFiles.size > 1) stringResource(R.string.browser_download_all) else stringResource(R.string.browser_download),
                    enabled = listFiles.isNotEmpty(),
                    group = ScreenActionGroup.PAGE,
                    choices = if (listFiles.size > 1) {
                        downloadScreenChoices(res) { style ->
                            if (style == DownloadStyle.ZIP) filesViewModel.downloadFilesAsZip(listFiles, openedList.title)
                            else filesViewModel.downloadFilesSequentially(listFiles, title = openedList.title)
                        }
                    } else emptyList()
                ) { filesViewModel.downloadFilesSequentially(listFiles) }
            )
        }
        // The open folder itself, with everything in it
        if (mode == BrowserMode.FILESYSTEM && entries.isNotEmpty()) {
            val folder = StorageNode(ref = StorageRef(path = fsState.currentPath.trim('/')), name = folderName, isDirectory = true)
            add(
                ScreenAction(
                    Icons.Filled.Download,
                    stringResource(R.string.browser_download_this_folder),
                    group = ScreenActionGroup.PAGE,
                    choices = downloadScreenChoices(res) { style -> filesViewModel.downloadItems(listOf(folder), style, folderName) }
                ) {}
            )
        }
        // What a long press on an entry starts, for those who don't know it (not the lists overview, which only opens)
        if (entries.isNotEmpty() && !(mode == BrowserMode.LISTS && openedList == null)) {
            add(ScreenAction(Icons.Filled.CheckBox, stringResource(R.string.browser_select), group = ScreenActionGroup.PAGE) { selecting = true })
        }
        // The Files screen's upload, as the Filesystem's: new files of the host
        if (mode == BrowserMode.FILES && onUploadFiles != null) {
            add(ScreenAction(Icons.Filled.Upload, stringResource(R.string.upload_upload)) { filesUploadLauncher.launch("*/*") })
            add(ScreenAction(Icons.Filled.Description, stringResource(R.string.browser_upload_text)) { dialogs.textUpload = true })
        }
        if (mode == BrowserMode.FILESYSTEM && fsState.canWrite) {
            if (canUploadFs) {
                add(ScreenAction(Icons.Filled.Upload, stringResource(R.string.upload_upload), enabled = !fsState.isModifying && fsUploadStatus == null) { filesystemUploadLauncher.launch("*/*") })
                add(ScreenAction(Icons.Filled.Description, stringResource(R.string.browser_upload_text), enabled = !fsState.isModifying && fsUploadStatus == null) { dialogs.textUpload = true })
            }
            if (canMkdirFs) add(ScreenAction(Icons.Filled.CreateNewFolder, stringResource(R.string.browser_new_folder), enabled = !fsState.isModifying) { dialogs.newFolder = true })
            if (fsState.canImport) add(ScreenAction(Icons.Filled.Link, stringResource(R.string.browser_import_files_by_id), enabled = !fsState.isModifying) { dialogs.importFiles = true })
        }
    }
    val currentOnActionsChange by rememberUpdatedState(onActionsChange)
    SideEffect { currentOnActionsChange(screenActions) }

    val browserLook = rememberBrowserLook(mode, viewKey, fsState.currentPath, openedList, entries, appSettings)
    val currentOnViewChange by rememberUpdatedState(onViewChange)
    SideEffect { currentOnViewChange(browserLook.choice) }

    // The bar of what waits for its place here (entries being moved, shared files), see rememberDestinationBar; with the
    // selection's, what App.kt lifts the button and the snackbars over
    val destinationBar = rememberDestinationBar(
        mode, selectionMode, pendingMove, movedFolders, sharedUpload, fsState, canUploadFs,
        fsUploadBusy = fsUploadStatus != null, filesystemViewModel = filesystemViewModel, onUploadFiles = onUploadFiles
    )
    val bottomBarShown = selectionMode || destinationBar != null
    LaunchedEffect(bottomBarShown) { onBottomBarChange(bottomBarShown) }
    DisposableEffect(Unit) { onDispose { onBottomBarChange(false) } }
    CompositionLocalProvider(LocalListLook provides browserLook.look) {
    BrowserContent(
        mode = mode,
        entries = entries,
        isLoading = isLoading,
        // Only a pull: a folder or list loading by itself shows its placeholder rows, or the files it had (see PlaceholderList)
        refreshing = userRefreshing,
        pageKey = pageKey,
        pageSlides = pageSlides,
        pageDepth = pageDepth,
        scrollStateFor = scrollStateOf,
        onRefresh = {
            userRefreshing = true
            triggerRefresh()
        },
        onRetry = triggerRefresh,
        errorMessage = errorMessage,
        keyMissing = keyMissing,
        // What stops the transfer the bar above this screen shows (see App.kt's TransferBarSlot): the filesystem's upload
        // there, else the downloads. Offered as a Cancel card next to the sorting
        onCancelTransfer = when {
            mode == BrowserMode.FILESYSTEM && fsUploadStatus != null -> { { filesystemViewModel.cancelUpload() } }
            downloading -> { { filesViewModel.cancelAllDownloads() } }
            else -> null
        },
        pathSegments = when {
            mode == BrowserMode.LISTS -> listPath(stringResource(R.string.screen_lists), openedList)
            // What the archive was opened from, over the archive itself
            archiveTab != null -> archiveTab.parents.mapIndexed { index, parent -> PathSegment(parent.name, ArchiveTab.PARENT_PATH + index) } + fsState.pathSegments
            else -> fsState.pathSegments
        },
        onPathSegmentClick = { segment ->
            when {
                archiveTab != null && segment.fullPath.startsWith(ArchiveTab.PARENT_PATH) -> {
                    exitSelection()
                    archiveTab.parents[segment.fullPath.removePrefix(ArchiveTab.PARENT_PATH).toInt()].onOpen()
                }
                mode != BrowserMode.LISTS -> filesystemViewModel.navigateToPathSegment(segment)
                // Back to the lists; what was selected was the list's. The list's own crumb goes nowhere
                openedList != null && segment.fullPath.isEmpty() -> {
                    exitSelection()
                    listViewModel.closeList()
                }
            }
        },
        isModifying = fsState.isModifying,
        uploadStatus = fsUploadStatus,
        openedList = openedList,
        selectionMode = selectionMode,
        selectedKeys = selectedKeys,
        selectedCount = selectedEntries.size,
        selectionActions = selectionActions,
        onExitSelection = { exitSelection() },
        canWriteFs = canWriteFs,
        canDeleteFs = fsState.canDelete && !fsState.isModifying && canDelete,
        canDelete = canDelete,
        listCanEdit = listCanEdit,
        thumbnailFor = { filesViewModel.thumbnailFor(it) },
        shareUrlFor = { node ->
            when {
                !node.isDirectory -> filesViewModel.shareUrlFor(node)
                mode == BrowserMode.LISTS -> node.ref.id?.let { filesViewModel.listShareUrlFor(it) }
                else -> null
            }
        },
        onOpen = onOpen,
        rowActions = BrowserRowActions(
            toggleSelection = { node -> selectedKeys = if (node.key in selectedKeys) selectedKeys - node.key else selectedKeys + node.key },
            startSelecting = { node -> startSelecting(node.key) },
            download = { node, style ->
                when {
                    // A list of the overview, as its files
                    mode == BrowserMode.LISTS && openedList == null ->
                        listState.lists.firstOrNull { it.id == node.ref.id }?.let { filesViewModel.downloadList(it, style) }
                    node.isDirectory -> filesViewModel.downloadItems(listOf(node), style, node.name)
                    else -> filesViewModel.initiateDownloadFile(node)
                }
            },
            downloadHasChoices = { node ->
                if (mode == BrowserMode.LISTS && openedList == null) (listState.lists.firstOrNull { it.id == node.ref.id }?.fileCount ?: 0) > 1
                else node.isDirectory
            },
            shareFile = { node -> filesViewModel.shareFile(node) },
            browse = { node ->
                onBrowseArchive?.let { open ->
                    filesViewModel.archiveRefOf(node)?.let { ref -> { open(OpenArchive(ref, node.name)) } }
                }
            },
            rename = { node -> dialogs.toRename = node },
            move = { node -> filesystemViewModel.startMove(listOf(node)) },
            delete = { node -> if (mode == BrowserMode.FILESYSTEM) dialogs.toDelete = node else dialogs.fileAction = FileActionRequest.Delete(listOf(node)) },
            addToFilesystem = { node -> dialogs.fileAction = FileActionRequest.AddToFilesystem(listOf(node)) },
            addToList = { node -> dialogs.fileAction = FileActionRequest.AddToList(listOf(node)) },
            // The list's own file count, not the filtered entries: removing the last matching file mustn't look like the
            // list itself went empty when a filter just hides the rest
            removeFromList = { node -> openedList?.let { dialogs.fileAction = FileActionRequest.RemoveFromList(listOf(node), it, listState.listFiles.size) } },
            addToQueue = playback?.let { player ->
                { node ->
                    filesViewModel.queueSongOf(node)?.let { song ->
                        val wasEmpty = player.mediaItemCount == 0
                        player.addToQueue(song, placeholderArt)
                        messages.show(if (wasEmpty) res.getString(R.string.browser_playing, node.name) else res.getString(R.string.browser_added_to_the_queue))
                    }
                }
            }
        ),
        fabHeight = fabHeight,
        isFabVisible = isFabVisible,
        destinationBar = destinationBar
    )
    }
}

/**
 * Where an archive opened as a folder came from: the tab, or a list of it ([parents], in the path over the archive), and
 * what going back from its top does ([onBack]).
 */
class ArchiveTab(val parents: List<Parent>, val onBack: () -> Unit) {
    class Parent(val name: String, val onOpen: () -> Unit)

    internal companion object {
        /** What the crumbs of the [parents] have for a path, before their number: not one a host or an archive can have. */
        const val PARENT_PATH = "//parent/"
    }
}

/** What a row of the browser does, besides opening: BrowserScreen's dialogs and ViewModels; nothing in a preview. */
class BrowserRowActions(
    val toggleSelection: (StorageNode) -> Unit = {},
    val startSelecting: (StorageNode) -> Unit = {},
    /** Downloads a file, or a folder or a list as [DownloadStyle] says. */
    val download: (StorageNode, DownloadStyle) -> Unit = { _, _ -> },
    /** Whether an entry's Download offers both styles (a folder, a list of several files), in a page of its menu. */
    val downloadHasChoices: (StorageNode) -> Boolean = { it.isDirectory },
    /** Shares a file itself, for a host whose files have no link. */
    val shareFile: (StorageNode) -> Unit = {},
    /** What opens an archive as a folder; null for what isn't one, or can't be. */
    val browse: (StorageNode) -> (() -> Unit)? = { null },
    val rename: (StorageNode) -> Unit = {},
    val move: (StorageNode) -> Unit = {},
    val delete: (StorageNode) -> Unit = {},
    val addToFilesystem: (StorageNode) -> Unit = {},
    val addToList: (StorageNode) -> Unit = {},
    val removeFromList: (StorageNode) -> Unit = {},
    /** Puts a song at the end of the background player's queue; null while songs don't play in the background. */
    val addToQueue: ((StorageNode) -> Unit)? = null
)

/** "Download" for the selection bar, as each file on its own or all in one zip, chosen in a menu of the two. */
private fun downloadChoices(res: Resources, enabled: Boolean, onDownload: (DownloadStyle) -> Unit) = SelectionAction(
    res.getString(R.string.browser_download),
    Icons.Filled.Download,
    {},
    enabled = enabled,
    choices = listOf(
        SelectionAction(res.getString(R.string.files_separately), Icons.Filled.Download, { onDownload(DownloadStyle.SEPARATELY) }),
        SelectionAction(res.getString(R.string.files_as_one_zip), Icons.Filled.FolderZip, { onDownload(DownloadStyle.ZIP) })
    )
)

/** The same two ways, for a Download of the ⋮ menu at the top of the screen (see ScreenAction.choices). */
private fun downloadScreenChoices(res: Resources, onDownload: (DownloadStyle) -> Unit) = listOf(
    ScreenAction(Icons.Filled.Download, res.getString(R.string.files_separately)) { onDownload(DownloadStyle.SEPARATELY) },
    ScreenAction(Icons.Filled.FolderZip, res.getString(R.string.files_as_one_zip)) { onDownload(DownloadStyle.ZIP) }
)

/** The line under the sort row while the filesystem uploads: which file it's on, of how many. */
private fun FilesystemUploadProgress.statusLine(res: Resources): String = res.getString(R.string.browser_uploading, currentFileName, currentIndex, totalFiles)
