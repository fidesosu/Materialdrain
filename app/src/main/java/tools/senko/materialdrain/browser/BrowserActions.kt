package tools.senko.materialdrain.browser

import tools.senko.materialdrain.filesystem.FilesystemUiState
import tools.senko.materialdrain.filesystem.OpenArchive
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.automirrored.filled.DriveFileMove
import tools.senko.materialdrain.ui.icons.automirrored.filled.PlaylistAdd
import tools.senko.materialdrain.ui.icons.filled.CreateNewFolder
import tools.senko.materialdrain.ui.icons.filled.Delete
import tools.senko.materialdrain.ui.icons.filled.Download
import tools.senko.materialdrain.ui.icons.filled.FolderCopy
import tools.senko.materialdrain.ui.icons.filled.Remove
import tools.senko.materialdrain.ui.icons.filled.FolderZip
import tools.senko.materialdrain.ui.icons.filled.Link
import tools.senko.materialdrain.ui.icons.filled.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import tools.senko.materialdrain.ui.icons.filled.QueueMusic
import tools.senko.materialdrain.ui.media.addToQueue
import tools.senko.materialdrain.ui.icons.filled.Description
import tools.senko.materialdrain.files.FileActionRequest
import tools.senko.materialdrain.files.FilesViewModel
import tools.senko.materialdrain.download.DownloadStyle
import tools.senko.materialdrain.files.SelectionAction
import tools.senko.materialdrain.filesystem.FilesystemViewModel
import tools.senko.materialdrain.provider.api.FileList
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageRef
import tools.senko.materialdrain.ui.icons.filled.CheckBox
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import android.content.res.Resources
import tools.senko.materialdrain.lists.ListsUiState
import androidx.media3.common.Player
import tools.senko.materialdrain.ui.media.QueueSong
import tools.senko.materialdrain.UiMessages

/** Puts songs at the end of the background [player]'s queue, where they wait their turn, and says so. */
internal class BrowserSongQueue(private val player: Player, private val placeholderArt: ByteArray, private val messages: UiMessages, private val res: Resources) {
    fun add(songs: List<QueueSong>) {
        val wasEmpty = player.mediaItemCount == 0
        songs.forEach { player.addToQueue(it, placeholderArt) }
        messages.show(
            when {
                wasEmpty -> res.getString(R.string.browser_playing, songs.first().title) + if (songs.size > 1) res.getQuantityString(R.plurals.common_and_more, songs.size - 1, songs.size - 1) else ""
                songs.size == 1 -> res.getString(R.string.browser_added_to_the_queue)
                else -> res.getString(R.string.browser_added_songs_to_the_queue, songs.size)
            }
        )
    }
}

/**
 * What can be done in the browser with what it shows, by [mode]: with what's selected ([ofSelection]), with the page
 * itself ([ofScreen]) and with one entry ([ofRow]). What needs more from the user opens one of the [dialogs]. [queue] is
 * null while songs don't play in the background.
 */
internal class BrowserActions(
    private val mode: BrowserMode,
    private val openedList: FileList?,
    private val fsState: FilesystemUiState,
    private val listState: ListsUiState,
    private val filesystemViewModel: FilesystemViewModel,
    private val filesViewModel: FilesViewModel,
    private val dialogs: BrowserDialogState,
    private val queue: BrowserSongQueue?,
    private val canDelete: Boolean,
    private val res: Resources
) {
    // The open folder's name, for a zip of what's selected in it
    private val folderName = fsState.pathSegments.lastOrNull()?.name ?: fsState.hostName
    private val listFiles = listState.listFiles

    /**
     * Of the [selected] entries, [songs] among them: the first three are icons on the selection's bar, the rest its menu,
     * with [selectAll] at its end. [exitSelection] leaves the selection once something was done with it.
     */
    @Composable
    fun ofSelection(selected: List<StorageNode>, songs: List<QueueSong>, selectAll: SelectionAction, exitSelection: () -> Unit): List<SelectionAction> {
        val files = selected.filter { !it.isDirectory }
        val addSongsToQueue = queue?.let { queue ->
            SelectionAction(stringResource(R.string.browser_add_to_queue), Icons.Filled.QueueMusic, {
                queue.add(songs)
                exitSelection()
            }, enabled = songs.isNotEmpty())
        }
        return when (mode) {
            BrowserMode.FILESYSTEM -> buildList {
                // One file is only downloaded; a folder, or several things, each file on its own or all in one zip
                val single = selected.singleOrNull()
                if (single != null && !single.isDirectory) {
                    add(SelectionAction(stringResource(R.string.browser_download), Icons.Filled.Download, { filesViewModel.initiateDownloadFile(single); exitSelection() }))
                } else {
                    add(downloadChoices(res, enabled = selected.isNotEmpty()) { style ->
                        filesViewModel.downloadItems(selected, style, single?.name ?: folderName)
                        exitSelection()
                    })
                }
                // Then browsed to the folder they go into, in this tab itself (see DestinationBar)
                if (fsState.canWrite) add(SelectionAction(stringResource(R.string.browser_move), Icons.AutoMirrored.Filled.DriveFileMove, { filesystemViewModel.startMove(selected); exitSelection() }, enabled = selected.isNotEmpty() && !fsState.isModifying))
                if (fsState.canDelete && canDelete) add(SelectionAction(stringResource(R.string.browser_delete), Icons.Filled.Delete, { dialogs.deleteSelected = true }, enabled = selected.isNotEmpty() && !fsState.isModifying, destructive = true))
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
                    // The list's own file count, not the filtered entries (see ofRow)
                    add(SelectionAction(stringResource(R.string.files_remove_from_this_list), Icons.Filled.Remove, { dialogs.fileAction = FileActionRequest.RemoveFromList(files, list, listState.listFiles.size) }, enabled = files.isNotEmpty()))
                }
                addSongsToQueue?.let { add(it) }
                add(selectAll)
            }
        }
    }

    /**
     * Of the page, in the ⋮ menu at the top (see ScreenMenuEntries for their order): an open list's downloads and Select,
     * for this page; behind New, the Filesystem's upload, new folder and import, while it can be written to. [pickFiles]
     * lets the user pick what to upload, where that [canUpload]; not while [uploading] into a folder already.
     */
    @Composable
    fun ofScreen(
        entries: List<StorageNode>,
        canUpload: Boolean,
        canMkdir: Boolean,
        uploading: Boolean,
        pickFiles: () -> Unit,
        startSelecting: () -> Unit
    ): List<ScreenAction> = buildList {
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
            add(ScreenAction(Icons.Filled.CheckBox, stringResource(R.string.browser_select), group = ScreenActionGroup.PAGE) { startSelecting() })
        }
        // The Files screen's upload, as the Filesystem's: new files of the host
        if (mode == BrowserMode.FILES && canUpload) {
            add(ScreenAction(Icons.Filled.Upload, stringResource(R.string.upload_upload)) { pickFiles() })
            add(ScreenAction(Icons.Filled.Description, stringResource(R.string.browser_upload_text)) { dialogs.textUpload = true })
        }
        if (mode == BrowserMode.FILESYSTEM && fsState.canWrite) {
            if (canUpload) {
                add(ScreenAction(Icons.Filled.Upload, stringResource(R.string.upload_upload), enabled = !fsState.isModifying && !uploading) { pickFiles() })
                add(ScreenAction(Icons.Filled.Description, stringResource(R.string.browser_upload_text), enabled = !fsState.isModifying && !uploading) { dialogs.textUpload = true })
            }
            if (canMkdir) add(ScreenAction(Icons.Filled.CreateNewFolder, stringResource(R.string.browser_new_folder), enabled = !fsState.isModifying) { dialogs.newFolder = true })
            if (fsState.canImport) add(ScreenAction(Icons.Filled.Link, stringResource(R.string.browser_import_files_by_id), enabled = !fsState.isModifying) { dialogs.importFiles = true })
        }
    }

    /** Of one entry, in its row's ⋮ menu. */
    fun ofRow(
        toggleSelection: (StorageNode) -> Unit,
        startSelecting: (StorageNode) -> Unit,
        onBrowseArchive: ((OpenArchive) -> Unit)?
    ) = BrowserRowActions(
        toggleSelection = toggleSelection,
        startSelecting = startSelecting,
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
        addToQueue = queue?.let { queue -> { node -> filesViewModel.queueSongOf(node)?.let { queue.add(listOf(it)) } } }
    )
}

/** What a row of the browser does, besides opening: see [BrowserActions.ofRow]; nothing in a preview. */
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
