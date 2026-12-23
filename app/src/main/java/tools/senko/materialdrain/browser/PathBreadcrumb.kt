package tools.senko.materialdrain.browser

import tools.senko.materialdrain.ui.theme.AppShapes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.HorizontalDivider
import tools.senko.materialdrain.ui.LocalScreenSliding
import androidx.compose.animation.core.tween
import tools.senko.materialdrain.ui.LocalReduceMotion
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import tools.senko.materialdrain.filesystem.PathSegment
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.key
import kotlinx.coroutines.delay
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clipToBounds
import kotlin.math.roundToInt

/** What the row of the path shows: nothing yet, that there is no path (an error, no login), or the path. */
private enum class PathRowState { WAITING, NONE, PATH }

/** Around the path's row; a little closer to the bar above than to the list below. */
internal val PathRowPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp)

/** Around the text of a crumb, and of what's in its place, so the row is as high with either. */
private val CrumbPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)

/**
 * The path at the top of the filesystem and the lists: each folder is tappable, and the row scrolls to the end of it. As
 * high before there's a path as with it: while the first folder is [loading] its place is kept empty, and the path fades
 * in there, so nothing below moves.
 */
@Composable
fun PathBreadcrumb(
    pathSegments: List<PathSegment>,
    onPathSegmentClick: (segment: PathSegment) -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false
) {
    val reduceMotion = LocalReduceMotion.current
    // The path coming while the whole screen slides in comes with it, instead of fading in on its own as well
    val screenSliding = LocalScreenSliding.current
    // The path there was, for the row to fade out with
    val lastSegments = remember { mutableStateOf(pathSegments) }
    if (pathSegments.isNotEmpty()) lastSegments.value = pathSegments
    AnimatedContent(
        targetState = when {
            pathSegments.isNotEmpty() -> PathRowState.PATH
            loading -> PathRowState.WAITING
            else -> PathRowState.NONE
        },
        modifier = modifier.fillMaxWidth(),
        transitionSpec = {
            when {
                screenSliding -> EnterTransition.None togetherWith ExitTransition.None
                reduceMotion -> fadeIn(tween(100)) togetherWith fadeOut(tween(100))
                else -> fadeIn(tween(220, delayMillis = 90)) togetherWith fadeOut(tween(90))
            }
        },
        label = "pathRow"
    ) { state ->
        if (state == PathRowState.PATH) {
            PathTrail(pathSegments.ifEmpty { lastSegments.value }, onPathSegmentClick)
        } else {
            // Empty while waiting, it's still a line high
            Text(
                text = if (state == PathRowState.NONE) stringResource(R.string.browser_storage) else "",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.fillMaxWidth().padding(PathRowPadding).padding(CrumbPadding)
            )
        }
    }
}

/** The crumbs of [PathBreadcrumb]. */
@Composable
private fun PathTrail(pathSegments: List<PathSegment>, onPathSegmentClick: (segment: PathSegment) -> Unit) {
    val reduceMotion = LocalReduceMotion.current
    val scrollState = rememberScrollState()
    // The end of the path in sight: at once as the row first shows, scrolled to as the path changes after
    val scrolledOnce = remember { mutableStateOf(false) }
    LaunchedEffect(pathSegments, scrollState.maxValue) {
        // Not measured yet
        if (scrollState.maxValue == Int.MAX_VALUE) return@LaunchedEffect
        if (reduceMotion || !scrolledOnce.value) scrollState.scrollTo(scrollState.maxValue)
        else scrollState.animateScrollTo(scrollState.maxValue)
        scrolledOnce.value = true
    }

    // Going up, the folders left shrink away rather than vanishing: they stay in the row until they're gone. Going into a
    // folder, it grows in at the end. The row's first look (the screen opening) has nothing growing in
    var trail by remember { mutableStateOf(pathSegments) }
    val leaving = trail.size > pathSegments.size && trail.subList(0, pathSegments.size) == pathSegments
    val shown = if (leaving) trail else pathSegments
    LaunchedEffect(pathSegments) {
        if (leaving && !reduceMotion) delay(SEGMENT_ANIMATION_MS.toLong())
        trail = pathSegments
    }
    val firstLook = remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { firstLook.value = false }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(PathRowPadding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        shown.forEachIndexed { index, segment ->
            key(segment.fullPath) {
                // How much of the folder is there: growing to 1 as it comes, shrinking to 0 as it leaves
                val presence = remember { Animatable(if (firstLook.value || reduceMotion) 1f else 0f) }
                val there = index < pathSegments.size
                LaunchedEffect(there) {
                    if (reduceMotion) presence.snapTo(if (there) 1f else 0f)
                    else presence.animateTo(if (there) 1f else 0f, tween(SEGMENT_ANIMATION_MS))
                }
                val current = index == pathSegments.lastIndex
                val color by animateColorAsState(
                    if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    tween(if (reduceMotion) 0 else SEGMENT_ANIMATION_MS),
                    label = "pathSegmentColor"
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        // As wide as it's there, from the start side, and as faded
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            layout((placeable.width * presence.value).roundToInt(), placeable.height) { placeable.place(0, 0) }
                        }
                        .clipToBounds()
                        .graphicsLayer { alpha = presence.value }
                ) {
                    if (index > 0) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                            contentDescription = stringResource(R.string.browser_path_separator),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = segment.name,
                        style = MaterialTheme.typography.titleSmall.copy(color = color),
                        fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                        softWrap = false,
                        modifier = Modifier
                            .clip(AppShapes.ExtraSmall)
                            .clickable(enabled = there) { onPathSegmentClick(segment) }
                            .padding(CrumbPadding)
                    )
                }
            }
        }
    }
}

/** How long a folder of the path takes to grow in or shrink away, and its colour to change. */
private const val SEGMENT_ANIMATION_MS = 250

// ---- Previews ----

/** A path, then its place while the first folder loads, and where there's none: all as high. */
@ThemePreviews
@Composable
private fun PathBreadcrumbPreview() {
    PreviewTheme {
        Column {
            PathBreadcrumb(
                pathSegments = listOf("me", "Photos", "2026", "Holiday").runningReduce { a, b -> "$a/$b" }.map { PathSegment(it.substringAfterLast('/'), it) },
                onPathSegmentClick = {}
            )
            HorizontalDivider()
            PathBreadcrumb(pathSegments = emptyList(), onPathSegmentClick = {}, loading = true)
            HorizontalDivider()
            PathBreadcrumb(pathSegments = emptyList(), onPathSegmentClick = {})
            HorizontalDivider()
        }
    }
}
