package tools.senko.materialdrain.settings.ui.configeditor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R

// ---- Names and values ----

private fun JsonElement.asText(): String = (this as? JsonPrimitive)?.content ?: toString()

/**
 * Names with a value each, as a list that reads like the config: the name, its value under it. A tap edits one in a
 * dialog, where it can also be removed; "Add" offers the names the app reads.
 */
@Composable
internal fun KeyValuesField(spec: FieldSpec, kind: FieldKind.KeyValues, value: JsonElement?, onValue: (JsonElement?) -> Unit) {
    val entries = value as? JsonObject ?: JsonObject(emptyMap())
    var editing by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme

    // A renamed entry keeps its place; the others keep their values as they are, even when they aren't text
    fun save(oldKey: String?, key: String, text: String) {
        val map = LinkedHashMap<String, JsonElement>()
        entries.forEach { (k, v) -> if (k == oldKey) map[key] = JsonPrimitive(text) else map[k] = v }
        if (oldKey == null) map[key] = JsonPrimitive(text)
        onValue(JsonObject(map))
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column {
            FieldTitle(spec.label)
            if (spec.help.isNotEmpty()) Text(spec.help, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if (entries.isNotEmpty()) {
            Column(modifier = Modifier.fillMaxWidth().clip(RowShape).background(colors.surfaceContainerLow)) {
                entries.entries.forEachIndexed { index, (key, entryValue) ->
                    if (index > 0) HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 16.dp))
                    val text = entryValue.asText()
                    Column(modifier = Modifier.fillMaxWidth().clickable { editing = key }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(key, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text.ifEmpty { "empty" },
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = if (text.isEmpty()) null else FontFamily.Monospace,
                            color = colors.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        TextButton(onClick = { adding = true }, contentPadding = ButtonDefaults.TextButtonWithIconContentPadding) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.settings_add))
        }
    }

    if (adding) {
        KeyValueDialog(
            title = stringResource(R.string.settings_add_to, spec.label.lowercase()),
            kind = kind,
            initialKey = null,
            initialValue = "",
            taken = entries.keys,
            onSave = { key, text -> save(null, key, text); adding = false },
            onRemove = null,
            onDismiss = { adding = false }
        )
    }
    editing?.let { key ->
        KeyValueDialog(
            title = spec.label,
            kind = kind,
            initialKey = key,
            initialValue = entries[key]?.asText().orEmpty(),
            taken = entries.keys,
            onSave = { newKey, text -> save(key, newKey, text); editing = null },
            onRemove = {
                val rest = JsonObject(entries - key)
                onValue(if (rest.isEmpty()) null else rest)
                editing = null
            },
            onDismiss = { editing = null }
        )
    }
}

@Composable
private fun KeyValueDialog(
    title: String,
    kind: FieldKind.KeyValues,
    initialKey: String?,
    initialValue: String,
    taken: Set<String>,
    onSave: (String, String) -> Unit,
    onRemove: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    var key by remember { mutableStateOf(initialKey.orEmpty()) }
    var text by remember { mutableStateOf(initialValue) }
    val trimmed = key.trim()
    val clash = trimmed != initialKey && trimmed in taken
    val known = kind.suggestions.firstOrNull { it.key == trimmed }
    val mono = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text(stringResource(R.string.settings_name)) },
                    singleLine = true,
                    isError = clash,
                    supportingText = when {
                        clash -> ({ Text(stringResource(R.string.settings_already_in_the_list)) })
                        known != null -> ({ Text(known.help) })
                        else -> null
                    },
                    textStyle = mono,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.settings_value)) },
                    singleLine = true,
                    supportingText = kind.valueHint.takeIf { it.isNotEmpty() }?.let { { Text(it) } },
                    textStyle = mono,
                    modifier = Modifier.fillMaxWidth()
                )
                // The names the app reads, filled in with what usually goes with them
                val unused = kind.suggestions.filter { it.key !in taken }
                if (initialKey == null && unused.isNotEmpty()) {
                    Text(stringResource(R.string.settings_names_the_app_reads), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        unused.forEach { suggestion ->
                            FilterChip(
                                selected = trimmed == suggestion.key,
                                onClick = {
                                    key = suggestion.key
                                    // Only over what's empty or another suggestion's value, never over something typed
                                    if (text.isEmpty() || kind.suggestions.any { it.value == text }) text = suggestion.value
                                },
                                label = { Text(suggestion.key, fontFamily = FontFamily.Monospace) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(trimmed, text) }, enabled = trimmed.isNotEmpty() && !clash) {
                Text(if (initialKey == null) stringResource(R.string.settings_add) else stringResource(R.string.settings_save))
            }
        },
        dismissButton = {
            Row {
                onRemove?.let {
                    TextButton(onClick = it, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.settings_remove)) }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.browser_cancel)) }
            }
        }
    )
}

// ---- Previews ----

/** Changing a header of a request: its name and value, and Remove. */
@ThemePreviews
@Composable
private fun KeyValueDialogPreview() {
    PreviewTheme {
        KeyValueDialog(
            title = "Header",
            kind = FieldKind.KeyValues(valueHint = "{placeholder} or a fixed value"),
            initialKey = "Authorization",
            initialValue = "Bearer {api_key}",
            taken = setOf("Accept"),
            onSave = { _, _ -> },
            onRemove = {},
            onDismiss = {}
        )
    }
}
