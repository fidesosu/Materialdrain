package tools.senko.materialdrain.ui.media

import android.net.Uri
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.filled.BrokenImage
import tools.senko.materialdrain.ui.icons.filled.PlayArrow
import tools.senko.materialdrain.ui.icons.filled.Videocam
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import tools.senko.materialdrain.ui.icons.filled.Crop
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R

@Composable
fun InlineVideoPreview(
    thumbnailSource: Any?, // Can be ByteArray, String (URL), Uri, etc.
    contentDescription: String,
    apiKey: String?,
    modifier: Modifier = Modifier,
    /** The space around the card; the file details leave none above it, so it starts right under the top bar. */
    outerPadding: PaddingValues = PaddingValues(vertical = 8.dp),
    onFullScreenClick: () -> Unit
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .padding(outerPadding),
        shape = MediaCardShape
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            when (thumbnailSource) {
                is ByteArray -> {
                    val bitmap = rememberDecodedBitmap(thumbnailSource)
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = contentDescription,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(Icons.Filled.BrokenImage, contentDescription = stringResource(R.string.media_video_thumbnail_error), modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.error)
                    }
                }
                is String, is Uri -> LayeredPreviewImage(
                    fullSource = thumbnailSource,
                    thumbnailSource = null,
                    apiKey = apiKey,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                null -> Icon(Icons.Filled.Videocam, contentDescription = stringResource(R.string.media_video_thumbnail_unavailable), modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> {
                    Icon(Icons.Filled.BrokenImage, contentDescription = stringResource(R.string.media_video_thumbnail_unsupported), modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.error)
                    Log.w(TAG_COIL, "Unsupported thumbnailSource type: ${thumbnailSource::class.java.name}")
                }
            }
            // Tapping opens the player, the play button says so
            Box(modifier = Modifier.fillMaxSize().clickable(onClick = onFullScreenClick), contentAlignment = Alignment.Center) {
                Surface(
                    shape = MediaControlShape,
                    color = MediaScrim.Play,
                    modifier = Modifier.size(56.dp)
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.media_play_video), tint = Color.White, modifier = Modifier.padding(12.dp))
                }
            }
        }
    }
}

// ---- Previews ----

/** Without a thumbnail; with one, it's drawn as a picture is (see LayeredPreviewImage), which the preview can't load. */
@ThemePreviews
@Composable
private fun InlineVideoPreviewPreview() {
    PreviewTheme(padding = 16.dp) {
        InlineVideoPreview(thumbnailSource = null, contentDescription = "Video", apiKey = null, onFullScreenClick = {})
    }
}
