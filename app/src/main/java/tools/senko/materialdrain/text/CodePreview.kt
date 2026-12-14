package tools.senko.materialdrain.text

import tools.senko.materialdrain.ui.media.MediaScrim
import tools.senko.materialdrain.ui.theme.AppShapes
import tools.senko.materialdrain.ui.media.MediaCardShape
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.LinearProgressIndicator
import tools.senko.materialdrain.ui.media.FullscreenBadge
import tools.senko.materialdrain.ui.LocalTextWrap
import java.text.NumberFormat
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews
import tools.senko.materialdrain.ui.preview.PreviewSamples
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import android.content.res.Resources
import androidx.compose.ui.platform.LocalResources

internal fun lineCount(text: String) = text.count { it == '\n' } + if (text.isEmpty() || text.endsWith('\n')) 0 else 1

/**
 * A text file, coloured for its language (null when it isn't known, then it's shown as it is), in a card the size of the
 * other previews (a picture, a PDF): 16:9, scrolling inside. Over its bottom corners, as on a PDF's preview, what it is
 * and how long, and the badge that opens the whole of it fullscreen (see [CodeFullscreen]).
 *
 * @param content the start of the file, shown here
 * @param fullContent the whole file, for the fullscreen view; null when [content] is all of it
 * @param outerPadding the space around the card, as around the other previews
 * @param onFullScreen opens the fullscreen view elsewhere (a file's details have one for all their files, see
 *   FullScreenFileDialog); null, the badge opens [CodeFullscreen] itself
 */
@Composable
fun CodePreview(
    content: String,
    language: SourceLanguage?,
    modifier: Modifier = Modifier,
    fullContent: String? = null,
    title: String = language?.name ?: "Text",
    outerPadding: PaddingValues = PaddingValues(vertical = 8.dp),
    onFullScreen: (() -> Unit)? = null
) {
    val colors = codeColors()
    val wrap = LocalTextWrap.current
    val shown = remember(content) { expandTabs(content) }
    val highlighted = remember(shown, language, colors) { highlightedCode(shown, language, colors) }
    val whole = fullContent ?: content
    val totalLines = remember(whole) { lineCount(whole) }
    val shownLines = remember(content) { lineCount(content) }
    val cut = fullContent != null && fullContent.length > content.length
    var fullscreen by rememberSaveable { mutableStateOf(false) }

    CodePreviewFrame(modifier, outerPadding) {
        val textScroll = rememberScrollState()
        // Scrolling the text stops at its ends rather than carrying on into the page around it. Only while there's
        // text to scroll: a short one leaves its drags to the page, as any other part of it
        val keepScrollInside = remember(textScroll) { ScrollStopsAtEnds(textScroll) }
        SelectionContainer {
            Text(
                text = highlighted,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                // Without wrapping the lines keep their length, and the text scrolls sideways
                softWrap = wrap,
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(keepScrollInside)
                    .verticalScroll(textScroll)
                    .then(if (wrap) Modifier else Modifier.horizontalScroll(rememberScrollState()))
                    // Room under the last line for the labels over the bottom, so it can be scrolled clear of them
                    .padding(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 44.dp)
            )
        }
        // A file cut short says how much of it is here; the rest is in the fullscreen view
        TextPreviewLabels(
            label = textPreviewLabel(LocalResources.current, language?.name ?: "Text", shownLines, totalLines, cut),
            onOpen = { onFullScreen?.invoke() ?: run { fullscreen = true } }
        )
    }

    if (fullscreen) CodeFullscreen(title = title, content = whole, language = language, onDismiss = { fullscreen = false })
}

/** What a text's preview says it is: its [kind] and how long it is, or how much of it is shown when it's [cut] short. */
internal fun textPreviewLabel(res: Resources, kind: String, shownLines: Int, totalLines: Int, cut: Boolean): String {
    val count = NumberFormat.getIntegerInstance()
    return listOf(
        kind,
        if (cut) res.getQuantityString(R.plurals.files_first_lines_of, totalLines, count.format(shownLines), count.format(totalLines))
        else res.getQuantityString(R.plurals.files_lines, totalLines, count.format(totalLines))
    ).joinToString(" · ")
}

/**
 * Over the bottom corners of a text's preview card (see [CodePreviewFrame]), as on a PDF's preview: what it is ([label])
 * and the badge that opens it fullscreen ([onOpen]). Only the badge opens it: the text is scrolled and selected where it is.
 */
@Composable
internal fun BoxScope.TextPreviewLabels(label: String, onOpen: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = Color.White,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(start = 8.dp, bottom = 8.dp, end = 48.dp)
            .background(MediaScrim.Button, AppShapes.Small)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
    // The same badge as on a picture's or a PDF's preview
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .size(44.dp)
            .clickable(onClickLabel = stringResource(R.string.common_open_the_text_fullscreen), onClick = onOpen)
    ) {
        FullscreenBadge(stringResource(R.string.common_open_the_text_fullscreen))
    }
}

/** [CodePreview] while its text loads: the same card, so nothing around it moves when the text comes in. */
@Composable
fun CodePreviewLoading(modifier: Modifier = Modifier, outerPadding: PaddingValues = PaddingValues(vertical = 8.dp)) {
    CodePreviewFrame(modifier, outerPadding) {
        LinearProgressIndicator(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth())
    }
}

/** The card of [CodePreview]: as wide as the page, 16:9 and as round as the other previews, in the code's colour. */
@Composable
internal fun CodePreviewFrame(modifier: Modifier, outerPadding: PaddingValues, content: @Composable BoxScope.() -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = MediaCardShape,
        modifier = modifier.fillMaxWidth().aspectRatio(16f / 9f).padding(outerPadding)
    ) {
        Box(modifier = Modifier.fillMaxSize(), content = content)
    }
}

/**
 * Keeps what's left of a vertical scroll or fling, once [state] is at its end, from reaching the scrolling page around
 * it. Lets it all through when [state] can't scroll at all, so a short text doesn't stop the page.
 */
internal class ScrollStopsAtEnds(private val state: ScrollState) : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (state.maxValue > 0) Offset(0f, available.y) else Offset.Zero

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (state.maxValue > 0) Velocity(0f, available.y) else Velocity.Zero
}

// ---- Previews ----

@ThemePreviews
@Composable
private fun CodePreviewPreview() {
    PreviewTheme(padding = 16.dp) {
        CodePreview(content = PreviewSamples.CODE, language = languageFor(PreviewSamples.text.name), title = PreviewSamples.text.name)
    }
}

/** Cut short: only the start is shown, its label says how much of it that is. */
@ThemePreviews
@Composable
private fun CodePreviewCutPreview() {
    PreviewTheme(padding = 16.dp) {
        val whole = (1..400).joinToString("\n") { "val line$it = \"$it\" // a comment" }
        CodePreview(content = whole.lines().take(30).joinToString("\n"), language = languageFor("lines.kt"), fullContent = whole)
    }
}

/** Loading: the same card, so nothing moves once the text is in. */
@ThemePreviews
@Composable
private fun CodePreviewLoadingPreview() {
    PreviewTheme(padding = 16.dp) { CodePreviewLoading() }
}
