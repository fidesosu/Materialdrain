package tools.senko.materialdrain.update

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tools.senko.materialdrain.R
import tools.senko.materialdrain.ui.LocalReduceMotion
import kotlin.math.roundToInt

/** How far a let-go sheet has to have been pulled to go on that way, rather than back (as the song player's). */
private const val SETTLE_FRACTION = 0.35f

/** How fast a let-go sheet has to be flung to go that way, however far it was pulled. */
private val FlingVelocity = 600.dp

/** How many of the changes show at the small size before "Show all", as before. */
internal const val SMALL_CHANGES = 8

/** How many more changes the full list shows each time it's scrolled near its end. */
private const val PAGE = 30

/**
 * Where a [ChangesSheet] is. [appear] goes from 0 (under the bottom of the screen) to 1 (shown), [expansion] from 0 (the
 * small sheet) to 1 (the whole screen). A drag up first brings the sheet back up, then grows it; a drag down first
 * shrinks it, then takes it down, to close it when let go there.
 */
@Stable
internal class ChangesSheetState(private val scope: CoroutineScope) {
    val appear = Animatable(0f)
    val expansion = Animatable(0f)

    /** The small sheet's height, and the screen's: what the finger moves it by (set as it's measured) */
    internal var smallHeightPx = 0f
    internal var fullHeightPx = 0f
    internal var reduceMotion = false

    // Where the finger has it, ahead of the animatables, which only follow
    private var appearAt = 0f
    private var expansionAt = 0f
    private var dragging = false

    /** Whether the sheet was moved since the finger went down (rather than the list scrolled) */
    var moved = false
        private set

    private val motion get() = if (reduceMotion) tween(100) else spring<Float>(stiffness = Spring.StiffnessMediumLow)

    fun show() {
        scope.launch { appear.animateTo(1f, motion) }
    }

    fun expand() {
        scope.launch { expansion.animateTo(1f, motion) }
    }

    fun collapse() {
        scope.launch { expansion.animateTo(0f, motion) }
    }

    /** Takes it down, then [after] (closing it). */
    fun hide(after: () -> Unit) {
        scope.launch {
            launch { expansion.animateTo(0f, motion) }
            appear.animateTo(0f, motion)
            after()
        }
    }

    /** The finger moved by [dy] (negative is up). */
    fun dragBy(dy: Float) {
        if (!dragging) {
            appearAt = appear.value
            expansionAt = expansion.value
            dragging = true
        }
        moved = true
        val smallTravel = smallHeightPx.coerceAtLeast(1f)
        val expandTravel = (fullHeightPx - smallHeightPx).coerceAtLeast(1f)
        var rest = dy
        if (rest < 0f) {
            // Up: back up first, then grow
            if (appearAt < 1f) {
                val used = maxOf(rest, -(1f - appearAt) * smallTravel)
                appearAt -= used / smallTravel
                rest -= used
            }
            expansionAt = (expansionAt - rest / expandTravel).coerceAtMost(1f)
        } else if (rest > 0f) {
            // Down: shrink first, then take it down
            if (expansionAt > 0f) {
                val used = minOf(rest, expansionAt * expandTravel)
                expansionAt -= used / expandTravel
                rest -= used
            }
            appearAt = (appearAt - rest / smallTravel).coerceAtLeast(0f)
        }
        val a = appearAt.coerceIn(0f, 1f)
        val e = expansionAt.coerceIn(0f, 1f)
        scope.launch { appear.snapTo(a) }
        scope.launch { expansion.snapTo(e) }
    }

    /**
     * Let go of at [velocity] per second (negative is up), [flingVelocity] being a fling's: taken down far enough or
     * flung down from the small size, it closes ([onDismiss]); otherwise it settles at the small size or the whole
     * screen, the way it was flung, or where it was pulled to.
     */
    fun settle(velocity: Float, flingVelocity: Float, onDismiss: () -> Unit) {
        val wasExpanding = dragging && expansionAt > 0f
        dragging = false
        moved = false
        if (appearAt < 1f && !wasExpanding) {
            val close = velocity >= flingVelocity || (velocity > -flingVelocity && appearAt < 1f - SETTLE_FRACTION)
            if (close) hide(onDismiss) else show()
            return
        }
        val fromExpanded = expansion.targetValue >= 1f
        val toExpanded = when {
            velocity <= -flingVelocity -> true
            velocity >= flingVelocity -> false
            fromExpanded -> expansionAt > 1f - SETTLE_FRACTION
            else -> expansionAt >= SETTLE_FRACTION
        }
        show()
        if (toExpanded) expand() else collapse()
    }
}

@Composable
internal fun rememberChangesSheetState(): ChangesSheetState {
    val scope = rememberCoroutineScope()
    return remember { ChangesSheetState(scope) }
}

/** Shows a row at [fraction] of its height (clipped): how what's only in the full sheet grows in with it. */
private fun Modifier.grownBy(fraction: () -> Float): Modifier = clipToBounds().layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val f = fraction().coerceIn(0f, 1f)
    layout(placeable.width, (placeable.height * f).roundToInt()) { placeable.place(0, 0) }
}

/**
 * The sheet of the update and of What's new: the small sheet as it was (its [header], the changes, then [footer]), which a
 * swipe up grows into the whole screen. Grown, it has every build's changes ([rows]) under their headers, grouped as the
 * chips choose ([filter]), with the installed build marked: those rows grow in as it grows, so nothing moves or fades.
 * Only the rows whose keys are in [smallKeys] are there at the small size (with "Show all", which grows it, when there are
 * more of [smallCount]). A header that can be picked ([onHeaderClick]) shows as chosen while it's [selected].
 * [onCollapsed] is told when it's back at the small size; [footer] gets the sheet's own close, which takes it down first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChangesSheet(
    rows: List<HistoryRow>,
    smallKeys: Set<String>,
    smallCount: Int,
    filter: ChangeFilter,
    onFilterChange: (ChangeFilter) -> Unit,
    onDismiss: () -> Unit,
    header: @Composable () -> Unit,
    footer: @Composable (close: (after: () -> Unit) -> Unit) -> Unit,
    empty: String? = null,
    selected: String? = null,
    onHeaderClick: ((HistoryRow.Header) -> Unit)? = null,
    onCollapsed: () -> Unit = {}
) {
    val state = rememberChangesSheetState()
    state.reduceMotion = LocalReduceMotion.current
    val latestDismiss by rememberUpdatedState(onDismiss)
    val close: (() -> Unit) -> Unit = { after -> state.hide { after() } }
    LaunchedEffect(Unit) { state.show() }
    val collapsed by remember { derivedStateOf { state.expansion.value == 0f && state.expansion.targetValue == 0f } }
    val latestCollapsed by rememberUpdatedState(onCollapsed)
    val listState = rememberLazyListState()
    LaunchedEffect(collapsed) {
        if (collapsed) {
            latestCollapsed()
            listState.scrollToItem(0)
        }
    }

    Dialog(
        onDismissRequest = { close(latestDismiss) },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        // The sheet darkens the app itself (the scrim below), not the dialog's window
        val view = LocalView.current
        SideEffect { (view.parent as? DialogWindowProvider)?.window?.setDimAmount(0f) }
        BackHandler { if (state.expansion.targetValue > 0f) state.collapse() else close(latestDismiss) }

        val density = LocalDensity.current
        val flingVelocity = with(density) { FlingVelocity.toPx() }
        val statusBarPx = WindowInsets.statusBars.getTop(density)
        val connection = remember(state, flingVelocity) {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput) return Offset.Zero
                    val dy = available.y
                    // Up grows the sheet before the list scrolls; down, once it's being taken down, goes on doing that
                    val take = (dy < 0f && (state.appear.value < 1f || state.expansion.value < 1f)) || (dy > 0f && state.appear.value < 1f)
                    if (!take) return Offset.Zero
                    state.dragBy(dy)
                    return Offset(0f, dy)
                }

                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    // Down with the list at its top: the sheet shrinks, then goes down
                    if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                    state.dragBy(available.y)
                    return Offset(0f, available.y)
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (!state.moved) return Velocity.Zero
                    state.settle(available.y, flingVelocity) { latestDismiss() }
                    return available
                }
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            // The scrim: tapping it closes the sheet
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(BottomSheetDefaults.ScrimColor.copy(alpha = BottomSheetDefaults.ScrimColor.alpha * state.appear.value))
                    .clickable(interactionSource = null, indication = null) { close(latestDismiss) }
            )
            Layout(
                modifier = Modifier.fillMaxSize(),
                content = {
                    SheetSurface(
                        state = state,
                        statusBarPx = statusBarPx,
                        flingVelocity = flingVelocity,
                        connection = connection,
                        onDismiss = { latestDismiss() },
                        header = header,
                        footer = { footer(close) },
                        list = {
                            ChangesList(
                                state, listState, rows, smallKeys, smallCount, filter, onFilterChange, empty, selected, onHeaderClick
                            )
                        }
                    )
                }
            ) { measurables, constraints ->
                val fullHeight = constraints.maxHeight
                state.fullHeightPx = fullHeight.toFloat()
                val width = minOf(constraints.maxWidth, BottomSheetDefaults.SheetMaxWidth.roundToPx())
                val e = state.expansion.value
                val placeable = if (e == 0f) {
                    // The small sheet, as tall as it needs, below the status bar at most
                    measurables.first().measure(Constraints(minWidth = width, maxWidth = width, maxHeight = fullHeight - statusBarPx)).also {
                        state.smallHeightPx = it.height.toFloat()
                    }
                } else {
                    val height = (state.smallHeightPx + (fullHeight - state.smallHeightPx) * e).roundToInt().coerceIn(0, fullHeight)
                    measurables.first().measure(Constraints.fixed(width, height))
                }
                layout(constraints.maxWidth, fullHeight) {
                    val hidden = (1f - state.appear.value) * placeable.height
                    placeable.place((constraints.maxWidth - width) / 2, (fullHeight - placeable.height + hidden).roundToInt())
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetSurface(
    state: ChangesSheetState,
    statusBarPx: Int,
    flingVelocity: Float,
    connection: NestedScrollConnection,
    onDismiss: () -> Unit,
    header: @Composable () -> Unit,
    footer: @Composable () -> Unit,
    list: @Composable () -> Unit
) {
    val e = state.expansion.value
    val corner = lerp(28.dp, 0.dp, e)
    val density = LocalDensity.current
    Surface(
        shape = RoundedCornerShape(topStart = corner, topEnd = corner),
        color = BottomSheetDefaults.ContainerColor,
        tonalElevation = BottomSheetDefaults.Elevation,
        modifier = Modifier
            .fillMaxWidth()
            .draggable(
                state = rememberDraggableState { state.dragBy(it) },
                orientation = Orientation.Vertical,
                onDragStopped = { velocity -> state.settle(velocity, flingVelocity, onDismiss) }
            )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // The status bar's room comes in as it reaches the top
            Spacer(Modifier.height(with(density) { (statusBarPx * e).toDp() }))
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { BottomSheetDefaults.DragHandle() }
            Box(modifier = Modifier.padding(horizontal = 24.dp)) { header() }
            Box(
                modifier = Modifier
                    .weight(1f, fill = e > 0f)
                    .nestedScroll(connection)
            ) { list() }
            Box(modifier = Modifier.navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 24.dp)) { footer() }
        }
    }
}

@Composable
private fun ChangesList(
    state: ChangesSheetState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    rows: List<HistoryRow>,
    smallKeys: Set<String>,
    smallCount: Int,
    filter: ChangeFilter,
    onFilterChange: (ChangeFilter) -> Unit,
    empty: String?,
    selected: String?,
    onHeaderClick: ((HistoryRow.Header) -> Unit)?
) {
    val grown = { state.expansion.value }
    val shrunk = { 1f - state.expansion.value }
    val showsFull = state.expansion.value > 0f
    // The rows shown so far: those of the small sheet, then a page more each time the list nears its end
    val lastSmall = rows.indexOfLast { it.key in smallKeys }
    var limit by remember(rows) { mutableIntStateOf(lastSmall + 1 + PAGE) }
    val nearEnd by remember(rows) {
        derivedStateOf { (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= listState.layoutInfo.totalItemsCount - 5 }
    }
    LaunchedEffect(nearEnd, showsFull) { if (nearEnd && showsFull && limit < rows.size) limit += PAGE }
    // At the small size only its own rows are there at all; grown, all of them, those not its own growing in
    val shown = if (showsFull) rows.take(limit) else rows.filter { it.key in smallKeys }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 24.dp, vertical = 8.dp)
    ) {
        // The chips, only in the full sheet
        item(key = "chips") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.grownBy(grown).padding(bottom = 8.dp)
            ) {
                ChangeFilter.entries.forEach { option ->
                    FilterChip(
                        selected = filter == option,
                        onClick = { onFilterChange(option) },
                        label = {
                            Text(
                                when (option) {
                                    ChangeFilter.ALL -> stringResource(R.string.update_filter_all)
                                    ChangeFilter.STABLE -> stringResource(R.string.update_filter_stable)
                                    ChangeFilter.DEV -> stringResource(R.string.update_filter_dev)
                                }
                            )
                        }
                    )
                }
            }
        }
        if (smallKeys.isEmpty() && empty != null) {
            item(key = "empty") {
                Text(
                    empty,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.grownBy(shrunk).padding(vertical = 6.dp)
                )
            }
        }
        items(shown, key = { it.key }) { row ->
            val own = row.key in smallKeys
            Box(modifier = if (own) Modifier else Modifier.grownBy(grown)) {
                when (row) {
                    is HistoryRow.Change -> Box(Modifier.padding(vertical = 6.dp)) { ChangeRow(row.change) }
                    is HistoryRow.Header -> VersionHeader(row, selected = selected == row.key, onClick = onHeaderClick?.let { { it(row) } })
                    is HistoryRow.Installed -> InstalledMarker(row.versionName)
                }
            }
        }
        // "Show all", at the small size only: it grows the sheet
        if (smallCount > smallKeys.size) {
            item(key = "showAll") {
                TextButton(onClick = { state.expand() }, modifier = Modifier.grownBy(shrunk)) {
                    Text(stringResource(R.string.app_show_all_changes, smallCount))
                }
            }
        }
    }
}

/** The start of a build's changes in the full sheet; a newer build's is in the accent colour's container when chosen. */
@Composable
private fun VersionHeader(row: HistoryRow.Header, selected: Boolean, onClick: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val name = row.name ?: stringResource(R.string.update_next_release)
    val label = when (row.kind) {
        HeaderKind.STABLE -> stringResource(R.string.update_header_release, name)
        HeaderKind.DEV -> name
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (row.kind == HeaderKind.STABLE) 16.dp else 10.dp, bottom = 2.dp)
            .background(if (selected) colors.secondaryContainer else colors.surface.copy(alpha = 0f), RoundedCornerShape(8.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Text(
            label,
            style = if (row.kind == HeaderKind.STABLE) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelLarge,
            fontWeight = if (row.kind == HeaderKind.STABLE) FontWeight.SemiBold else null,
            color = when {
                selected -> colors.onSecondaryContainer
                row.newer -> colors.onSurface
                else -> colors.onSurfaceVariant
            },
            modifier = Modifier.weight(1f)
        )
        if (selected) {
            Text(stringResource(R.string.update_chosen), style = MaterialTheme.typography.labelMedium, color = colors.onSecondaryContainer)
        }
    }
}

/** Where the installed build is, in the accent colour: the changes above it are those it doesn't have yet. */
@Composable
private fun InstalledMarker(versionName: String) {
    val accent = MaterialTheme.colorScheme.primary
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        HorizontalDivider(modifier = Modifier.weight(1f), color = accent)
        Text(
            stringResource(R.string.update_your_version, versionName),
            style = MaterialTheme.typography.labelLarge,
            color = accent,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
        HorizontalDivider(modifier = Modifier.weight(1f), color = accent)
    }
}
