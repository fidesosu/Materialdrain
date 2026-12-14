package tools.senko.materialdrain.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews

/** [message] in the middle of the screen, such as why it's empty. */
@Composable
fun CenteredTextMessage(message: String) = Centered(Modifier.fillMaxSize()) {
    Text(text = message, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
}

/** What went wrong, across the width: the rest of the screen goes on under it. */
@Composable
fun ErrorMessage(message: String) = Centered(Modifier.fillMaxWidth()) {
    Text(text = message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
}

/** The loading circle in the middle of the screen, with what's loading under it. */
@Composable
fun CenteredLoadingMessage(message: String) = Centered(Modifier.fillMaxSize()) {
    CircularProgressIndicator()
    Spacer(modifier = Modifier.height(8.dp))
    Text(text = message)
}

@Composable
private fun Centered(modifier: Modifier, content: @Composable () -> Unit) {
    Column(
        modifier = modifier.padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) { content() }
}

// ---- Previews ----

@ThemePreviews
@Composable
private fun CenteredTextMessagePreview() {
    PreviewTheme { CenteredTextMessage("This folder is empty.\nUpload a file or make a folder to fill it.") }
}

@ThemePreviews
@Composable
private fun ErrorMessagePreview() {
    PreviewTheme { ErrorMessage("The host couldn't be reached: timeout after 30 seconds.") }
}

@ThemePreviews
@Composable
private fun CenteredLoadingMessagePreview() {
    PreviewTheme { CenteredLoadingMessage("Loading files…") }
}
