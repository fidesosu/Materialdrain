package tools.senko.materialdrain.ui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.dp

// Settings of the user which composables deep in the tree need. Each is provided once at the root of the app (App.kt).

/**
 * Whether animations are reduced (an accessibility setting, also on when the system has animations turned off).
 *
 * When it is on, decorative motion is left out: sliding, scaling, spinning, growing, rolling text and animated
 * scrolling. Fades and changes which give feedback (like the progress of a transfer) stay.
 * Read it wherever something moves.
 */
val LocalReduceMotion = compositionLocalOf { false }

/**
 * Whether the app's screen is sliding in or out (between tabs, see App's screenTransition). A page changing under it
 * (the Filesystem tab opening its saved folder as it comes in) is swapped at once instead of sliding as well.
 */
val LocalScreenSliding = compositionLocalOf { false }

/**
 * Whether the previews of files show the thumbnail of the file, blurred, as a backdrop (behind a fullscreen image,
 * and while a preview is loading).
 */
val LocalBlurredBackdrop = compositionLocalOf { true }

/** Whether long lines of a text preview wrap, or scroll sideways (see the Previews settings). */
val LocalTextWrap = compositionLocalOf { true }

/**
 * How far the system's navigation bar reaches over the bottom of the screen's content. A screen without the app's
 * bottom bar is drawn down to the edge of the screen, under the navigation bar (which is see-through), so a list
 * scrolls on behind it instead of being cut off above it; the list adds this much room after its last item, so that
 * one can still be scrolled clear of the bar. Zero while the app's bottom bar is there, which keeps the content above it.
 */
val LocalBottomInset = compositionLocalOf { 0.dp }

/** Whether videos start over when they end, and how to change that. One setting for every video. */
@Immutable
class VideoLoopSetting(val enabled: Boolean, val onChange: (Boolean) -> Unit)

val LocalVideoLoop = compositionLocalOf { VideoLoopSetting(enabled = false, onChange = {}) }

/** How the media players behave (see the Media settings). One for every video and song. */
@Immutable
data class PlayerSettings(
    /** A video plays as soon as its player opens */
    val autoplay: Boolean = true,
    /** A video goes on from where it was left (see VideoPositions) */
    val resume: Boolean = true,
    /** How far the skip buttons and a double tap go */
    val seekStepMs: Long = 10_000L,
    /** The speed media starts at */
    val defaultSpeed: Float = 1f,
    /** Swipes up and down on the video change the brightness (left) and the volume (right) */
    val gestures: Boolean = false,
    /** Songs play in the background, through PlaybackService */
    val backgroundAudio: Boolean = false,
    /** The miniplayer takes the colour of the song's cover (see MiniPlayer) */
    val tintPlayer: Boolean = false,
    /** The song player is a card a third of the screen high, which the miniplayer grows into, not the whole screen */
    val compactPlayer: Boolean = false,
    /** Closing a song from the miniplayer offers an Undo on the snackbar */
    val undoCloseSong: Boolean = false
)

val LocalPlayerSettings = compositionLocalOf { PlayerSettings() }

/** How the file lists look (see Look and feel): rows or a grid, lower rows, and how dates are written. */
@Immutable
data class ListLook(val compact: Boolean = false, val grid: Boolean = false, val relativeDates: Boolean = true)

val LocalListLook = compositionLocalOf { ListLook() }
