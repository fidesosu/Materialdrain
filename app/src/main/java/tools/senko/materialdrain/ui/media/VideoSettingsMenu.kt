package tools.senko.materialdrain.ui.media

import tools.senko.materialdrain.ui.icons.automirrored.filled.OpenInNew
import android.content.res.Resources
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.automirrored.filled.ArrowBack
import tools.senko.materialdrain.ui.icons.automirrored.filled.KeyboardArrowRight
import tools.senko.materialdrain.ui.icons.filled.Repeat
import tools.senko.materialdrain.ui.icons.filled.Speed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.compose.foundation.layout.ColumnScope
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import tools.senko.materialdrain.ui.icons.filled.Audiotrack
import tools.senko.materialdrain.ui.icons.filled.Subtitles
import java.util.Locale
import androidx.media3.common.util.UnstableApi
import tools.senko.materialdrain.ui.components.AppMenu
import tools.senko.materialdrain.ui.components.AppMenuDivider
import tools.senko.materialdrain.ui.components.AppMenuItem
import tools.senko.materialdrain.ui.components.AppMenuPages
import tools.senko.materialdrain.ui.components.MenuEdge
import tools.senko.materialdrain.ui.components.MenuSide
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews
import tools.senko.materialdrain.ui.components.AppMenuPreview
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R

/** The pages of the video player's settings menu (see [VideoSettingsEntries]), besides its first. */
internal enum class VideoMenuPage { Speed, Subtitles, Audio }

/** A track the player can pick, for the Subtitles and Audio pages: its [group], its [index] in it, and its [label]. */
internal class TrackChoice(val group: Tracks.Group, val index: Int, val label: String, val selected: Boolean)

/**
 * The tracks of [type] (C.TRACK_TYPE_TEXT, C.TRACK_TYPE_AUDIO) the player has and can play, named for the menu: by
 * their own label, else their language, else their number.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun Tracks.choicesOf(type: Int, res: Resources): List<TrackChoice> {
    var number = 0
    return groups.filter { it.type == type }.flatMap { group ->
        (0 until group.length).filter { group.isTrackSupported(it) }.map { index ->
            number++
            val format = group.getTrackFormat(index)
            val language = format.language?.takeIf { it.isNotBlank() && it != C.LANGUAGE_UNDETERMINED }
                ?.let { Locale.forLanguageTag(it).displayName }
            TrackChoice(group, index, format.label ?: language ?: res.getString(R.string.media_track, number), group.isTrackSelected(index))
        }
    }
}

/** Plays [choice] of the tracks of [type]; null turns that type off (the subtitles' Off). */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun Player.selectTrack(type: Int, choice: TrackChoice?) {
    trackSelectionParameters = trackSelectionParameters.buildUpon().apply {
        setTrackTypeDisabled(type, choice == null)
        if (choice != null) setOverrideForType(TrackSelectionOverride(choice.group.mediaTrackGroup, choice.index))
    }.build()
}

/** What the video player's settings menu shows and changes (see [VideoSettingsEntries]). */
internal class VideoMenuChoices(
    val loop: Boolean,
    val onLoop: (Boolean) -> Unit,
    val speed: Float,
    val onSpeed: (Float) -> Unit,
    val subtitles: List<TrackChoice> = emptyList(),
    val onSubtitle: (TrackChoice?) -> Unit = {},
    val audio: List<TrackChoice> = emptyList(),
    val onAudio: (TrackChoice) -> Unit = {},
    val onOpenElsewhere: () -> Unit = {}
)

/**
 * The settings menu of the video player: Loop, Speed, Subtitles and Audio (where the video has subtitles, or more than one
 * sound track), each with its own page, and Open in another app. It sits in the box of the button which opens it, at the
 * top of the screen, and opens down from it. Choosing on a page leaves the menu open, so the change can be seen.
 */
@Composable
internal fun BoxScope.VideoSettingsMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    page: VideoMenuPage?,
    onPageChange: (VideoMenuPage?) -> Unit,
    choices: VideoMenuChoices
) {
    AppMenu(expanded = expanded, onDismiss = onDismiss, side = MenuSide.Below, edge = MenuEdge.End) {
        VideoSettingsEntries(page, onPageChange, choices)
    }
}

/** The entries of [VideoSettingsMenu]: its first page ([page] null), or the speeds, the subtitles or the sound tracks. */
@Composable
private fun VideoSettingsEntries(page: VideoMenuPage?, onPageChange: (VideoMenuPage?) -> Unit, choices: VideoMenuChoices) {
    // The page shown on the second level, kept while going back so it slides out as it was
    var secondPage by remember { mutableStateOf(page ?: VideoMenuPage.Speed) }
    fun open(to: VideoMenuPage) {
        secondPage = to
        onPageChange(to)
    }
    val back: @Composable (String) -> Unit = { name ->
        AppMenuItem(text = name, leadingIcon = Icons.AutoMirrored.Filled.ArrowBack, onClick = { onPageChange(null) })
        AppMenuDivider()
    }
    // Each page is measured even while another is shown, so the menu keeps one width
    val speedPage: @Composable ColumnScope.() -> Unit = {
        back(stringResource(R.string.media_speed))
        PlaybackSpeeds.forEach { option ->
            AppMenuItem(text = speedLabel(option), active = option == choices.speed, onClick = { choices.onSpeed(option) })
        }
    }
    val subtitlesPage: @Composable ColumnScope.() -> Unit = {
        if (choices.subtitles.isNotEmpty()) {
            back(stringResource(R.string.media_subtitles))
            AppMenuItem(text = stringResource(R.string.media_off), active = choices.subtitles.none { it.selected }, onClick = { choices.onSubtitle(null) })
            choices.subtitles.forEach { track ->
                AppMenuItem(text = track.label, active = track.selected, onClick = { choices.onSubtitle(track) })
            }
        }
    }
    val audioPage: @Composable ColumnScope.() -> Unit = {
        if (choices.audio.size > 1) {
            back(stringResource(R.string.media_audio))
            choices.audio.forEach { track ->
                AppMenuItem(text = track.label, active = track.selected, onClick = { choices.onAudio(track) })
            }
        }
    }
    val pages = mapOf(VideoMenuPage.Speed to speedPage, VideoMenuPage.Subtitles to subtitlesPage, VideoMenuPage.Audio to audioPage)
    AppMenuPages(
        showSecondary = page != null,
        primary = {
            AppMenuItem(
                text = stringResource(R.string.media_loop),
                active = choices.loop,
                leadingIcon = Icons.Filled.Repeat,
                onClick = { choices.onLoop(!choices.loop) }
            )
            AppMenuItem(
                text = stringResource(R.string.media_speed),
                leadingIcon = Icons.Filled.Speed,
                trailingText = speedLabel(choices.speed),
                trailingIcon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                onClick = { open(VideoMenuPage.Speed) }
            )
            if (choices.subtitles.isNotEmpty()) {
                AppMenuItem(
                    text = stringResource(R.string.media_subtitles),
                    leadingIcon = Icons.Filled.Subtitles,
                    trailingText = choices.subtitles.firstOrNull { it.selected }?.label ?: stringResource(R.string.media_off),
                    trailingIcon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    onClick = { open(VideoMenuPage.Subtitles) }
                )
            }
            if (choices.audio.size > 1) {
                AppMenuItem(
                    text = stringResource(R.string.media_audio),
                    leadingIcon = Icons.Filled.Audiotrack,
                    trailingText = choices.audio.firstOrNull { it.selected }?.label,
                    trailingIcon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    onClick = { open(VideoMenuPage.Audio) }
                )
            }
            AppMenuDivider()
            // A player of its own may play what this one can't, or cast it
            AppMenuItem(
                text = stringResource(R.string.media_open_in_another_app),
                leadingIcon = Icons.AutoMirrored.Filled.OpenInNew,
                onClick = choices.onOpenElsewhere
            )
        },
        secondary = { pages.getValue(secondPage)() },
        otherPages = { pages.filterKeys { it != secondPage }.values.forEach { it() } }
    )
}

// ---- Previews ----

/** The playback settings: Loop and Speed (a video without subtitles or other sound tracks), and the speeds. */
@ThemePreviews
@Composable
private fun VideoSettingsMenuPreview() {
    PreviewTheme(padding = 8.dp) {
        val choices = VideoMenuChoices(loop = true, onLoop = {}, speed = 1.5f, onSpeed = {})
        Row {
            AppMenuPreview { VideoSettingsEntries(page = null, onPageChange = {}, choices = choices) }
            AppMenuPreview { VideoSettingsEntries(page = VideoMenuPage.Speed, onPageChange = {}, choices = choices) }
        }
    }
}
