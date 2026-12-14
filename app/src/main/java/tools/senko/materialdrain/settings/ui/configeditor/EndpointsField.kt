package tools.senko.materialdrain.settings.ui.configeditor

import tools.senko.materialdrain.ui.theme.AppShapes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R

// ---- Endpoints ----

/** A REST config's requests, by what they unlock, a row each that opens its page; the ones not set are offered in a list. */
@Composable
internal fun EndpointsField(value: JsonElement?, form: FormState, onValue: (JsonElement?) -> Unit) {
    val schema = configSchema()
    val endpoints = value as? JsonObject ?: JsonObject(emptyMap())
    val known = schema.KnownEndpoints.associateBy { it.name }
    val byArea = endpoints.keys.groupBy { known[it]?.area ?: stringResource(R.string.settings_other) }
    val areas = schema.KnownEndpoints.map { it.area }.distinct() + stringResource(R.string.settings_other)
    var adding by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (endpoints.isEmpty()) {
            Text(
                stringResource(R.string.settings_none_yet_add_browse_list),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
        }
        areas.forEach { area ->
            val names = byArea[area].orEmpty()
            if (names.isEmpty()) return@forEach
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionTitle(area)
                Spacer(Modifier.size(4.dp))
                names.forEach { name ->
                    val endpoint = endpoints[name] as? JsonObject ?: JsonObject(emptyMap())
                    NavRow(
                        title = name,
                        summary = listOfNotNull(endpoint.textOf("method"), endpoint.textOf("path")?.ifBlank { null }).joinToString(" ").ifEmpty { stringResource(R.string.settings_no_path_yet) },
                        problem = endpointHasProblem(name, endpoint, schema),
                        monospace = true,
                        onClick = { form.open(Page.OfEndpoint(name)) }
                    )
                }
            }
        }

        val missing = schema.KnownEndpoints.filter { it.name !in endpoints }
        if (missing.isNotEmpty()) {
            OutlinedButton(onClick = { adding = true }) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.settings_add_an_endpoint))
            }
        }
        if (adding) {
            AddEndpointDialog(
                missing = missing,
                onPick = { info ->
                    adding = false
                    onValue(endpoints.with(info.name, JsonObject(mapOf("method" to JsonPrimitive("GET"), "path" to JsonPrimitive("")))))
                    form.open(Page.OfEndpoint(info.name))
                },
                onDismiss = { adding = false }
            )
        }
    }
}

/** The endpoints a config doesn't have yet, by what they unlock, each with what it's for. */
@Composable
private fun AddEndpointDialog(missing: List<EndpointInfo>, onPick: (EndpointInfo) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_add_an_endpoint)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                missing.groupBy { it.area }.forEach { (area, infos) ->
                    Text(
                        area,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
                    )
                    infos.forEach { info ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(AppShapes.Medium)
                                .clickable { onPick(info) }
                                .padding(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            Text(info.name, style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
                            Text(info.help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.browser_cancel)) } }
    )
}

// ---- Previews ----

/** The endpoints a config hasn't got yet, by what they unlock. */
@ThemePreviews
@Composable
private fun AddEndpointDialogPreview() {
    val schema = configSchema()
    PreviewTheme { AddEndpointDialog(missing = schema.KnownEndpoints.take(6), onPick = {}, onDismiss = {}) }
}
