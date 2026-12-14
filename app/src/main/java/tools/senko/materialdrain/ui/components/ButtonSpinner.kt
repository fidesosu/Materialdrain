package tools.senko.materialdrain.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews

/** A small spinner in a button while what it started runs. */
@Composable
fun ButtonSpinner(size: Dp = 16.dp) = CircularProgressIndicator(modifier = Modifier.size(size), strokeWidth = 2.dp)

// ---- Previews ----

@ThemePreviews
@Composable
private fun ButtonSpinnerPreview() {
    PreviewTheme { Button(onClick = {}, enabled = false) { ButtonSpinner() } }
}
