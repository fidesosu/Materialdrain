package tools.senko.materialdrain.browser

import tools.senko.materialdrain.filesystem.FilesystemUiState
import tools.senko.materialdrain.search.GlobalSearch
import tools.senko.materialdrain.search.SearchHit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import tools.senko.materialdrain.files.FilesViewModel
import tools.senko.materialdrain.files.fileComparator
import tools.senko.materialdrain.filesystem.FilesystemViewModel
import tools.senko.materialdrain.provider.api.FileList
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.settings.AppSettings
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R

/**
 * The search of the browser: of the page it was opened on ([files], or the open folder and all in it), or everywhere, with
 * the chips to choose between the two where there's a choice. [onOpen] opens a match of the page, [onOpenHit] one of
 * everywhere.
 */
@Composable
internal fun BrowserSearch(
    mode: BrowserMode,
    filesystemViewModel: FilesystemViewModel,
    filesViewModel: FilesViewModel,
    fsState: FilesystemUiState,
    openedList: FileList?,
    files: List<StorageNode>,
    appSettings: AppSettings,
    globalSearch: GlobalSearch?,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpen: (StorageNode) -> Unit,
    onOpenHit: (SearchHit) -> Unit,
    onDismiss: () -> Unit
) {
    val res = LocalResources.current
    val sortField by appSettings.sortField.collectAsState()
    val sortAscending by appSettings.sortAscending.collectAsState()
    val foldersFirst by appSettings.foldersFirst.collectAsState()
    val resultLimit by appSettings.searchResultLimit.collectAsState()
    val globalSearchOn by appSettings.globalSearch.collectAsState()
    val allHosts by appSettings.searchAllHosts.collectAsState()
    val lastEverywhere by appSettings.searchEverywhere.collectAsState()
    // The lists overview is just titles: there's nothing to search in but everywhere
    val onListsOverview = mode == BrowserMode.LISTS && openedList == null
    val canSearchEverywhere = globalSearchOn && globalSearch != null
    val everywhere = canSearchEverywhere && (lastEverywhere || onListsOverview)
    // Everything there is to look in: the modal does its own matching and sorting, and never changes the list itself.
    // One modal for all of it, so changing between this page and everywhere keeps what's typed
    val here = rememberPageSearch(mode, filesystemViewModel, fsState, active = !everywhere, files = files)
    val search = if (everywhere) rememberSearchEverywhere(globalSearch, allHosts, typed = query.isNotBlank()) else here
    val activeHostId = filesViewModel.activeHostId
    SearchModal(
        query = query,
        onQueryChange = onQueryChange,
        candidates = search.candidates,
        order = remember(sortField, sortAscending, foldersFirst, mode, everywhere) {
            fileComparator(sortField, sortAscending, directoriesFirst = foldersFirst && (everywhere || mode == BrowserMode.FILESYSTEM))
        },
        resultLimit = resultLimit,
        // The pictures are asked for with the active host's login, so another host's can't be
        thumbnailFor = { hit -> if (hit.place == null || hit.place.hostId == activeHostId) filesViewModel.thumbnailFor(hit.node) else null },
        placeholder = when {
            everywhere -> stringResource(if (allHosts) R.string.settings_search_all_hosts else R.string.settings_search_all_pages)
            mode == BrowserMode.FILESYSTEM -> stringResource(R.string.browser_search_this_folder_and_its)
            openedList != null -> stringResource(R.string.browser_search, openedList.title)
            else -> stringResource(R.string.browser_search_your_files)
        },
        onResultClick = { hit -> if (hit.place == null) onOpen(hit.node) else onOpenHit(hit) },
        onDismiss = onDismiss,
        locationOf = { hit -> if (hit.place == null) search.locationOf(hit) else placeLabel(hit, hit.place, withHost = allHosts, res) },
        status = search.status,
        scope = if (!canSearchEverywhere || onListsOverview) null else SearchScope(
            page = when (mode) {
                BrowserMode.FILESYSTEM -> stringResource(R.string.browser_this_folder)
                BrowserMode.FILES -> stringResource(R.string.settings_files)
                BrowserMode.LISTS -> openedList?.title.orEmpty()
            },
            everywhere = everywhere,
            onChange = appSettings.searchEverywhere::set
        )
    )
}
