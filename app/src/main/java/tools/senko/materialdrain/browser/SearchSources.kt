package tools.senko.materialdrain.browser

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import tools.senko.materialdrain.Screen
import tools.senko.materialdrain.filesystem.FilesystemUiState
import tools.senko.materialdrain.filesystem.FilesystemViewModel
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.search.GlobalSearch
import tools.senko.materialdrain.search.HitPlace
import tools.senko.materialdrain.search.SearchCandidates
import tools.senko.materialdrain.search.SearchHit

/** What the search modal looks in ([candidates]), how that's going ([status]) and where in it a match is ([locationOf]). */
internal class SearchIn(val candidates: SearchCandidates, val status: String?, val locationOf: (SearchHit) -> String? = { null })

/**
 * The page the search was opened on: the open folder and everything under it, or else [files] (the account's, or a
 * list's). The folders are only looked through while it's the one searched in ([active]).
 */
@Composable
internal fun rememberPageSearch(
    mode: BrowserMode,
    filesystemViewModel: FilesystemViewModel,
    fsState: FilesystemUiState,
    active: Boolean,
    files: List<StorageNode>
): SearchIn {
    if (mode != BrowserMode.FILESYSTEM) return SearchIn(remember(files) { SearchCandidates.of(files) }, status = null)
    // Looked through while the search is open (see FilesystemViewModel.indexFolderTree); until the first of it arrives,
    // the open folder itself
    DisposableEffect(active) {
        if (active) filesystemViewModel.indexFolderTree()
        onDispose { if (active) filesystemViewModel.pauseFolderTreeIndex() }
    }
    val treeIndex by filesystemViewModel.treeIndex.collectAsState()
    val root = fsState.currentPath.trim('/')
    val tree = treeIndex?.takeIf { it.root == root }
    val nodes = tree?.nodes?.takeIf { it.isNotEmpty() } ?: fsState.visibleChildren
    return SearchIn(
        candidates = remember(nodes) { SearchCandidates.of(nodes) },
        status = when {
            tree == null -> null
            !tree.done -> stringResource(R.string.browser_looking_through_subfolders_so_far, tree.foldersScanned)
            tree.foldersFailed > 0 -> pluralStringResource(R.plurals.browser_folders_couldn_t_be_opened, tree.foldersFailed, tree.foldersFailed)
            else -> null
        },
        locationOf = { hit ->
            val parent = hit.node.ref.path.trim('/').substringBeforeLast('/', "")
            parent.removePrefix(root).trim('/').ifEmpty { null }?.let { "in $it" }
        }
    )
}

/**
 * Every page of the active host, or of [allHosts], looked through while this is shown. The other hosts only join in once
 * something is [typed].
 */
@Composable
internal fun rememberSearchEverywhere(globalSearch: GlobalSearch, allHosts: Boolean, typed: Boolean): SearchIn {
    LaunchedEffect(globalSearch, allHosts, typed) { globalSearch.start(allHosts, typed) }
    DisposableEffect(globalSearch) { onDispose { globalSearch.stop() } }
    val state by globalSearch.state.collectAsState()
    val status = listOfNotNull(
        when {
            !state.searching -> null
            state.foldersScanned > 0 -> stringResource(R.string.browser_looking_through_folders_so_far, state.foldersScanned)
            else -> stringResource(R.string.browser_looking)
        },
        if (state.limited) stringResource(R.string.browser_too_much_to_search_it) else null,
        if (state.hostsFailed > 0) pluralStringResource(R.plurals.browser_hosts_couldn_t_be_searched, state.hostsFailed, state.hostsFailed) else null,
        if (!state.searching && state.foldersFailed > 0) {
            pluralStringResource(R.plurals.browser_folders_couldn_t_be_opened, state.foldersFailed, state.foldersFailed)
        } else null
    )
    return SearchIn(remember(state.hits) { SearchCandidates.ofHits(state.hits) }, status.joinToString("\n").ifEmpty { null })
}

/**
 * Where [hit] is, as its card says it: the tab ("Files"), and in it the folder ("Filesystem › Photos/2026") or the list.
 * With matches of several hosts ([withHost]), the host before it. A list itself says how many files it has.
 */
internal fun placeLabel(hit: SearchHit, place: HitPlace, withHost: Boolean, resources: Resources): String {
    val tab = place.tab.config?.name?.takeIf { it.isNotBlank() } ?: resources.getString(place.tab.screen.titleRes)
    val list = place.list
    val inside = when {
        list != null -> list.title.takeUnless { hit.node.isDirectory }
        place.tab.screen == Screen.Filesystem -> 
            hit.node.ref.path.trim('/').substringBeforeLast('/', "").removePrefix(place.root).trim('/').ifEmpty { null }
        else -> null
    }
    return listOfNotNull(
        if (withHost) place.hostName else null,
        if (inside == null) tab else resources.getString(R.string.browser_place_in, tab, inside),
        if (list != null && hit.node.isDirectory) resources.getQuantityString(R.plurals.common_files, list.fileCount, list.fileCount) else null
    ).joinToString(" • ")
}
