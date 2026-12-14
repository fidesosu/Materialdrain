package tools.senko.materialdrain.browser

import tools.senko.materialdrain.ui.components.AppMenuPages
import tools.senko.materialdrain.ui.icons.automirrored.filled.KeyboardArrowRight
import tools.senko.materialdrain.ui.icons.filled.Tune
import tools.senko.materialdrain.ui.icons.filled.Settings
import tools.senko.materialdrain.ui.icons.filled.CreateNewFolder
import tools.senko.materialdrain.ui.icons.filled.Link
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.automirrored.filled.KeyboardArrowLeft
import tools.senko.materialdrain.ui.icons.filled.Add
import tools.senko.materialdrain.ui.icons.filled.ArrowDownward
import tools.senko.materialdrain.ui.icons.filled.ArrowUpward
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import tools.senko.materialdrain.files.SortOptions
import tools.senko.materialdrain.files.SortableField
import tools.senko.materialdrain.ui.components.AppMenuDivider
import tools.senko.materialdrain.ui.components.AppMenuItem
import tools.senko.materialdrain.ui.components.AppMenuPreview
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews
import tools.senko.materialdrain.ui.icons.filled.Upload
import tools.senko.materialdrain.ui.icons.filled.Check
import tools.senko.materialdrain.ui.icons.filled.Download
import tools.senko.materialdrain.ui.icons.filled.FolderZip
import tools.senko.materialdrain.ui.icons.filled.GridView
import tools.senko.materialdrain.ui.icons.filled.AutoAwesome
import tools.senko.materialdrain.ui.icons.filled.Refresh
import tools.senko.materialdrain.ui.icons.filled.ViewList
import tools.senko.materialdrain.settings.ListLayout
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import androidx.compose.ui.layout.layout

/** The sort order of a sortable list, for the ⋮ menu at the top of its screen (see [ScreenMenuEntries]). */
class SortChoice(val field: SortableField, val ascending: Boolean, val onSelect: (SortableField) -> Unit)

/** Where a [ScreenAction] goes in the ⋮ menu at the top of its screen (see [ScreenMenuEntries]). */
enum class ScreenActionGroup {
    /** At the top, as it is: what's done with the page shown (download an open list, select) */
    PAGE,

    /** Behind New: what makes something new on it (upload, a new folder) */
    NEW
}

/**
 * An action of a screen in the ⋮ menu at its top (see [ScreenMenuEntries]), in its [group]: e.g. the filesystem's upload.
 * With [choices] (Download: each file on its own, or all in one zip), it opens a page of those instead.
 */
data class ScreenAction(
    val icon: ImageVector,
    val description: String,
    val enabled: Boolean = true,
    val group: ScreenActionGroup = ScreenActionGroup.NEW,
    val choices: List<ScreenAction> = emptyList(),
    val onClick: () -> Unit
)

/**
 * How the list a screen shows looks, for the View page of its ⋮ menu (see [ScreenMenuEntries]): as a [grid] or rows,
 * [compact] rows, and whether that's this folder's own look ([custom]) or the Look and feel's defaults, which
 * [defaultLabel] says. [onLayout] and [onCompact] give the folder its own look, [onReset] takes it back to the defaults.
 *
 * A Filesystem folder's look can be for its subfolders too ([subfolders], null where there are none to have it, set with
 * [onSubfolders]); one that has the look of such a folder above it says which ([inheritedFrom]), and that look is then
 * what [defaultLabel] says and [onReset] goes back to. With the Smart layout chosen ([smart]), [grid] is what it picked.
 */
class ViewChoice(
    val grid: Boolean,
    val compact: Boolean,
    val custom: Boolean,
    val defaultLabel: String,
    val onLayout: (ListLayout) -> Unit,
    val onCompact: (Boolean) -> Unit,
    val onReset: () -> Unit,
    val subfolders: Boolean? = null,
    val onSubfolders: (Boolean) -> Unit = {},
    val inheritedFrom: String? = null,
    val smart: Boolean = false
)

/** A page of the ⋮ menu at the top of a screen (see [ScreenMenuEntries]); [Choices], those of a [ScreenAction]. */
enum class ScreenMenuPage { Sort, View, New, Choices }

/**
 * The entries of the ⋮ menu at the top of a screen, in the order they're reached for:
 * - first what's done with the page shown (the [actions] of [ScreenActionGroup.PAGE]: an open list's downloads, Select),
 *   then New, a page of the screen's actions which make something ([ScreenActionGroup.NEW]): what the menu is opened for;
 * - then how the list is shown: Sort by for a sortable list ([sort]), with the field it's sorted on, and View ([view]),
 *   its look, each a page of its own; set less often, they come after;
 * - last Settings, which leaves the screen.
 *
 * [close] closes the menu, which choosing on the Sort by and View pages doesn't, so the change can be seen (see
 * [SortMenuEntries]). [startPage] is the page it opens on, for the previews.
 */
@Composable
fun ScreenMenuEntries(
    close: () -> Unit,
    sort: SortChoice?,
    actions: List<ScreenAction>,
    onOpenSettings: () -> Unit,
    view: ViewChoice? = null,
    startPage: ScreenMenuPage? = null
) {
    val pageActions = actions.filter { it.group == ScreenActionGroup.PAGE }
    val newActions = actions.filter { it.group == ScreenActionGroup.NEW }
    // Remembered in the menu's popup, so each opening starts on the first page
    var page by remember { mutableStateOf(startPage) }
    // The page shown on the second level, kept while going back so it slides out as it was
    var secondPage by remember { mutableStateOf(startPage ?: ScreenMenuPage.Sort) }
    fun open(to: ScreenMenuPage) {
        secondPage = to
        page = to
    }
    // The action whose choices are on the Choices page
    var choicesOf by remember { mutableStateOf(pageActions.firstOrNull { it.choices.isNotEmpty() }) }
    // The pages behind Sort by, View and New. Each one is measured even while another is shown, so the menu keeps one width
    val sortPage: @Composable ColumnScope.() -> Unit = {
        if (sort != null) SortMenuEntries(sort.field, sort.ascending, sort.onSelect, onBack = { page = null })
    }
    val viewPage: @Composable ColumnScope.() -> Unit = {
        if (view != null) ViewMenuEntries(view, onBack = { page = null })
    }
    val newPage: @Composable ColumnScope.() -> Unit = {
        if (newActions.isNotEmpty()) {
            AppMenuItem(stringResource(R.string.browser_new), onClick = { page = null }, leadingIcon = Icons.AutoMirrored.Filled.KeyboardArrowLeft)
            AppMenuDivider()
            newActions.forEach { action ->
                AppMenuItem(
                    text = action.description,
                    leadingIcon = action.icon,
                    enabled = action.enabled,
                    onClick = {
                        close()
                        action.onClick()
                    }
                )
            }
        }
    }
    val choicesPage: @Composable ColumnScope.() -> Unit = {
        choicesOf?.let { action ->
            AppMenuItem(action.description, onClick = { page = null }, leadingIcon = Icons.AutoMirrored.Filled.KeyboardArrowLeft)
            AppMenuDivider()
            action.choices.forEach { choice ->
                AppMenuItem(
                    text = choice.description,
                    leadingIcon = choice.icon,
                    enabled = choice.enabled,
                    onClick = {
                        close()
                        choice.onClick()
                    }
                )
            }
        }
    }
    val pages = mapOf(
        ScreenMenuPage.Sort to sortPage,
        ScreenMenuPage.View to viewPage,
        ScreenMenuPage.New to newPage,
        ScreenMenuPage.Choices to choicesPage
    )
    AppMenuPages(
        showSecondary = page != null,
        primary = {
            // What's done with this page
            pageActions.forEach { action ->
                AppMenuItem(
                    text = action.description,
                    leadingIcon = action.icon,
                    trailingIcon = if (action.choices.isEmpty()) null else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    enabled = action.enabled,
                    onClick = {
                        if (action.choices.isEmpty()) {
                            close()
                            action.onClick()
                        } else {
                            choicesOf = action
                            open(ScreenMenuPage.Choices)
                        }
                    }
                )
            }
            if (newActions.isNotEmpty()) {
                AppMenuItem(
                    stringResource(R.string.browser_new),
                    leadingIcon = Icons.Filled.Add,
                    trailingIcon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    enabled = newActions.any { it.enabled },
                    onClick = { open(ScreenMenuPage.New) }
                )
            }
            // How it's shown
            if ((pageActions.isNotEmpty() || newActions.isNotEmpty()) && (sort != null || view != null)) AppMenuDivider()
            if (sort != null) {
                AppMenuItem(
                    stringResource(R.string.browser_sort_by),
                    leadingIcon = Icons.Filled.Tune,
                    trailingText = SortOptions.find { it.second == sort.field }?.first?.let { stringResource(it) },
                    trailingIcon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    onClick = { open(ScreenMenuPage.Sort) }
                )
            }
            if (view != null) {
                AppMenuItem(
                    stringResource(R.string.browser_view),
                    leadingIcon = if (view.grid) Icons.Filled.GridView else Icons.Filled.ViewList,
                    trailingText = if (view.smart) stringResource(R.string.browser_smart) else if (view.grid) stringResource(R.string.browser_grid) else if (view.compact) stringResource(R.string.browser_compact) else stringResource(R.string.browser_list),
                    trailingIcon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    onClick = { open(ScreenMenuPage.View) }
                )
            }
            if (pageActions.isNotEmpty() || newActions.isNotEmpty() || sort != null || view != null) AppMenuDivider()
            AppMenuItem(stringResource(R.string.browser_settings), leadingIcon = Icons.Filled.Settings, onClick = { close(); onOpenSettings() })
        },
        secondary = { pages.getValue(secondPage)() },
        otherPages = { pages.filterKeys { it != secondPage }.values.forEach { it() } }
    )
}

/**
 * The entries of the View page: "View" going back ([onBack]), the layouts (rows, a grid, and Smart, either by what's shown),
 * Compact rows, whether a Filesystem folder's look is for its subfolders too, and going back to the Look and feel's
 * defaults (or the look of the folder above it has). What's chosen is this folder's own look (see ViewLook), and the menu
 * stays open, so it can be seen.
 */
@Composable
private fun ViewMenuEntries(view: ViewChoice, onBack: () -> Unit) {
    AppMenuItem(stringResource(R.string.browser_view), onClick = onBack, leadingIcon = Icons.AutoMirrored.Filled.KeyboardArrowLeft)
    AppMenuDivider()
    val list = !view.smart && !view.grid
    val grid = !view.smart && view.grid
    AppMenuItem(
        stringResource(R.string.browser_list),
        leadingIcon = Icons.Filled.ViewList,
        active = list,
        trailingIcon = if (list) Icons.Filled.Check else null,
        onClick = { view.onLayout(ListLayout.LIST) }
    )
    AppMenuItem(
        stringResource(R.string.browser_grid),
        leadingIcon = Icons.Filled.GridView,
        active = grid,
        trailingIcon = if (grid) Icons.Filled.Check else null,
        onClick = { view.onLayout(ListLayout.GRID) }
    )
    // Which of the two it picked, while it's chosen
    AppMenuItem(
        stringResource(R.string.browser_smart),
        leadingIcon = Icons.Filled.AutoAwesome,
        supportingText = if (view.smart) stringResource(R.string.browser_here, if (view.grid) stringResource(R.string.browser_grid) else stringResource(R.string.browser_list)) else stringResource(R.string.browser_a_grid_for_pictures_and),
        active = view.smart,
        trailingIcon = if (view.smart) Icons.Filled.Check else null,
        onClick = { view.onLayout(ListLayout.SMART) }
    )
    AppMenuDivider()
    // Only rows have a height to lower; Smart may pick them, so it's chosen for them there too, whichever it picked
    val compactShown = view.compact && (!view.grid || view.smart)
    AppMenuItem(
        stringResource(R.string.browser_compact_rows),
        active = compactShown,
        trailingIcon = if (compactShown) Icons.Filled.Check else null,
        enabled = !view.grid || view.smart,
        onClick = { view.onCompact(!view.compact) }
    )
    AppMenuDivider()
    // What this look is set for: a folder's can be for the ones inside it too, except those with a look of their own
    if (view.subfolders != null) {
        AppMenuItem(
            stringResource(R.string.browser_subfolders_too),
            active = view.subfolders,
            trailingIcon = if (view.subfolders) Icons.Filled.Check else null,
            onClick = { view.onSubfolders(!view.subfolders) }
        )
    }
    AppMenuItem(
        stringResource(R.string.browser_use_the_default),
        leadingIcon = Icons.Filled.Refresh,
        supportingText = when {
            view.custom -> view.inheritedFrom?.let { stringResource(R.string.browser_from_folder_default, it, view.defaultLabel) }
                ?: stringResource(R.string.browser_look_and_feel_default, view.defaultLabel)
            view.inheritedFrom != null -> stringResource(R.string.browser_same_as, view.inheritedFrom)
            else -> stringResource(R.string.browser_already_the_default)
        },
        enabled = view.custom,
        onClick = view.onReset
    )
}

/**
 * The entries of the sort page: "Sort by" going back ([onBack]), then the fields, the one sorted on with its direction.
 * Choosing a field leaves the menu open, so the effect can be seen and the direction flipped again: reselecting the field
 * already sorted on flips its direction (see AppSettings.changeSortOrder).
 */
@Composable
private fun SortMenuEntries(
    sortField: SortableField,
    sortAscending: Boolean,
    onSortFieldSelected: (SortableField) -> Unit,
    onBack: () -> Unit
) {
    AppMenuItem(stringResource(R.string.browser_sort_by), onClick = onBack, leadingIcon = Icons.AutoMirrored.Filled.KeyboardArrowLeft)
    AppMenuDivider()
    SortOptions.forEach { (name, field) ->
        val selected = field == sortField
        AppMenuItem(
            text = stringResource(name),
            active = selected,
            trailingIcon = if (!selected) null else if (sortAscending) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
            trailingIconDescription = if (sortAscending) stringResource(R.string.browser_ascending) else stringResource(R.string.browser_descending),
            onClick = { onSortFieldSelected(field) }
        )
    }
}

/** The space between the cards of the status row. */
internal val SortRowGap = 8.dp

// ---- Previews ----

/** The filesystem's ⋮ menu, open: New, Sort by (sorted on name), View, and Settings; and an open list's, its downloads first. */
@ThemePreviews
@Composable
private fun ScreenMenuPreview() {
    PreviewTheme(padding = 8.dp) {
        Row {
            AppMenuPreview { ScreenMenuEntries({}, PreviewSort, PreviewActions, onOpenSettings = {}, view = PreviewView) }
            AppMenuPreview { ScreenMenuEntries({}, PreviewSort, PreviewListActions, onOpenSettings = {}, view = PreviewView) }
        }
    }
}

/** Its pages: the sorting (on size, largest first), View (this folder's own grid, for its subfolders too) and New. */
@ThemePreviews
@Composable
private fun ScreenMenuPagesPreview() {
    PreviewTheme(padding = 8.dp) {
        Row {
            AppMenuPreview {
                ScreenMenuEntries({}, SortChoice(SortableField.SIZE, ascending = false) {}, PreviewActions, onOpenSettings = {}, view = PreviewView, startPage = ScreenMenuPage.Sort)
            }
            AppMenuPreview {
                ScreenMenuEntries(
                    {}, PreviewSort, PreviewActions, onOpenSettings = {},
                    view = ViewChoice(grid = true, compact = false, custom = true, defaultLabel = "List", {}, {}, {}, subfolders = true),
                    startPage = ScreenMenuPage.View
                )
            }
            AppMenuPreview { ScreenMenuEntries({}, PreviewSort, PreviewActions, onOpenSettings = {}, view = PreviewView, startPage = ScreenMenuPage.New) }
        }
    }
}

private val PreviewSort = SortChoice(SortableField.NAME, ascending = true) {}
private val PreviewView = ViewChoice(grid = false, compact = false, custom = false, defaultLabel = "List", {}, {}, {})
private val PreviewActions = listOf(
    ScreenAction(Icons.Filled.Upload, "Upload") {},
    ScreenAction(Icons.Filled.CreateNewFolder, "New folder") {},
    ScreenAction(Icons.Filled.Link, "Import files by ID") {}
)
private val PreviewListActions = listOf(
    ScreenAction(
        Icons.Filled.Download,
        "Download all",
        group = ScreenActionGroup.PAGE,
        choices = listOf(ScreenAction(Icons.Filled.Download, "Separately") {}, ScreenAction(Icons.Filled.FolderZip, "As one ZIP") {})
    ) {}
)
