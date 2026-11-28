package tools.senko.materialdrain.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import tools.senko.materialdrain.ui.LocalReduceMotion

/** How far a fling up lifts a sheet at most (see [rememberSheetBounce]). */
private val MaxLift = 32.dp

/** How much of a fling's speed goes into the lift: a fast fling (some 4000 dp/s) lifts the sheet about [MaxLift]. */
private const val FLING_SHARE = 0.3f

/**
 * The spring a lifted sheet comes back with. Started from rest with the fling's speed, it rises by about
 * [LIFT_PER_VELOCITY] of that speed before it turns (for this damping and stiffness), then settles back.
 */
private const val BOUNCE_DAMPING = 0.55f
private const val BOUNCE_STIFFNESS = Spring.StiffnessMediumLow
private const val LIFT_PER_VELOCITY = 0.0261f

/**
 * A modal sheet that's fully open can't be dragged further up. This gives a fling up some feedback anyway: the sheet
 * lifts a little, more for a faster fling, and springs back. A slow drag up still doesn't move it. Nothing with reduced
 * animations. [sheetModifier] goes on the ModalBottomSheet, [connection] on its content, before its verticalScroll, so
 * it gets the fling the content had no use for (the content scrolled to its end, or too short to scroll).
 */
@Stable
class SheetBounce internal constructor(val sheetModifier: Modifier, val connection: NestedScrollConnection)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberSheetBounce(sheetState: SheetState): SheetBounce {
    val density = LocalDensity.current
    val reduceMotion by rememberUpdatedState(LocalReduceMotion.current)
    val state by rememberUpdatedState(sheetState)
    val scope = rememberCoroutineScope()
    val containerColor = BottomSheetDefaults.ContainerColor
    return remember(density, containerColor) {
        val lift = Animatable(0f)
        val maxLiftPx = with(density) { MaxLift.toPx() }
        // The speed that rises exactly MaxLift: faster flings are held to it
        val maxVelocity = maxLiftPx / LIFT_PER_VELOCITY
        val connection = object : NestedScrollConnection {
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                val open = state.currentValue == SheetValue.Expanded && state.targetValue == SheetValue.Expanded
                if (available.y < 0f && open && !reduceMotion) {
                    val velocity = (available.y * FLING_SHARE).coerceAtLeast(-maxVelocity)
                    if (-velocity * LIFT_PER_VELOCITY >= 1f) {
                        scope.launch {
                            lift.animateTo(0f, spring(BOUNCE_DAMPING, BOUNCE_STIFFNESS), initialVelocity = velocity)
                        }
                    }
                }
                // The sheet still gets the fling, for its own settling
                return Velocity.Zero
            }
        }
        val sheetModifier = Modifier
            .graphicsLayer { translationY = lift.value }
            // Under the lifted sheet: more of the sheet, rather than the scrim showing through a gap at the bottom
            .drawBehind {
                if (lift.value < 0f) drawRect(containerColor, Offset(0f, size.height), Size(size.width, -lift.value + 1f))
            }
        SheetBounce(sheetModifier, connection)
    }
}
