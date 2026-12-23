package tools.senko.materialdrain.ui.media

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.filled.Image
import tools.senko.materialdrain.ui.icons.filled.Movie
import tools.senko.materialdrain.ui.icons.filled.MusicNote
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import tools.senko.materialdrain.R
import tools.senko.materialdrain.files.FileCopyState
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews
import tools.senko.materialdrain.util.formatSize

/**
 * A picture, song or video inside an archive, in the file's details while it's read out of it, in the frame its preview
 * has: how far that is, or why it can't be. A big one waits for a tap ([onLoad]), and one that failed tries again.
 * [what] is what it is, in words ("the picture"), [mimeType] for its icon.
 */
@Composable
fun InlineFileCopy(state: FileCopyState, what: String, mimeType: String?, outerPadding: PaddingValues, onLoad: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).padding(outerPadding), shape = MediaCardShape) {
        Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            FileCopyStatus(state, what, mimeType, onLoad)
        }
    }
}

/** What [InlineFileCopy] says, over all of the room there is: in its card, or a page of the fullscreen view. */
@Composable
internal fun FileCopyStatus(state: FileCopyState, what: String, mimeType: String?, onLoad: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tap = state is FileCopyState.Large || state is FileCopyState.Failed
    val (title, detail) = when (state) {
        is FileCopyState.Large -> stringResource(R.string.files_tap_to_load, what) to stringResource(R.string.files_held_about, formatSize(state.totalBytes))
        is FileCopyState.Loading -> {
            val total = state.totalBytes?.takeIf { it > 0 }
            stringResource(R.string.media_loading, what) to
                if (total != null) stringResource(R.string.media_loading_of, formatSize(state.loadedBytes), formatSize(total)) else formatSize(state.loadedBytes)
        }
        is FileCopyState.Failed -> state.message to stringResource(R.string.browser_retry)
        is FileCopyState.Ready -> "" to ""
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxSize().then(if (tap) Modifier.clickable(onClick = onLoad) else Modifier)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Icon(
                when {
                    mimeType?.startsWith("audio/") == true -> Icons.Filled.MusicNote
                    mimeType?.startsWith("video/") == true -> Icons.Filled.Movie
                    else -> Icons.Filled.Image
                },
                contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(32.dp).padding(bottom = 4.dp)
            )
            Text(title, style = MaterialTheme.typography.labelLarge, color = colors.onSurface, textAlign = TextAlign.Center)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        if (state is FileCopyState.Loading) {
            val bar = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            val total = state.totalBytes?.takeIf { it > 0 }
            if (total != null) LinearProgressIndicator(progress = { (state.loadedBytes.toFloat() / total).coerceIn(0f, 1f) }, modifier = bar)
            else LinearProgressIndicator(modifier = bar)
        }
    }
}

/** Each state in the details: waiting for a tap, loading, failed. */
@ThemePreviews
@Composable
private fun InlineFileCopyPreview() {
    PreviewTheme(padding = 16.dp) {
        val padding = PaddingValues(vertical = 4.dp)
        Column {
            InlineFileCopy(FileCopyState.Large(48_234_496), "the video", "video/mp4", padding, onLoad = {})
            InlineFileCopy(FileCopyState.Loading(6_291_456, 24_117_248), "the picture", "image/png", padding, onLoad = {})
            InlineFileCopy(FileCopyState.Failed("This file couldn't be loaded."), "the song", "audio/mpeg", padding, onLoad = {})
        }
    }
}
