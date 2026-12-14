package tools.senko.materialdrain.browser

import tools.senko.materialdrain.search.GlobalSearch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import tools.senko.materialdrain.files.FilesViewModel
import tools.senko.materialdrain.files.key
import tools.senko.materialdrain.files.fileComparator
import tools.senko.materialdrain.filesystem.FilesystemViewModel
import tools.senko.materialdrain.lists.ListViewModel
import tools.senko.materialdrain.provider.api.FileList
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageRef
import tools.senko.materialdrain.settings.AppSettings
import tools.senko.materialdrain.files.FilesUiState
import tools.senko.materialdrain.filesystem.FilesystemUiState
import tools.senko.materialdrain.lists.ListsUiState

/**
 * What the browser's tab has open: a folder, the files, the lists, or a list's files. Its [entries] in the order they're
 * shown, how it loads and fails, and what [refresh]es it.
 *
 * [key] says which page it is and [depth] how deep, for the slide between them: into a folder from the right, back up from
 * the left (see BrowserContent), when it [slides] at all.
 */
internal class BrowserPageState(
    val key: String,
    val depth: Int,
    val entries: List<StorageNode>,
    val isLoading: Boolean,
    val errorMessage: String?,
    val keyMissing: Boolean,
    val slides: Boolean = true,
    val refresh: () -> Unit
)

/** A list shown as a folder: opening it shows the files in it. */
private fun FileList.asFolder(): StorageNode = StorageNode(ref = StorageRef(id = id), name = title, isDirectory = true)

@Composable
internal fun rememberBrowserPageState(
    mode: BrowserMode,
    filesystemViewModel: FilesystemViewModel,
    filesViewModel: FilesViewModel,
    listViewModel: ListViewModel,
    fsState: FilesystemUiState,
    fileState: FilesUiState,
    listState: ListsUiState,
    openedList: FileList?,
    appSettings: AppSettings,
    globalSearch: GlobalSearch?
): BrowserPageState {
    val fsDisplayedChildren by filesystemViewModel.displayedChildren.collectAsState()
    val fsDisplayedPath by filesystemViewModel.displayedPath.collectAsState()
    val displayedFiles by filesViewModel.displayedFiles.collectAsState()
    val listDisplayedFiles by listViewModel.displayedListFiles.collectAsState()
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
    // What a search everywhere has kept of the files and lists is as old as they are
    val forgetSearched = { globalSearch?.forget(filesViewModel.activeHostId) }
    return when {
        mode == BrowserMode.FILESYSTEM -> BrowserPageState(
            key = "folder:" + fsState.currentPath.trim('/'),
            depth = fsState.pathSegments.size,
            entries = fsJustOpened ?: fsDisplayedChildren,
            isLoading = fsState.isLoading,
            errorMessage = fsState.errorMessage,
            keyMissing = fsState.apiKeyMissingError,
            // Only a folder the user opened: not the one the tab opens by itself (its first load, a reload, the top folder
            // when the saved one is gone), which would slide in again after the tab already has
            slides = fsState.openedByUser,
            refresh = { filesystemViewModel.refreshCurrentPath() }
        )
        mode == BrowserMode.FILES -> BrowserPageState(
            key = "files",
            depth = 0,
            entries = displayedFiles,
            isLoading = fileState.isLoadingUserFiles,
            errorMessage = fileState.userFilesListErrorMessage,
            keyMissing = fileState.apiKeyMissingError,
            refresh = { forgetSearched(); filesViewModel.fetchUserFiles() }
        )
        openedList == null -> BrowserPageState(
            key = "list:",
            depth = 0,
            entries = listFolders,
            isLoading = listState.isLoading,
            errorMessage = listState.errorMessage,
            keyMissing = listState.apiKeyMissingError,
            refresh = { forgetSearched(); listViewModel.fetchUserLists() }
        )
        else -> BrowserPageState(
            key = "list:" + openedList.id,
            depth = 1,
            entries = listDisplayedFiles,
            isLoading = listState.isLoadingListFiles,
            errorMessage = listState.listFilesErrorMessage,
            keyMissing = listState.apiKeyMissingError,
            refresh = { forgetSearched(); listViewModel.refreshOpenedList() }
        )
    }
}
