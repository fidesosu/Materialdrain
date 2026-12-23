package tools.senko.materialdrain.browser

import tools.senko.materialdrain.ui.LocalListLook
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import tools.senko.materialdrain.files.previewMimeType
import androidx.compose.ui.platform.LocalResources
import tools.senko.materialdrain.provider.api.FileList
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.settings.AppSettings
import tools.senko.materialdrain.settings.ListLayout
import tools.senko.materialdrain.settings.ViewLook
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import tools.senko.materialdrain.ui.ListLook

/** How a page of the browser looks, and what the View page of the ⋮ menu at the top offers to change of it. */
internal class BrowserLook(val look: ListLook, val choice: ViewChoice)

/**
 * The look of the page shown, of [entries]: its own (View in the ⋮ menu at the top), else the one of a folder above it
 * that's for its subfolders too, else the Look and feel's (LocalListLook). [folderPath] is the Filesystem's open folder,
 * [viewKey] what the looks of this tab are kept by.
 */
@Composable
internal fun rememberBrowserLook(
    mode: BrowserMode,
    viewKey: String,
    folderPath: String,
    openedList: FileList?,
    entries: List<StorageNode>,
    appSettings: AppSettings
): BrowserLook {
    val res = LocalResources.current
    val shownViewKey = when (mode) {
        BrowserMode.FILESYSTEM -> "$viewKey:path:${folderPath.trim('/')}"
        BrowserMode.LISTS -> openedList?.let { "$viewKey:list:${it.id}" } ?: "$viewKey:lists"
        BrowserMode.FILES -> viewKey
    }
    val viewLooks by appSettings.viewLooks.collectAsState()
    val ownLook = viewLooks[shownViewKey]
    // The nearest folder above this one whose look is for its subfolders too (see ViewLook.subfolders): this one has that
    // look where it has none of its own, over the Look and feel's
    val inheritedPath = if (mode != BrowserMode.FILESYSTEM) null else {
        generateSequence(folderPath.trim('/')) { path -> if (path.isEmpty()) null else path.substringBeforeLast('/', "") }
            .drop(1)
            .firstOrNull { viewLooks["$viewKey:path:$it"]?.subfolders == true }
    }
    val inheritedLook = inheritedPath?.let { viewLooks["$viewKey:path:$it"] }
    val defaultLook = LocalListLook.current
    val defaultLayout = if (defaultLook.grid) ListLayout.GRID else ListLayout.LIST
    val fallbackLayout = inheritedLook?.layout ?: defaultLayout
    val fallbackCompact = inheritedLook?.compact ?: defaultLook.compact
    val listLayout = ownLook?.layout ?: fallbackLayout
    // Smart: a grid for what's mostly pictures and videos, rows for the rest
    val smartGrid = remember(entries) { smartLayoutIsGrid(entries) }
    val look = defaultLook.copy(
        grid = when (listLayout) {
            ListLayout.GRID -> true
            ListLayout.LIST -> false
            ListLayout.SMART -> smartGrid
        },
        compact = ownLook?.compact ?: fallbackCompact
    )
    val choice = ViewChoice(
        grid = look.grid,
        compact = look.compact,
        custom = ownLook != null,
        defaultLabel = when {
            fallbackLayout == ListLayout.SMART -> stringResource(R.string.browser_smart)
            fallbackLayout == ListLayout.GRID -> stringResource(R.string.browser_grid)
            fallbackCompact -> stringResource(R.string.browser_compact_rows)
            else -> stringResource(R.string.browser_list)
        },
        onLayout = { layout -> appSettings.setViewLook(shownViewKey, (ownLook ?: ViewLook()).copy(layout = layout)) },
        onCompact = { compact -> appSettings.setViewLook(shownViewKey, (ownLook ?: ViewLook()).copy(compact = compact)) },
        onReset = { appSettings.setViewLook(shownViewKey, null) },
        subfolders = if (mode == BrowserMode.FILESYSTEM) ownLook?.subfolders == true else null,
        // Turned on, the look shown becomes this folder's own, for its subfolders too, whichever it had it from
        onSubfolders = { on ->
            appSettings.setViewLook(
                shownViewKey,
                if (on) ViewLook(listLayout, look.compact, subfolders = true)
                else ownLook?.copy(subfolders = false)
            )
        },
        inheritedFrom = inheritedPath?.let { path -> if (path.isEmpty()) res.getString(R.string.browser_the_top_folder) else path.substringAfterLast('/') },
        smart = listLayout == ListLayout.SMART
    )
    return BrowserLook(look, choice)
}

/**
 * What the Smart layout picks for [entries] (see ListLayout.SMART): the grid where more than half of the files are
 * pictures or videos, which are seen by their pictures; rows for the rest (songs, documents, archives), which are told
 * apart by their names, and for a folder of only folders.
 */
private fun smartLayoutIsGrid(entries: List<StorageNode>): Boolean {
    val files = entries.filter { !it.isDirectory }
    if (files.isEmpty()) return false
    val visual = files.count { node -> node.previewMimeType()?.let { it.startsWith("image/") || it.startsWith("video/") } == true }
    return visual * 2 > files.size
}
