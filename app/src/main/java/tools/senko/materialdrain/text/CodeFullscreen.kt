package tools.senko.materialdrain.text

import tools.senko.materialdrain.util.copyToClipboard
import tools.senko.materialdrain.ui.theme.AppShapes
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.automirrored.filled.WrapText
import tools.senko.materialdrain.ui.icons.filled.Close
import tools.senko.materialdrain.ui.icons.filled.ContentCopy
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tools.senko.materialdrain.ui.LocalTextWrap
import java.text.NumberFormat
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ScreenPreviews
import tools.senko.materialdrain.ui.preview.PreviewSamples
import androidx.compose.ui.platform.LocalInspectionMode
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.input.ImeAction
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import tools.senko.materialdrain.ui.icons.automirrored.filled.ArrowBack
import tools.senko.materialdrain.ui.icons.filled.Add
import tools.senko.materialdrain.ui.icons.filled.Code
import tools.senko.materialdrain.ui.icons.filled.Description
import tools.senko.materialdrain.ui.icons.filled.ExpandLess
import tools.senko.materialdrain.ui.icons.filled.ExpandMore
import tools.senko.materialdrain.ui.icons.filled.Numbers
import tools.senko.materialdrain.ui.icons.filled.Remove
import tools.senko.materialdrain.ui.icons.filled.Search
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import androidx.compose.ui.platform.LocalResources
import tools.senko.materialdrain.ui.components.AppMenuDivider
import tools.senko.materialdrain.ui.components.AppMenuItem
import tools.senko.materialdrain.ui.components.DotScrollbar
import tools.senko.materialdrain.ui.components.OverflowMenuButton
import tools.senko.materialdrain.ui.components.PageDialogBars

/** Tabs as spaces, so columns line up in the monospaced text whatever the tab width would have been. */
internal fun expandTabs(text: String) = text.replace("\t", "    ")

/**
 * A text file over the whole screen in a dialog of its own: see [CodeFullscreenContent]. A file's details open theirs in
 * the fullscreen view of all their files instead (see FullScreenFileDialog).
 */
@Composable
fun CodeFullscreen(title: String, content: String, language: SourceLanguage?, onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        PageDialogBars()
        BackHandler(onBack = onDismiss)
        CodeFullscreenContent(title = title, content = content, language = language, onDismiss = onDismiss)
    }
}

/**
 * How big the fullscreen text is (of the theme's size) and whether its lines are numbered: the same for every text opened
 * while the app runs, as set in the last one's menu.
 */
private object CodeViewLook {
    var textScale by mutableFloatStateOf(1f)
    var lineNumbers by mutableStateOf(true)
}

/** The sizes the fullscreen text steps through, of the theme's. */
private val CodeTextScales = listOf(0.7f, 0.85f, 1f, 1.15f, 1.3f, 1.5f, 1.75f, 2f)

/** Past this many characters a text is shown without its colours: working them out for all of it would take too long. */
private const val MAX_COLOURED_LENGTH = 2_000_000

/** The most matches a search finds; the count says when there are more. */
private const val MAX_MATCHES = 10_000

/** A match of the search in the fullscreen text: on [line], from [start] to [end] in it. */
private class TextMatch(val line: Int, val start: Int, val end: Int)

/**
 * A text file over the whole screen: every line numbered, coloured for its language, wrapped or scrolling sideways. The
 * bar at the top finds words in it (each match lit, stepped through with the arrows); its menu wraps the lines or not
 * (starting from the setting), numbers them or not, makes the text bigger or smaller, and copies all of it. A long press
 * on a line's number starts picking lines, a tap on another one picks the lines up to it, to copy just those. Long files
 * stay smooth: only the lines on screen are laid out, and the colouring is worked out away from the main thread.
 *
 * @param content the whole text; null while it loads, or with [message] saying why it isn't there
 * @param onLoadAnyway loads a text that was too big for the preview, when it can be (see FilesViewModel.loadWholeText)
 */
@Composable
fun CodeFullscreenContent(
    title: String,
    content: String?,
    language: SourceLanguage?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    message: String? = null,
    onLoadAnyway: (() -> Unit)? = null
) {
    val colors = codeColors()
    val res = LocalResources.current
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val wrapSetting = LocalTextWrap.current
    var wrap by rememberSaveable { mutableStateOf(wrapSetting) }
    val text = remember(content) { content?.let(::expandTabs) }
    // Worked out away from the main thread; a preview (see the end of the file) has them at once, as it shows one frame
    val inPreview = LocalInspectionMode.current
    val lines by produceState(if (inPreview && text != null) codeLines(text, language, colors) else null, text, language, colors) {
        value = text?.let { withContext(Dispatchers.Default) { codeLines(it, language, colors) } }
    }
    // The lines as they are in the file, tabs and all, for copying
    val fileLines = remember(content) { content?.split('\n') }

    /** Copies [copied], and says so where the system doesn't (before Android 13). */
    fun copy(label: String, copied: String) {
        copyToClipboard(context, label, copied)
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
    }

    // ---- Finding ----
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val matches by produceState(emptyList<TextMatch>(), lines, query) {
        val shown = lines
        value = if (shown == null || query.isEmpty()) emptyList() else withContext(Dispatchers.Default) { findMatches(shown, query) }
    }
    var current by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    val sideways = rememberScrollState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val baseStyle = MaterialTheme.typography.bodySmall
    val scale = CodeViewLook.textScale
    val codeStyle = baseStyle.copy(
        fontFamily = FontFamily.Monospace,
        color = scheme.onSurface,
        fontSize = baseStyle.fontSize * scale,
        lineHeight = baseStyle.lineHeight * scale
    )
    val measurer = rememberTextMeasurer()
    val charWidth = remember(codeStyle) { measurer.measure("0", codeStyle).size.width }
    var viewportWidth by remember { mutableIntStateOf(0) }

    /** Brings [match] into view: its line a little below the top, and (without wrapping) its words on the screen. */
    fun reveal(match: TextMatch) {
        scope.launch {
            listState.animateScrollToItem((match.line - 3).coerceAtLeast(0))
            if (!wrap) {
                val gutter = if (CodeViewLook.lineNumbers) gutterWidthPx(lines?.size ?: 0, charWidth, density) else 0
                val x = gutter + match.start * charWidth - viewportWidth / 3
                sideways.animateScrollTo(x.coerceAtLeast(0))
            }
        }
    }

    fun step(forward: Boolean) {
        if (matches.isEmpty()) return
        current = (current + if (forward) 1 else matches.size - 1) % matches.size
        reveal(matches[current])
    }
    // New matches start from the first one at or below the top of the screen
    LaunchedEffect(matches) {
        if (matches.isEmpty()) return@LaunchedEffect
        val top = listState.firstVisibleItemIndex
        current = matches.indexOfFirst { it.line >= top }.takeIf { it >= 0 } ?: 0
        reveal(matches[current])
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(searching) { if (searching) focus.requestFocus() }
    BackHandler(enabled = searching) {
        searching = false
        query = ""
    }

    // ---- Picking lines ----
    var rangeStart by remember { mutableStateOf<Int?>(null) }
    var rangeEnd by remember { mutableStateOf<Int?>(null) }
    val range = rangeStart?.let { start -> rangeEnd?.let { end -> minOf(start, end)..maxOf(start, end) } }
    BackHandler(enabled = range != null) {
        rangeStart = null
        rangeEnd = null
    }

    // ---- Markdown: as it's meant to look (see MarkdownDocument), or its source ----
    val markdown = isMarkdown(language)
    var rendered by rememberSaveable { mutableStateOf(markdown) }
    val renderedState = rememberLazyListState()

    Surface(modifier = modifier.fillMaxSize(), color = scheme.surfaceContainerHighest) {
        Column(modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp)) {
                // Back, as on the other fullscreen views (a picture's, a PDF's, a video's)
                IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.files_back)) }
                Column(modifier = Modifier.weight(1f).padding(start = 4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val count = lines?.size ?: text?.let(::lineCount)
                    Text(
                        listOfNotNull(language?.name ?: stringResource(R.string.common_text), count?.let { "${NumberFormat.getIntegerInstance().format(it)} lines" }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }
                if (lines != null) {
                    if (markdown) {
                        IconButton(onClick = {
                            rendered = !rendered
                            rangeStart = null
                            rangeEnd = null
                        }) {
                            Icon(
                                if (rendered) Icons.Filled.Code else Icons.Filled.Description,
                                contentDescription = if (rendered) stringResource(R.string.common_show_the_source) else stringResource(R.string.common_show_it_as_it_looks)
                            )
                        }
                    }
                    // Finding is in the source, which it switches to
                    IconToggleButton(checked = searching, onCheckedChange = { searching = it; if (it) rendered = false else query = "" }) {
                        Icon(Icons.Filled.Search, contentDescription = if (searching) stringResource(R.string.common_stop_finding) else stringResource(R.string.common_find_in_the_text))
                    }
                    OverflowMenuButton(contentDescription = stringResource(R.string.common_more_options), buttonSize = 48.dp) { close ->
                        if (!rendered) {
                            AppMenuItem(stringResource(R.string.common_wrap_long_lines), leadingIcon = Icons.AutoMirrored.Filled.WrapText, active = wrap, onClick = { wrap = !wrap })
                            AppMenuItem(
                                stringResource(R.string.common_line_numbers),
                                leadingIcon = Icons.Filled.Numbers,
                                active = CodeViewLook.lineNumbers,
                                onClick = { CodeViewLook.lineNumbers = !CodeViewLook.lineNumbers }
                            )
                        }
                        val sizeAt = CodeTextScales.indexOfFirst { it >= scale - 0.01f }.coerceAtLeast(0)
                        AppMenuItem(
                            stringResource(R.string.common_bigger_text),
                            leadingIcon = Icons.Filled.Add,
                            trailingText = "${(scale * 100).roundToInt()}%",
                            enabled = sizeAt < CodeTextScales.lastIndex,
                            onClick = { CodeViewLook.textScale = CodeTextScales[(sizeAt + 1).coerceAtMost(CodeTextScales.lastIndex)] }
                        )
                        AppMenuItem(
                            stringResource(R.string.common_smaller_text),
                            leadingIcon = Icons.Filled.Remove,
                            enabled = sizeAt > 0,
                            onClick = { CodeViewLook.textScale = CodeTextScales[(sizeAt - 1).coerceAtLeast(0)] }
                        )
                        AppMenuDivider()
                        AppMenuItem(stringResource(R.string.common_copy_all_of_it), leadingIcon = Icons.Filled.ContentCopy, onClick = {
                            close()
                            content?.let { copy(title, it) }
                        })
                    }
                }
            }
            if (searching) {
                FindBar(
                    query = query,
                    onQueryChange = { query = it },
                    found = matches.size,
                    current = current,
                    onStep = ::step,
                    onClose = { searching = false; query = "" },
                    focus = focus
                )
            }

            Box(modifier = Modifier.fillMaxSize().onSizeChanged { viewportWidth = it.width }) {
                val shownLines = lines
                when {
                    rendered && content != null -> {
                        MarkdownDocument(content, renderedState, scale)
                        DotScrollbar(
                            state = renderedState,
                            modifier = Modifier.padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
                        )
                    }
                    shownLines != null -> {
                        val byLine = remember(matches) { matches.withIndex().groupBy { it.value.line } }
                        CodeLines(
                            lines = shownLines,
                            wrap = wrap,
                            codeStyle = codeStyle,
                            charWidth = charWidth,
                            numbered = CodeViewLook.lineNumbers,
                            listState = listState,
                            sideways = sideways,
                            matches = byLine,
                            current = current.takeIf { matches.isNotEmpty() },
                            range = range,
                            onNumberLongPress = { line ->
                                rangeStart = line
                                rangeEnd = line
                            },
                            onNumberTap = { line -> if (rangeStart != null) rangeEnd = line }
                        )
                        DotScrollbar(
                            state = listState,
                            modifier = Modifier.padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
                        )
                    }
                    text == null && message != null -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.align(Alignment.Center).padding(32.dp)
                    ) {
                        Text(message, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
                        onLoadAnyway?.let { TextButton(onClick = it, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.files_load_anyway)) } }
                    }
                    // Loading, or being coloured
                    else -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                // The lines picked: how many, and copying them
                if (range != null && fileLines != null) {
                    Surface(
                        shape = AppShapes.ExtraLarge,
                        color = scheme.surfaceContainer,
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(16.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 20.dp, end = 4.dp)) {
                            val first = range.first + 1
                            val last = range.last + 1
                            Text(
                                if (first == last) stringResource(R.string.common_line, first) else stringResource(R.string.common_lines, first, last),
                                style = MaterialTheme.typography.labelLarge
                            )
                            Spacer(Modifier.width(8.dp))
                            TextButton(onClick = {
                                val picked = fileLines.subList(range.first, (range.last + 1).coerceAtMost(fileLines.size))
                                copy(if (first == last) res.getString(R.string.files_line, first) else res.getString(R.string.files_lines_range, first, last), picked.joinToString("\n"))
                                rangeStart = null
                                rangeEnd = null
                            }) { Text(stringResource(R.string.common_copy)) }
                            IconButton(onClick = { rangeStart = null; rangeEnd = null }) {
                                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.common_stop_picking_lines))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The search field of [CodeFullscreenContent]: the words, how many matches there are and which one is lit ([current] of
 * [found]), the arrows to the one before and after ([onStep]), and closing it. Enter goes to the next match.
 */
@Composable
private fun FindBar(
    query: String,
    onQueryChange: (String) -> Unit,
    found: Int,
    current: Int,
    onStep: (forward: Boolean) -> Unit,
    onClose: () -> Unit,
    focus: FocusRequester
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = AppShapes.ExtraLarge,
        color = scheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(48.dp).padding(start = 16.dp, end = 4.dp)) {
            Icon(Icons.Filled.Search, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                cursorBrush = SolidColor(scheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onStep(true) }),
                modifier = Modifier.weight(1f).focusRequester(focus),
                decorationBox = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Text(stringResource(R.string.common_find_in_the_text), style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant)
                        field()
                    }
                }
            )
            if (query.isNotEmpty()) {
                val count = NumberFormat.getIntegerInstance()
                Text(
                    when {
                        found == 0 -> stringResource(R.string.common_none)
                        found >= MAX_MATCHES -> "${count.format(current + 1)} of ${count.format(found)}+"
                        else -> "${count.format(current + 1)} of ${count.format(found)}"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
            IconButton(onClick = { onStep(false) }, enabled = found > 0) { Icon(Icons.Filled.ExpandLess, contentDescription = stringResource(R.string.common_match_before)) }
            IconButton(onClick = { onStep(true) }, enabled = found > 0) { Icon(Icons.Filled.ExpandMore, contentDescription = stringResource(R.string.common_next_match)) }
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.common_stop_finding)) }
        }
    }
}

/** Where [query] is in [lines], whatever its case: up to [MAX_MATCHES] of them, in order. */
private fun findMatches(lines: List<AnnotatedString>, query: String): List<TextMatch> {
    val found = ArrayList<TextMatch>()
    lines.forEachIndexed { index, line ->
        var at = line.text.indexOf(query, ignoreCase = true)
        while (at >= 0) {
            found += TextMatch(index, at, at + query.length)
            if (found.size >= MAX_MATCHES) return found
            at = line.text.indexOf(query, at + query.length, ignoreCase = true)
        }
    }
    return found
}

/** The lines of [text], coloured for [language] unless it's too long for that (see [MAX_COLOURED_LENGTH]). */
private fun codeLines(text: String, language: SourceLanguage?, colors: CodeColors): List<AnnotatedString> =
    if (text.length > MAX_COLOURED_LENGTH) {
        text.split('\n').let { if (it.size > 1 && text.endsWith('\n')) it.dropLast(1) else it }.map(::AnnotatedString)
    } else {
        highlightedLines(text, language, colors)
    }

/** The whole [text] coloured, then cut into lines: a comment or string over several lines keeps its colour. */
private fun highlightedLines(text: String, language: SourceLanguage?, colors: CodeColors): List<AnnotatedString> {
    val highlighted = highlightedCode(text, language, colors)
    val result = ArrayList<AnnotatedString>()
    var start = 0
    while (start <= text.length) {
        val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
        result += highlighted.subSequence(start, end)
        if (end == text.length) break
        start = end + 1
    }
    if (result.size > 1 && text.endsWith('\n')) result.removeAt(result.lastIndex)
    return result
}

/** How wide the strip of line numbers is for [lineCount] lines, of characters [charWidth] wide. */
private fun gutterWidthPx(lineCount: Int, charWidth: Int, density: androidx.compose.ui.unit.Density): Int =
    charWidth * lineCount.toString().length + with(density) { 12.dp.roundToPx() }

/**
 * The lines, numbered when [numbered]; without [wrap], all of them as wide as the longest, scrolling sideways together
 * ([sideways]). The [matches] of a search are lit on their lines, the [current] one more; the lines of [range] are lit
 * too. A long press on a number starts picking lines ([onNumberLongPress]), a tap on one picks up to it ([onNumberTap]).
 */
@Composable
private fun CodeLines(
    lines: List<AnnotatedString>,
    wrap: Boolean,
    codeStyle: TextStyle,
    charWidth: Int,
    numbered: Boolean,
    listState: LazyListState,
    sideways: ScrollState,
    matches: Map<Int, List<IndexedValue<TextMatch>>>,
    current: Int?,
    range: IntRange?,
    onNumberLongPress: (Int) -> Unit,
    onNumberTap: (Int) -> Unit
) {
    val density = LocalDensity.current
    val scheme = MaterialTheme.colorScheme
    val gutterStyle = codeStyle.copy(color = scheme.onSurfaceVariant.copy(alpha = 0.6f), textAlign = TextAlign.End)
    val gutterWidth = with(density) { gutterWidthPx(lines.size, charWidth, density).toDp() }
    val longest = remember(lines) { lines.maxOfOrNull { it.length } ?: 0 }
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val gutterColor = scheme.surfaceContainerHigh
    val matchColor = scheme.primary.copy(alpha = 0.25f)
    val currentColor = scheme.primary.copy(alpha = 0.6f)
    val pickedColor = scheme.primary.copy(alpha = 0.12f)

    val list = @Composable { modifier: Modifier ->
        SelectionContainer {
            LazyColumn(state = listState, modifier = modifier, contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp + bottom)) {
                items(lines.size) { index ->
                    val line = lines[index]
                    val lineMatches = matches[index]
                    val shown = if (lineMatches == null) line else remember(line, lineMatches, current) {
                        buildAnnotatedString {
                            append(line)
                            lineMatches.forEach { (number, match) ->
                                addStyle(SpanStyle(background = if (number == current) currentColor else matchColor), match.start, match.end.coerceAtMost(line.length))
                            }
                        }
                    }
                    // As high as the line, wrapped or not, so the numbers' strip runs on without gaps
                    Row(
                        modifier = Modifier
                            .height(IntrinsicSize.Min)
                            .then(if (range != null && index in range) Modifier.background(pickedColor) else Modifier)
                    ) {
                        if (numbered) {
                            // The numbers aren't part of the selection, so copying a selection copies only the code
                            DisableSelection {
                                Text(
                                    "${index + 1}",
                                    style = gutterStyle,
                                    modifier = Modifier
                                        .width(gutterWidth)
                                        .fillMaxHeight()
                                        .background(gutterColor)
                                        .combinedClickable(
                                            onClickLabel = stringResource(R.string.common_pick_the_lines_up_to),
                                            onLongClickLabel = stringResource(R.string.common_start_picking_lines_from_this),
                                            onLongClick = { onNumberLongPress(index) },
                                            onClick = { onNumberTap(index) }
                                        )
                                        .padding(end = 8.dp)
                                )
                            }
                        }
                        Text(
                            shown,
                            style = codeStyle,
                            softWrap = wrap,
                            modifier = Modifier.padding(start = 10.dp, end = 12.dp).then(if (wrap) Modifier.weight(1f) else Modifier)
                        )
                    }
                }
            }
        }
    }

    if (wrap) {
        list(Modifier.fillMaxSize())
    } else {
        // As wide as the longest line, inside one sideways scroll, so every line moves together and the numbers with them
        val width = (if (numbered) gutterWidth else 0.dp) + with(density) { (charWidth * longest).toDp() } + 22.dp
        Box(modifier = Modifier.fillMaxSize().horizontalScroll(sideways)) {
            list(Modifier.width(width).fillMaxSize())
        }
    }
}

// ---- Previews ----

/** Code fullscreen: numbered, coloured lines. */
@ScreenPreviews
@Composable
private fun CodeFullscreenPreview() {
    PreviewTheme {
        val code = (1..60).joinToString("\n") { "val line$it = \"$it\" // a comment" }
        CodeFullscreen(title = "Lines.kt", content = code, language = languageFor("Lines.kt"), onDismiss = {})
    }
}

/** Markdown fullscreen: as it's meant to look, with the button to its source. */
@ScreenPreviews
@Composable
private fun CodeFullscreenMarkdownPreview() {
    PreviewTheme {
        CodeFullscreen(title = PreviewSamples.text.name, content = PreviewSamples.MARKDOWN, language = languageFor(PreviewSamples.text.name), onDismiss = {})
    }
}

/** A text too big for the preview, which can be loaded anyway. */
@ScreenPreviews
@Composable
private fun CodeFullscreenTooBigPreview() {
    PreviewTheme {
        CodeFullscreenContent(
            title = "server.log",
            content = null,
            language = null,
            onDismiss = {},
            message = "File is too large (3.2 MB) for text preview. Max 1 MB.",
            onLoadAnyway = {}
        )
    }
}
