@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package tools.senko.materialdrain.settings.ui.configeditor

import tools.senko.materialdrain.ui.theme.AppShapes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.filled.ArrowDropDown
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import tools.senko.materialdrain.ui.components.AppMenu
import tools.senko.materialdrain.ui.components.AppMenuItem
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R

/*
 * The editors of the config editor's form, one per kind of field (see FieldKind): text, numbers, switches, choices,
 * and the bigger ones in files of their own: KeyValuesField, ScreensField and EndpointsField. ConfigEditor.kt has the
 * editor itself, ConfigPages.kt its pages.
 */

@Composable
internal fun FieldEditor(spec: FieldSpec, path: List<String>, obj: JsonObject, form: FormState) {
    // A null (the templates write unset fields that way) is the same as leaving the field out
    val value = obj[spec.key]?.takeUnless { it is JsonNull }
    val onValue: (JsonElement?) -> Unit = { form.setObject(path, obj.with(spec.key, it)) }
    when (val kind = spec.kind) {
        is FieldKind.Text -> TextField(spec, value, kind.multiline, onValue)
        FieldKind.Number -> NumberField(spec, value, onValue)
        FieldKind.StatusCodes -> StatusCodesField(spec, value, onValue)
        FieldKind.Toggle -> ToggleField(spec, value, onValue)
        is FieldKind.Choice -> ChoiceField(spec, kind, value, onValue)
        is FieldKind.Group -> GroupRow(spec, kind, value, path + spec.key, form)
        is FieldKind.KeyValues -> KeyValuesField(spec, kind, value, onValue)
        FieldKind.Screens -> ScreensField(spec, value, onValue)
        FieldKind.Endpoints -> EndpointsField(value, form, onValue)
    }
}

@Composable
private fun TextField(spec: FieldSpec, value: JsonElement?, multiline: Boolean, onValue: (JsonElement?) -> Unit) {
    val text = (value as? JsonPrimitive)?.content.orEmpty()
    val missing = spec.required && text.isBlank()
    val defaultHint = spec.default?.displayText()?.takeIf { (spec.default as? JsonPrimitive)?.content?.isNotEmpty() == true }
    OutlinedTextField(
        value = text,
        // Emptied, a field that may be left out is: the app uses its default. One it can't do without stays, empty
        onValueChange = { onValue(if (it.isEmpty() && !spec.required) null else JsonPrimitive(it)) },
        label = { Text(spec.label) },
        placeholder = (spec.placeholder ?: defaultHint)?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        supportingText = { Text(if (missing) stringResource(R.string.settings_needed, spec.help) else helpText(spec)) },
        isError = missing,
        singleLine = !multiline,
        minLines = if (multiline) 3 else 1,
        textStyle = if (multiline) MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace) else MaterialTheme.typography.bodyLarge,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun NumberField(spec: FieldSpec, value: JsonElement?, onValue: (JsonElement?) -> Unit) {
    val current = (value as? JsonPrimitive)?.content.orEmpty()
    var text by remember(spec.key, current) { mutableStateOf(current) }
    val invalid = text.isNotEmpty() && text.toLongOrNull() == null
    OutlinedTextField(
        value = text,
        onValueChange = { typed ->
            text = typed
            if (typed.isEmpty()) onValue(null) else typed.toLongOrNull()?.let { onValue(JsonPrimitive(it)) }
        },
        label = { Text(spec.label) },
        placeholder = spec.default?.displayText()?.let { { Text(it) } },
        supportingText = { Text(if (invalid) stringResource(R.string.settings_a_whole_number) else helpText(spec)) },
        isError = invalid,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun StatusCodesField(spec: FieldSpec, value: JsonElement?, onValue: (JsonElement?) -> Unit) {
    val current = (value as? JsonArray)?.joinToString(", ") { (it as? JsonPrimitive)?.content.orEmpty() }.orEmpty()
    var text by remember(spec.key, current) { mutableStateOf(current) }
    fun parse(typed: String) = typed.split(',', ' ').filter { it.isNotBlank() }.map { it.trim().toIntOrNull() }
    val invalid = parse(text).any { it == null }
    OutlinedTextField(
        value = text,
        onValueChange = { typed ->
            text = typed
            val parsed = parse(typed)
            when {
                parsed.isEmpty() -> onValue(null)
                parsed.none { it == null } -> onValue(JsonArray(parsed.map { JsonPrimitive(it) }))
            }
        },
        label = { Text(spec.label) },
        placeholder = spec.default?.displayText()?.let { { Text(it) } },
        supportingText = { Text(if (invalid) stringResource(R.string.settings_numbers_separated_by_commas_like) else helpText(spec)) },
        isError = invalid,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ToggleField(spec: FieldSpec, value: JsonElement?, onValue: (JsonElement?) -> Unit) {
    val checked = ((value ?: spec.default) as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = { onValue(JsonPrimitive(it)) })
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(spec.label, style = MaterialTheme.typography.bodyLarge)
            Text(helpText(spec), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** A field's name over a control that has no label of its own. */
@Composable
internal fun FieldTitle(label: String) {
    Text(label, style = MaterialTheme.typography.bodyLarge)
}

/**
 * One of a few choices: side by side while each has room for its name (less of it with larger text), otherwise, and
 * for longer lists, a dropdown with each choice's help.
 */
@Composable
private fun ChoiceField(spec: FieldSpec, kind: FieldKind.Choice, value: JsonElement?, onValue: (JsonElement?) -> Unit) {
    val currentValue = ((value ?: spec.default) as? JsonPrimitive)?.content
    val current = kind.options.firstOrNull { it.value.equals(currentValue, ignoreCase = true) }
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldTitle(spec.label)
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val sideBySide = kind.options.size <= 4 && maxWidth / kind.options.size >= SegmentMinWidth * fontScale
            if (sideBySide) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    kind.options.forEachIndexed { index, option ->
                        SegmentedButton(
                            selected = option == current,
                            onClick = { onValue(JsonPrimitive(option.value)) },
                            shape = SegmentedButtonDefaults.itemShape(index, kind.options.size),
                            icon = {}
                        ) { Text(option.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            } else {
                var open by remember { mutableStateOf(false) }
                Box {
                    OutlinedTextField(
                        value = current?.label ?: currentValue.orEmpty(),
                        onValueChange = {},
                        readOnly = true,
                        singleLine = true,
                        trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    // Over the field, so a tap anywhere on it opens the list
                    Box(modifier = Modifier.matchParentSize().clip(AppShapes.ExtraSmall).clickable { open = true })
                    // As wide as the field, each choice with its help under it
                    AppMenu(expanded = open, onDismiss = { open = false }, matchAnchorWidth = true) {
                        kind.options.forEach { option ->
                            AppMenuItem(
                                text = option.label,
                                supportingText = option.help,
                                active = option == current,
                                onClick = {
                                    onValue(JsonPrimitive(option.value))
                                    open = false
                                }
                            )
                        }
                    }
                }
            }
        }
        // The default by the name it has here, not the one the config uses
        val defaultLabel = spec.default?.let { d -> kind.options.firstOrNull { it.value == (d as? JsonPrimitive)?.content }?.label ?: d.displayText() }
        val help = listOfNotNull(current?.help, helpText(spec, defaultLabel).takeIf { it.isNotEmpty() }).joinToString(" · ")
        if (help.isNotEmpty()) Text(help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** An object of its own: a row with what it holds, opening its page. */
@Composable
private fun GroupRow(spec: FieldSpec, kind: FieldKind.Group, value: JsonElement?, path: List<String>, form: FormState) {
    val schema = configSchema()
    val obj = value as? JsonObject
    NavRow(
        title = spec.label,
        summary = when {
            spec.canTurnOff && obj == null -> stringResource(R.string.media_off)
            else -> summaryOf(kind.fields, obj ?: JsonObject(emptyMap())).ifEmpty { stringResource(R.string.settings_nothing_set_yet) }
        },
        problem = (obj != null || spec.required) && hasProblem(kind.fields, obj ?: JsonObject(emptyMap()), schema),
        onClick = { form.open(Page.OfGroup(spec, kind.fields, path)) }
    )
}
