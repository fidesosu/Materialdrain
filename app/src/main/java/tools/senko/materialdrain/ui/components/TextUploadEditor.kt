package tools.senko.materialdrain.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import tools.senko.materialdrain.R
import tools.senko.materialdrain.textUploadName
import tools.senko.materialdrain.ui.icons.filled.Close
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ScreenPreviews
import tools.senko.materialdrain.util.formatSize

/** The widest the text grows: wider, its lines get too long to read. */
private val EditorMaxWidth = 960.dp

/** Under this height (a phone on its side with the keyboard open) the editor scrolls instead of squeezing the text. */
private val RoomyHeight = 320.dp

/**
 * The ⋮ menu's "Upload text", the whole screen: a file name (".txt" is added, shown after it; blank for [defaultName])
 * and the text, which goes up as a .txt file. Upload is off while the text is blank. Closing it with a text in it asks
 * first.
 *
 * The text is only kept while the app runs, not in the activity's saved state, which a long one would be too big for.
 */
@Composable
fun TextUploadEditor(
    defaultName: String,
    onConfirm: (name: String, text: String) -> Unit,
    onDismiss: () -> Unit,
    initialText: String = ""
) {
    var name by remember { mutableStateOf("") }
    var text by remember { mutableStateOf(initialText) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val close = { if (text.isNotBlank()) confirmDiscard = true else onDismiss() }
    val finalName = name.ifBlank { defaultName }

    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        PageDialogBars()
        BackHandler(onBack = close)
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            // The safe drawing insets have the keyboard in them too: the text ends above it
            Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp)
                ) {
                    IconButton(onClick = close) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.settings_close)) }
                    Text(
                        stringResource(R.string.browser_upload_text),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 4.dp, end = 8.dp)
                    )
                    Button(onClick = { onConfirm(finalName, text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.upload_upload)) }
                }
                BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    val roomy = maxHeight >= RoomyHeight
                    Column(
                        modifier = Modifier
                            .widthIn(max = EditorMaxWidth)
                            .then(if (roomy) Modifier.fillMaxSize() else Modifier.fillMaxWidth().verticalScroll(rememberScrollState()))
                            .padding(horizontal = 16.dp)
                    ) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text(stringResource(R.string.browser_text_file_name)) },
                            placeholder = { Text(defaultName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            suffix = { Text(".txt") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = text,
                            onValueChange = { text = it },
                            placeholder = { Text(stringResource(R.string.upload_paste_text_here)) },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier
                                .padding(top = 8.dp)
                                .fillMaxWidth()
                                .then(if (roomy) Modifier.weight(1f) else Modifier.height(160.dp))
                        )
                        TextUploadSummary(text, textUploadName(finalName))
                    }
                }
            }
        }

        if (confirmDiscard) {
            AlertDialog(
                onDismissRequest = { confirmDiscard = false },
                title = { Text(stringResource(R.string.browser_discard_this_text)) },
                text = { Text(stringResource(R.string.browser_it_hasn_t_been_uploaded)) },
                confirmButton = { TextButton(onClick = { confirmDiscard = false; onDismiss() }) { Text(stringResource(R.string.settings_discard)) } },
                dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.settings_keep_editing)) } }
            )
        }
    }
}

/** Under the text: the name of the file it becomes, and how long it is. */
@Composable
private fun TextUploadSummary(text: String, fileName: String) {
    val size = remember(text) { text.toByteArray().size.toLong() }
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(
            stringResource(R.string.browser_saved_as, fileName),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.weight(1f).padding(end = 16.dp)
        )
        if (size > 0) {
            Text(
                pluralStringResource(R.plurals.common_characters, text.length, text.length, formatSize(size)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

// ---- Previews ----

@ScreenPreviews
@Composable
private fun TextUploadEditorPreview() {
    PreviewTheme {
        TextUploadEditor(
            defaultName = "text_2026-11-28_14-05-00",
            initialText = "Shopping list:\n- milk\n- fried tofu\n- rice",
            onConfirm = { _, _ -> },
            onDismiss = {}
        )
    }
}

/** Just opened: nothing typed, so nothing to upload yet. */
@ScreenPreviews
@Composable
private fun TextUploadEditorEmptyPreview() {
    PreviewTheme { TextUploadEditor(defaultName = "text_2026-11-28_14-05-00", onConfirm = { _, _ -> }, onDismiss = {}) }
}
