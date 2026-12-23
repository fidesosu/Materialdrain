package tools.senko.materialdrain.ui.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R

/** What the controls of a player show, kept up to date from the player. */
@Stable
class PlayerUiState(val player: Player) {
    var isPlaying by mutableStateOf(player.isPlaying)
    var playbackState by mutableIntStateOf(player.playbackState)
    var playWhenReady by mutableStateOf(player.playWhenReady)
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
    var bufferedMs by mutableLongStateOf(0L)
    var speed by mutableFloatStateOf(1f)
    var error by mutableStateOf<PlaybackException?>(null)
    // The preview's player shows no video, but is as one that has (see PreviewPlayer): paused, not loading
    var firstFrameRendered by mutableStateOf(player is PreviewPlayer)

    val isBuffering: Boolean get() = playWhenReady && playbackState == Player.STATE_BUFFERING
    val isEnded: Boolean get() = playbackState == Player.STATE_ENDED

    fun refresh() {
        positionMs = player.currentPosition.coerceAtLeast(0L)
        bufferedMs = player.bufferedPosition.coerceAtLeast(0L)
        val duration = player.duration
        durationMs = if (duration == C.TIME_UNSET) 0L else duration.coerceAtLeast(0L)
    }

    /** Plays, pauses, replays a finished media and loads media which wasn't loaded yet. */
    fun togglePlayPause() {
        when {
            isEnded -> {
                player.seekTo(0)
                player.play()
            }
            player.playWhenReady -> player.pause()
            else -> {
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val limit = if (durationMs > 0) durationMs else Long.MAX_VALUE
        player.seekTo(positionMs.coerceIn(0L, limit))
        refresh()
    }

    fun seekBy(deltaMs: Long) = seekTo(player.currentPosition + deltaMs)

    fun changeSpeed(newSpeed: Float) {
        player.playbackParameters = PlaybackParameters(newSpeed)
    }

    fun retry() {
        error = null
        player.prepare()
        player.play()
    }
}

/**
 * [player]'s state as the controls show it. Where the song is isn't announced by the player, so it's asked for five
 * times a second while [polling]: not while what shows it is hidden (the compact player kept ready, see SongPlayerSheet).
 */
@Composable
fun rememberPlayerUiState(player: Player, polling: Boolean = true): PlayerUiState {
    val state = remember(player) { PlayerUiState(player) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { state.isPlaying = isPlaying }
            override fun onPlaybackStateChanged(playbackState: Int) {
                state.playbackState = playbackState
                state.refresh()
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { state.playWhenReady = playWhenReady }
            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) { state.speed = playbackParameters.speed }
            override fun onPlayerError(error: PlaybackException) { state.error = error }
            override fun onRenderedFirstFrame() { state.firstFrameRendered = true }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // The position is not announced by the player, it has to be asked for; at once when it's shown again
    LaunchedEffect(player, polling) {
        while (polling && isActive) {
            state.refresh()
            delay(200)
        }
    }
    return state
}

/** "the media can't be played" in words which mean something to the user. */
@Composable
fun PlaybackException.userMessage(): String = when (errorCode) {
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> stringResource(R.string.app_couldn_t_reach_the_host)
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> stringResource(R.string.app_the_host_refused_the_file)
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> stringResource(R.string.app_the_file_was_not_found)
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> stringResource(R.string.app_this_file_can_t_be)
    else -> stringResource(R.string.app_playback_failed)
}

// Shared by the controls of the video and audio players; how far they skip is a setting (PlayerSettings.seekStepMs)
internal val PlaybackSpeeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
internal fun speedLabel(speed: Float) = speed.toString().removeSuffix(".0") + "×"
