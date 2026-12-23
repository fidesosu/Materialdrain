package tools.senko.materialdrain.settings.ui.configeditor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.filled.Add
import tools.senko.materialdrain.ui.icons.filled.ArrowDownward
import tools.senko.materialdrain.ui.icons.filled.ArrowUpward
import tools.senko.materialdrain.ui.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import tools.senko.materialdrain.provider.api.HostScreen
import tools.senko.materialdrain.provider.api.ScreenConfig
import tools.senko.materialdrain.provider.api.screenProblems
import tools.senko.materialdrain.ui.components.AppMenuItem
import tools.senko.materialdrain.ui.components.OverflowMenuButton
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R

// ---- Screens ----

@Composable
internal fun HostScreen.label(): String = when (this) {
    HostScreen.UPLOAD -> stringResource(R.string.upload_upload)
    HostScreen.FILES -> stringResource(R.string.settings_files)
    HostScreen.LISTS -> stringResource(R.string.screen_lists)
    HostScreen.FILESYSTEM -> stringResource(R.string.files_filesystem)
}

@Composable
internal fun HostScreen.help(): String = when (this) {
    HostScreen.UPLOAD -> stringResource(R.string.settings_picking_files_to_upload)
    HostScreen.FILES -> stringResource(R.string.settings_a_flat_list_of_every)
    HostScreen.LISTS -> stringResource(R.string.settings_shareable_lists_of_files)
    HostScreen.FILESYSTEM -> stringResource(R.string.settings_the_folder_browser)
}

/** The actions a screen can leave out, by the names a config uses for them. */
private val HideableActions = listOf(
    "UPLOAD" to R.string.upload_upload, "MKDIR" to R.string.browser_new_folder, "RENAME" to R.string.settings_rename_and_move, "DELETE" to R.string.browser_delete,
    "ARCHIVE_BROWSE" to R.string.settings_look_inside_archives
)

/** One screen of the config, with what it may hold besides its name, which is kept as it is. */
internal data class ScreenEntry(
    val screen: String,
    val name: String?,
    val disabled: List<String>,
    val extra: JsonObject,
    val id: String? = null,
    val root: String? = null
) {
    fun toJson(): JsonElement {
        if (id.isNullOrBlank() && name.isNullOrBlank() && root.isNullOrBlank() && disabled.isEmpty() && extra.isEmpty()) return JsonPrimitive(screen)
        return JsonObject(LinkedHashMap<String, JsonElement>().apply {
            put("screen", JsonPrimitive(screen))
            if (!id.isNullOrBlank()) put("id", JsonPrimitive(id))
            if (!name.isNullOrBlank()) put("name", JsonPrimitive(name))
            if (!root.isNullOrBlank()) put("root", JsonPrimitive(root))
            if (disabled.isNotEmpty()) put("disabled_capabilities", JsonArray(disabled.map { JsonPrimitive(it) }))
            putAll(extra)
        })
    }

    /** What the tab is called: its own name, or the screen's. */
    @Composable
    fun title(): String = name?.takeIf { it.isNotBlank() } ?: HostScreen.entries.firstOrNull { it.name == screen }?.label() ?: screen

    /** The tab as the app reads it, for its id and checks (see screenProblems); null for a kind the app doesn't know. */
    fun toScreenConfig(): ScreenConfig? = HostScreen.entries.firstOrNull { it.name == screen }?.let { ScreenConfig(it, id = id, root = root) }

    companion object {
        fun of(element: JsonElement): ScreenEntry? = when {
            element is JsonPrimitive && element.isString -> ScreenEntry(element.content.trim().uppercase(), null, emptyList(), JsonObject(emptyMap()))
            element is JsonObject -> element.textOf("screen")?.let { screen ->
                ScreenEntry(
                    screen = screen.trim().uppercase(),
                    name = element.textOf("name"),
                    disabled = (element["disabled_capabilities"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.uppercase() }.orEmpty(),
                    extra = JsonObject(element - setOf("screen", "id", "name", "root", "disabled_capabilities")),
                    id = element.textOf("id"),
                    root = element.textOf("root")
                )
            }
            else -> null
        }
    }
}

/** What's wrong with the screens of a config's [value] (see screenProblems): two tabs with one id, a root where it does nothing. */
internal fun screenEntryProblems(value: JsonElement?): List<String> =
    screenProblems((value as? JsonArray)?.mapNotNull { ScreenEntry.of(it)?.toScreenConfig() })

/** An id for another tab of [screen]'s kind that none of [entries] has yet: "filesystem-2", "filesystem-3"... */
private fun freeTabId(screen: String, entries: List<ScreenEntry>): String {
    val taken = entries.mapNotNull { it.toScreenConfig()?.tabId }.toSet()
    val base = screen.lowercase()
    return generateSequence(2) { it + 1 }.map { "$base-$it" }.first { it !in taken }
}

/**
 * The tabs: left to the app (every one the host can back), or chosen, each ticked one in the order shown. A tab's ⋮
 * menu (or a tap on it) gives its own name, id, root and the actions it leaves out, moves it, and for a Filesystem tab
 * adds another one (with an id of its own, so both show). What's wrong with a tab is said on its row.
 */
@Composable
internal fun ScreensField(spec: FieldSpec, value: JsonElement?, onValue: (JsonElement?) -> Unit) {
    val entries = (value as? JsonArray)?.mapNotNull { ScreenEntry.of(it) }
    val chosen = entries != null
    fun write(list: List<ScreenEntry>) = onValue(JsonArray(list.map { it.toJson() }))

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = chosen, role = Role.Switch, onValueChange = { on -> onValue(if (on) initialValue(spec) else null) })
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(stringResource(R.string.settings_choose_the_tabs_myself), style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (chosen) stringResource(R.string.settings_ticked_tabs_show_in_this) else spec.help,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = chosen, onCheckedChange = null)
        }
        if (entries != null) {
            val unticked = HostScreen.entries.filter { screen -> entries.none { it.screen == screen.name } }
            // The ids taken more than once: those tabs say so, as only the first of them shows
            val ids = entries.map { it.toScreenConfig()?.tabId }
            Column(modifier = Modifier.fillMaxWidth().clip(RowShape).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                entries.forEachIndexed { index, entry ->
                    ScreenRow(
                        entry = entry,
                        ticked = true,
                        repeatedId = ids[index] != null && ids.count { it == ids[index] } > 1,
                        onTick = { write(entries.filterIndexed { i, _ -> i != index }) },
                        onChange = { changed -> write(entries.toMutableList().also { it[index] = changed }) },
                        onUp = if (index > 0) ({ write(entries.toMutableList().also { java.util.Collections.swap(it, index, index - 1) }) }) else null,
                        onDown = if (index < entries.lastIndex) ({ write(entries.toMutableList().also { java.util.Collections.swap(it, index, index + 1) }) }) else null,
                        // Right under this one, with its own id so both show. Only the filesystem: another tab of the other
                        // kinds would show the very same thing, while a Filesystem tab can have a root of its own
                        onAddAnother = if (entry.screen == HostScreen.FILESYSTEM.name) ({
                            val another = ScreenEntry(entry.screen, null, emptyList(), JsonObject(emptyMap()), id = freeTabId(entry.screen, entries))
                            write(entries.toMutableList().also { it.add(index + 1, another) })
                        }) else null
                    )
                }
                unticked.forEach { screen ->
                    val entry = ScreenEntry(screen.name, null, emptyList(), JsonObject(emptyMap()))
                    ScreenRow(entry = entry, ticked = false, repeatedId = false, onTick = { write(entries + entry) }, onChange = {}, onUp = null, onDown = null, onAddAnother = null)
                }
            }
        }
    }
}

@Composable
private fun ScreenRow(
    entry: ScreenEntry,
    ticked: Boolean,
    repeatedId: Boolean,
    onTick: () -> Unit,
    onChange: (ScreenEntry) -> Unit,
    onUp: (() -> Unit)?,
    onDown: (() -> Unit)?,
    onAddAnother: (() -> Unit)?
) {
    val screen = HostScreen.entries.firstOrNull { it.name == entry.screen }
    var editing by remember(entry.screen) { mutableStateOf(false) }
    val tabId = entry.toScreenConfig()?.tabId ?: entry.screen.lowercase()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            // Ticked, a tap opens its name and actions; not ticked, it ticks it
            .clickable { if (ticked) editing = true else onTick() }
            .padding(end = 4.dp)
    ) {
        Checkbox(checked = ticked, onCheckedChange = { onTick() })
        Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                entry.title(),
                style = MaterialTheme.typography.bodyLarge,
                color = if (ticked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                listOfNotNull(
                    // A root or an id of its own says more than what the kind of tab is
                    entry.root?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.settings_in, it.trim('/')) } ?: screen?.help(),
                    "id $tabId".takeIf { !entry.id.isNullOrBlank() },
                    stringResource(R.string.settings_left_out, entry.disabled.size).takeIf { entry.disabled.isNotEmpty() }
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            // What's wrong with the tab, on the tab itself (see screenProblems)
            val problem = when {
                repeatedId -> stringResource(R.string.settings_another_tab_has_the_id, tabId)
                screen != HostScreen.FILESYSTEM && !entry.root.isNullOrBlank() -> stringResource(R.string.settings_root_folders_only_work_on)
                else -> null
            }
            problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
        if (ticked) {
            OverflowMenuButton(contentDescription = "${entry.title()} options") { close ->
                AppMenuItem(stringResource(R.string.settings_name_id_and_actions), leadingIcon = Icons.Filled.Edit, onClick = { close(); editing = true })
                AppMenuItem(stringResource(R.string.media_move_up), leadingIcon = Icons.Filled.ArrowUpward, enabled = onUp != null, onClick = { close(); onUp?.invoke() })
                AppMenuItem(stringResource(R.string.media_move_down), leadingIcon = Icons.Filled.ArrowDownward, enabled = onDown != null, onClick = { close(); onDown?.invoke() })
                if (onAddAnother != null) {
                    AppMenuItem(stringResource(R.string.settings_another_tab, screen?.label() ?: entry.screen), leadingIcon = Icons.Filled.Add, onClick = { close(); onAddAnother() })
                }
            }
        }
    }
    if (editing) {
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(screen?.label() ?: entry.screen) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = entry.name.orEmpty(),
                        onValueChange = { onChange(entry.copy(name = it)) },
                        label = { Text(stringResource(R.string.settings_tab_name)) },
                        placeholder = { Text(screen?.label() ?: entry.screen) },
                        supportingText = { Text(stringResource(R.string.settings_replaces_the_tab_s_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = entry.id.orEmpty(),
                        // An id is a word: no spaces, so it reads the same in the config
                        onValueChange = { onChange(entry.copy(id = it.replace(Regex("\\s"), "-").ifEmpty { null })) },
                        label = { Text(stringResource(R.string.settings_id)) },
                        placeholder = { Text(entry.screen.lowercase()) },
                        isError = repeatedId,
                        supportingText = {
                            Text(
                                if (repeatedId) stringResource(R.string.settings_another_tab_has_this_id)
                                else stringResource(R.string.settings_needed_for_a_second_tab, entry.screen.lowercase())
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (screen == HostScreen.FILESYSTEM) {
                        OutlinedTextField(
                            value = entry.root.orEmpty(),
                            onValueChange = { onChange(entry.copy(root = it.ifEmpty { null })) },
                            label = { Text(stringResource(R.string.settings_root_folder)) },
                            placeholder = { Text(stringResource(R.string.settings_the_whole_host)) },
                            supportingText = { Text(stringResource(R.string.settings_the_folder_this_tab_opens)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Text(stringResource(R.string.settings_leave_out_on_this_tab), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HideableActions.forEach { (capability, label) ->
                            val hidden = capability in entry.disabled
                            FilterChip(
                                selected = hidden,
                                onClick = { onChange(entry.copy(disabled = if (hidden) entry.disabled - capability else entry.disabled + capability)) },
                                label = { Text(stringResource(label)) }
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { editing = false }) { Text(stringResource(R.string.common_done)) } }
        )
    }
}
