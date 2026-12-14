package tools.senko.materialdrain.browser

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import tools.senko.materialdrain.ui.LocalReduceMotion
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.filled.Close
import tools.senko.materialdrain.ui.icons.outlined.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tools.senko.materialdrain.ui.components.FloatingCardShape
import tools.senko.materialdrain.ui.components.floatingCardBorder
import tools.senko.materialdrain.ui.components.floatingCardColor
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import androidx.compose.ui.platform.LocalResources

/**
 * The cards above the list for what's going on: Cancel, which stops the transfer the bar above shows, and Thumbnails,
 * which loads the ones the data saver holds back. The row is only there while one of them is, and grows out of the
 * header and shrinks back into it as they come and go. The sorting and the screen's New actions are in the ⋮ menu at the
 * top of the screen (see [ScreenMenuEntries]).
 */
@Composable
fun StatusCards(
    /** Stops the transfer shown in the bar above (a download, an upload); null while there's none. */
    onCancelTransfer: (() -> Unit)?,
    /** Loads the thumbnails the data saver holds back (see DataSaver); null while there are none held back. */
    onLoadThumbnails: (() -> Unit)?
) {
    val reduceMotion = LocalReduceMotion.current
    // Kept while Cancel shrinks away, when there's no transfer left to cancel; the same for Thumbnails once they're loaded
    var lastCancel by remember { mutableStateOf(onCancelTransfer) }
    if (onCancelTransfer != null) lastCancel = onCancelTransfer
    var lastLoadThumbnails by remember { mutableStateOf(onLoadThumbnails) }
    if (onLoadThumbnails != null) lastLoadThumbnails = onLoadThumbnails

    val nowShown = listOf(onCancelTransfer != null, onLoadThumbnails != null)
    // While the whole row shrinks away the cards it had stay as they were, rather than shrinking inside it
    var lastShown by remember { mutableStateOf(nowShown) }
    if (nowShown.any { it }) lastShown = nowShown

    AnimatedVisibility(
        visible = nowShown.any { it },
        enter = if (reduceMotion) fadeIn(tween(100)) else expandVertically(expandFrom = Alignment.Top) + fadeIn(),
        exit = if (reduceMotion) fadeOut(tween(100)) else shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut()
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                // Lines up with the file rows below, which start at 16dp
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            // Each card takes a share of the row as big as its share of what they both need, worked out from their own
            // text: one alone fills the row, and one appearing beside it makes room for itself
            val needs = statusCardNeeds()
            val shown = lastShown
            val visibleNeeds = needs.filterIndexed { i, _ -> shown[i] }
            val room = maxWidth - SortRowGap * (visibleNeeds.size - 1).coerceAtLeast(0)
            val scale = room / visibleNeeds.fold(0.dp) { sum, need -> sum + need }.coerceAtLeast(1.dp)
            val sizeSpring = spring<Dp>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
            val widths = needs.mapIndexed { i, need ->
                animateDpAsState(if (shown[i]) need * scale else 0.dp, sizeSpring, label = "statusCardWidth$i").value
            }
            val gap by animateDpAsState(if (shown.all { it }) SortRowGap else 0.dp, sizeSpring, label = "statusCardGap")
            val cancelAlpha by animateFloatAsState(if (shown[0]) 1f else 0f, label = "statusCardCancel")
            val thumbnailsAlpha by animateFloatAsState(if (shown[1]) 1f else 0f, label = "statusCardThumbnails")

            Row(verticalAlignment = Alignment.CenterVertically) {
                // Stops the transfer in the bar above; there while one runs, and while it shrinks away after
                if (shown[0] || widths[0] > 0.dp) {
                    Box(modifier = Modifier.width(widths[0]).graphicsLayer { alpha = cancelAlpha }) {
                        FloatingCardButton(onClick = { lastCancel?.invoke() }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.Close, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(R.string.browser_cancel),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // The thumbnails the data saver holds back, all at once; there while they're held back, and while it shrinks away
                if (shown[1] || widths[1] > 0.dp) {
                    Box(modifier = Modifier.padding(start = gap).width(widths[1]).graphicsLayer { alpha = thumbnailsAlpha }) {
                        FloatingCardButton(onClick = { lastLoadThumbnails?.invoke() }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.browser_thumbnails), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/**
 * What each card of the status row needs to show all of itself, in the row's order: Cancel and Thumbnails. From their
 * text as it's drawn, plus their icon and padding (see [FloatingCardButton]).
 */
@Composable
private fun statusCardNeeds(): List<Dp> {
    // The app's texts, for those its callbacks show
    val res = LocalResources.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val large = MaterialTheme.typography.labelLarge
    return remember(measurer, density, large) {
        fun textWidth(text: String): Dp = with(density) { measurer.measure(text, large, maxLines = 1).size.width.toDp() }
        val padding = CardPadding * 2
        listOf(padding + 18.dp + 6.dp + textWidth(res.getString(R.string.browser_cancel)), padding + 18.dp + 6.dp + textWidth(res.getString(R.string.browser_thumbnails)))
    }
}

/** The height of the controls above the list. */
private val ControlHeight = 48.dp

/** The space between a control's edge and its content. */
private val CardPadding = 14.dp

/** A control above the list, in the same floating card look as the search results (see [FloatingCardShape]). */
@Composable
private fun FloatingCardButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = FloatingCardShape,
        color = floatingCardColor(),
        border = floatingCardBorder(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.height(ControlHeight)
    ) {
        // Centred, for a card given more room than its content needs (see SortControls)
        Row(
            modifier = Modifier
                .padding(horizontal = CardPadding)
                .graphicsLayer { alpha = if (enabled) 1f else 0.38f },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            content = content
        )
    }
}

// ---- Previews ----

/** The row above the list: with a transfer to cancel, with held-back thumbnails, and with both. */
@ThemePreviews
@Composable
private fun StatusCardsPreview() {
    PreviewTheme {
        Column {
            StatusCards(onCancelTransfer = {}, onLoadThumbnails = null)
            StatusCards(onCancelTransfer = null, onLoadThumbnails = {})
            StatusCards(onCancelTransfer = {}, onLoadThumbnails = {})
        }
    }
}
