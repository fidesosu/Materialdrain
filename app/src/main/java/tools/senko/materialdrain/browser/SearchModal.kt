package tools.senko.materialdrain.browser

import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilterChip
import tools.senko.materialdrain.provider.api.StorageRef
import tools.senko.materialdrain.provider.api.FileList
import tools.senko.materialdrain.Screen
import tools.senko.materialdrain.Tab
import tools.senko.materialdrain.search.HitPlace
import tools.senko.materialdrain.search.SearchCandidates
import tools.senko.materialdrain.search.SearchHit
import tools.senko.materialdrain.ui.theme.AppShapes
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.filled.Clear
import tools.senko.materialdrain.ui.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.files.SortableField
import tools.senko.materialdrain.ui.components.floatingCardColor
import androidx.compose.ui.platform.LocalInspectionMode
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ScreenPreviews
import tools.senko.materialdrain.ui.preview.PreviewSamples
import tools.senko.materialdrain.files.fileComparator
import tools.senko.materialdrain.ui.icons.filled.Check
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import androidx.compose.ui.platform.LocalResources
import androidx.compose.runtime.key

/** How far the dialog window dims what's behind it while that is blurred too (see [SearchModal]); a lighter touch than the default, which would mostly hide the blur. */
private const val BLURRED_DIM_AMOUNT = 0.25f

/**
 * What a search looks through: the page it was opened on, called [page], or [everywhere] (see GlobalSearch), chosen with
 * chips under what's typed. Only with Global Search on (in the settings).
 */
class SearchScope(val page: String, val everywhere: Boolean, val onChange: (everywhere: Boolean) -> Unit)

/**
 * Searching the list a browse screen shows: a compact card near the top of the screen, opened by the magnifier in the
 * top bar (see App.kt). While it's open the list behind it stays as it was: the matches of what's typed float under the
 * card as their own cards (see [SearchResultStack]), and tapping one opens it. The search key only puts the keyboard
 * away; back or a tap beside the cards closes it. The list is never filtered: [onQueryChange] only lets the screen keep
 * the query, for the next time the search is opened.
 *
 * Its own window: the screen underneath is blurred by App.kt while this is open (Android 12 and up), and the
 * dialog's own dim is lightened to match; before Android 12 the dim is all there is.
 *
 * @param candidates what can match, in no particular order: the matches are sorted by [order]
 * @param resultLimit the most matches shown, 0 for all (see AppSettings.searchResultLimit)
 * @param locationOf where a match is, for matches outside the open folder; null when it's right there
 * @param status a line about the search itself, e.g. that subfolders are still being looked through
 * @param scope the choice of what's looked through; null where there's none
 */
@Composable
fun SearchModal(
    query: String,
    onQueryChange: (String) -> Unit,
    candidates: SearchCandidates,
    order: Comparator<StorageNode>,
    resultLimit: Int,
    thumbnailFor: (SearchHit) -> String?,
    placeholder: String,
    onResultClick: (SearchHit) -> Unit,
    onDismiss: () -> Unit,
    locationOf: (SearchHit) -> String? = { null },
    status: String? = null,
    scope: SearchScope? = null
) {
    // The cursor starts at the end of a query that's already there, so it can just be typed on
    var fieldValue by remember { mutableStateOf(TextFieldValue(query, selection = TextRange(query.length))) }
    val close = onDismiss
    // The search key only puts the keyboard away, leaving more room for the matches; the search stays open
    val keyboard = LocalSoftwareKeyboardController.current
    // Matched the same way the list filters, then sorted the way the list is. Off the main thread: a folder tree can
    // hold tens of thousands of files, and they keep coming in while it's being looked through
    // A preview (in Android Studio) shows one frame: its matches are there at once
    val inPreview = LocalInspectionMode.current
    fun matching(text: String) = candidates.find(text).sortedWith { a, b -> order.compare(a.node, b.node) }
    var matches by remember { mutableStateOf(if (inPreview && query.isNotBlank()) matching(query) else emptyList()) }
    LaunchedEffect(candidates, fieldValue.text, order) {
        val text = fieldValue.text
        matches = if (text.isBlank()) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) { matching(text) }
        }
    }
    val shown = if (resultLimit > 0) matches.take(resultLimit) else matches

    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            if (Build.VERSION.SDK_INT >= 31) dialogWindow?.setDimAmount(BLURRED_DIM_AMOUNT)
        }

        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) { focusRequester.requestFocus() }

        // Fills the window so a tap beside the cards closes it. The matches go on down to the edge of the screen, under the
        // navigation bar and the keyboard, rather than being cut off above them: the stack adds room for those after its
        // last card, so every match can still be scrolled into view
        val bottomInset = with(LocalDensity.current) { WindowInsets.safeDrawing.getBottom(this).toDp() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(interactionSource = null, indication = null, onClick = close)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(start = 16.dp, end = 16.dp, top = 8.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    shape = AppShapes.ExtraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 6.dp,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        // Taps on the card itself mustn't reach the dismissing box behind it
                        .clickable(interactionSource = null, indication = null, onClick = {})
                ) {
                    Column {
                        TextField(
                            value = fieldValue,
                            onValueChange = {
                                fieldValue = it
                                onQueryChange(it.text)
                            },
                            placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            trailingIcon = {
                                if (fieldValue.text.isNotEmpty()) {
                                    IconButton(onClick = {
                                        fieldValue = TextFieldValue("")
                                        onQueryChange("")
                                    }) {
                                        Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.browser_clear_search))
                                    }
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                        )
                        if (scope != null) ScopeChips(scope)
                        val lines = listOfNotNull(
                            if (fieldValue.text.isNotBlank()) stringResource(R.string.browser_showing_of, matches.size, candidates.size) else null,
                            status
                        )
                        if (lines.isNotEmpty()) {
                            Text(
                                text = lines.joinToString("\n"),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                // Under the query, lined up with its text (past the leading icon)
                                modifier = Modifier.padding(start = 52.dp, end = 16.dp, bottom = 12.dp)
                            )
                        }
                    }
                }
                val moreMatches = matches.size > shown.size
                SearchResultStack(
                    results = shown,
                    thumbnailFor = thumbnailFor,
                    locationOf = locationOf,
                    onClick = { hit ->
                        onDismiss()
                        onResultClick(hit)
                    },
                    // The count of more matches below keeps clear of the navigation bar itself
                    bottomPadding = if (moreMatches) 0.dp else bottomInset + 8.dp,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(top = SearchResultGap * 1.5f)
                )
                // Only with a limit set (in the settings): the matches past it are counted, not listed
                AnimatedVisibility(
                    visible = moreMatches,
                    enter = fadeIn() + scaleIn(initialScale = 0.8f),
                    exit = fadeOut() + scaleOut(targetScale = 0.8f)
                ) {
                    Text(
                        text = stringResource(R.string.browser_more_matches, matches.size - shown.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(top = SearchResultGap, bottom = bottomInset + 8.dp)
                            .clip(RoundedCornerShape(50))
                            .background(floatingCardColor())
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

/** The choice of what a search looks through, side by side; a long name (an open list's) is cut off before the other's. */
@Composable
private fun ScopeChips(scope: SearchScope) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 4.dp)
    ) {
        listOf(false to scope.page, true to stringResource(R.string.browser_everywhere)).forEach { (everywhere, label) ->
            val chosen = scope.everywhere == everywhere
            FilterChip(
                selected = chosen,
                onClick = { if (!chosen) scope.onChange(everywhere) },
                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = if (chosen) {
                    { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
                } else null,
                modifier = if (everywhere) Modifier else Modifier.weight(1f, fill = false)
            )
        }
    }
}

// ---- Previews ----

/** Searching "s": the search card and its matches under it, over the dimmed screen. */
@ScreenPreviews
@Composable
private fun SearchModalPreview() {
    PreviewTheme {
        SearchModal(
            query = "s",
            onQueryChange = {},
            candidates = SearchCandidates.of(PreviewSamples.files),
            order = fileComparator(SortableField.NAME, ascending = true),
            resultLimit = 0,
            thumbnailFor = { null },
            placeholder = "Search your files",
            onResultClick = {},
            onDismiss = {},
            status = "Looking through subfolders… 12 so far"
        )
    }
}

/** Searching everywhere, on every host: each match says where it is. */
@ScreenPreviews
@Composable
private fun SearchEverywherePreview() {
    val places = listOf(
        HitPlace("a", "Pixeldrain", Tab(Screen.Files)),
        HitPlace("a", "Pixeldrain", Tab(Screen.Filesystem), root = "me"),
        HitPlace("b", "NAS", Tab(Screen.Filesystem), root = "me")
    )
    val list = HitPlace("a", "Pixeldrain", Tab(Screen.Lists), FileList("l", "Songs of the summer", fileCount = 32, canEdit = true))
    val hits = PreviewSamples.files.mapIndexed { index, node ->
        val place = places[index % places.size]
        val inFolder = place.tab.screen == Screen.Filesystem
        SearchHit(if (inFolder) node.copy(ref = StorageRef(path = "me/Photos/2026/${node.name}")) else node, place)
    } + SearchHit(StorageNode(StorageRef(id = "l"), "Songs of the summer", isDirectory = true), list)
    val resources = LocalResources.current
    PreviewTheme {
        SearchModal(
            query = "s",
            onQueryChange = {},
            candidates = SearchCandidates.ofHits(hits),
            order = fileComparator(SortableField.NAME, ascending = true),
            resultLimit = 0,
            thumbnailFor = { null },
            placeholder = "Search all hosts",
            onResultClick = {},
            onDismiss = {},
            locationOf = { hit -> hit.place?.let { placeLabel(hit, it, withHost = true, resources) } },
            status = "Looking through folders… 85 so far",
            scope = SearchScope("This folder", everywhere = true, onChange = {})
        )
    }
}
