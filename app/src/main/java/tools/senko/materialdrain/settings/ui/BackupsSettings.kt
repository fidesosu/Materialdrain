package tools.senko.materialdrain.settings.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import tools.senko.materialdrain.R
import tools.senko.materialdrain.backup.SavedBackup
import tools.senko.materialdrain.backup.backupTimeName
import tools.senko.materialdrain.ui.LocalReduceMotion
import tools.senko.materialdrain.ui.components.ButtonSpinner
import tools.senko.materialdrain.ui.icons.filled.ExpandLess
import tools.senko.materialdrain.ui.icons.filled.ExpandMore
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews
import tools.senko.materialdrain.ui.theme.AppShapes
import tools.senko.materialdrain.util.formatSize
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** What the file picker offers: a zip, by any of the names apps have for one. */
private val BACKUP_TYPES = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")

private const val MINUTE_MS = 60_000L

/** How strong a text is that's only a hint, or can't be used: Material's for what's disabled. */
private const val FAINT_ALPHA = 0.38f

/** The Backups page: making and opening one, and a card for each, which unfolds to what's in it. */
@Composable
fun SettingsEnvironment.BackupsSection() {
    val viewModel = backupsViewModel
    val uiState by viewModel.uiState.collectAsState()
    val backups by viewModel.backups.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(viewModel::open) }

    LifecycleResumeEffect(viewModel) {
        viewModel.checkFiles()
        onPauseOrDispose {}
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.settings_backups_intro),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = viewModel::askName, enabled = !uiState.busy, modifier = Modifier.weight(1f)) {
                if (uiState.busy) ButtonSpinner() else Text(stringResource(R.string.settings_create_backup))
            }
            OutlinedButton(
                onClick = {
                    try {
                        picker.launch(BACKUP_TYPES)
                    } catch (_: ActivityNotFoundException) {
                        // No file picker on this device
                    }
                },
                enabled = !uiState.busy,
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(R.string.settings_open_file)) }
        }
        Spacer(modifier = Modifier.height(8.dp))
        backups.forEach { backup ->
            BackupCard(
                backup,
                expanded = uiState.expandedId == backup.id,
                missing = backup.id in uiState.missing,
                busy = uiState.busy,
                onToggle = { viewModel.toggle(backup) },
                onRestore = { viewModel.askRestore(backup) },
                onRemove = { viewModel.askRemove(backup) }
            )
        }
    }

    uiState.removing?.let { backup ->
        RemoveBackupDialog(
            backup,
            canDeleteFile = backup.id in uiState.deletable && backup.id !in uiState.missing,
            onRemove = viewModel::remove,
            onDismiss = viewModel::cancelRemove
        )
    }

    if (uiState.naming) BackupNameDialog(onCreate = viewModel::create, onDismiss = viewModel::cancelName)

    uiState.confirming?.let { backup ->
        AlertDialog(
            onDismissRequest = viewModel::cancelRestore,
            title = { Text(stringResource(R.string.settings_restore_this_backup)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    WhichBackup(backup)
                    Text(stringResource(R.string.settings_restore_explained))
                }
            },
            confirmButton = { Button(onClick = viewModel::restore) { Text(stringResource(R.string.settings_restore)) } },
            dismissButton = { TextButton(onClick = viewModel::cancelRestore) { Text(stringResource(R.string.browser_cancel)) } }
        )
    }
}

/** Which backup a prompt is about: its name, when it has one, and its time. */
@Composable
private fun WhichBackup(backup: SavedBackup) {
    Text(
        listOfNotNull(backup.name, formatBackupTime(backup.created)).joinToString("\n"),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary
    )
}

/** Asks before a backup goes off the list, and whether its file goes too: greyed out when the app can't delete it. */
@Composable
private fun RemoveBackupDialog(backup: SavedBackup, canDeleteFile: Boolean, onRemove: (deleteFile: Boolean) -> Unit, onDismiss: () -> Unit) {
    var ticked by rememberSaveable(backup.id) { mutableStateOf(false) }
    val deleteFile = ticked && canDeleteFile
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_are_you_sure)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                WhichBackup(backup)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(value = deleteFile, enabled = canDeleteFile, role = Role.Checkbox, onValueChange = { ticked = it })
                ) {
                    Checkbox(checked = deleteFile, onCheckedChange = null, enabled = canDeleteFile)
                    Text(
                        stringResource(R.string.settings_delete_file_too),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (canDeleteFile) 1f else FAINT_ALPHA)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onRemove(deleteFile) },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)
            ) { Text(stringResource(R.string.settings_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.browser_cancel)) } }
    )
}

/** Asks what to call a new backup. Left empty it's called by the time, which the field shows, going on with the clock. */
@Composable
private fun BackupNameDialog(onCreate: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(MINUTE_MS - System.currentTimeMillis() % MINUTE_MS)
            value = System.currentTimeMillis()
        }
    }
    val label = stringResource(R.string.settings_name)
    // Fainter than a field's own, so the time doesn't look typed
    val faint = MaterialTheme.colorScheme.onSurface.copy(alpha = FAINT_ALPHA)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_create_backup)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // Above the field: one of the field's own would hide the time until it's tapped
                Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.clearAndSetSemantics {})
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text(backupTimeName(now), color = faint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    suffix = { Text(".zip", color = faint) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onCreate(name) }),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = label }
                )
            }
        },
        confirmButton = { Button(onClick = { onCreate(name) }) { Text(stringResource(R.string.browser_create)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.browser_cancel)) } }
    )
}

@Composable
private fun formatBackupTime(created: Long): String = remember(created) {
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(Instant.ofEpochMilli(created).atZone(ZoneId.systemDefault()))
}

@Composable
private fun BackupCard(
    backup: SavedBackup,
    expanded: Boolean,
    missing: Boolean,
    busy: Boolean,
    onToggle: () -> Unit,
    onRestore: () -> Unit,
    onRemove: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val reduceMotion = LocalReduceMotion.current
    Card(
        shape = AppShapes.Large,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    val name = backup.name
                    Text(
                        name ?: formatBackupTime(backup.created),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (missing) {
                        Text(stringResource(R.string.settings_file_not_found), style = MaterialTheme.typography.bodySmall, color = colors.error)
                    } else {
                        Text(
                            listOfNotNull(
                                name?.let { formatBackupTime(backup.created) },
                                backup.appVersion.takeIf { it.isNotBlank() }?.let { stringResource(R.string.settings_config_version_text, it) },
                                backup.size.takeIf { it > 0 }?.let(::formatSize)
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                }
                Icon(
                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = stringResource(if (expanded) R.string.settings_collapse else R.string.settings_expand),
                    tint = colors.onSurfaceVariant
                )
            }
            // As the settings' explanations unfold (see Explanation), but from the top, so what's in it stays in its place
            AnimatedVisibility(
                visible = expanded,
                enter = if (reduceMotion) fadeIn(tween(100)) else expandVertically(tween(UNFOLD_MS), expandFrom = Alignment.Top) + fadeIn(tween(UNFOLD_MS)),
                exit = if (reduceMotion) fadeOut(tween(100)) else shrinkVertically(tween(UNFOLD_MS), shrinkTowards = Alignment.Top) + fadeOut(tween(UNFOLD_MS / 2))
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                ) {
                    ContentRow(
                        stringResource(R.string.settings_backup_settings),
                        if (backup.settings == 0) stringResource(R.string.settings_backup_all_defaults) else stringResource(R.string.settings_backup_changed, backup.settings)
                    )
                    ContentRow(
                        stringResource(R.string.app_hosts),
                        backup.hosts.joinToString(", ").ifEmpty { stringResource(R.string.settings_backup_none) }
                    )
                    if (backup.file.isNotEmpty()) ContentRow(stringResource(R.string.common_file), backup.path)
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onRestore, enabled = !busy && !missing) { Text(stringResource(R.string.settings_restore)) }
                        TextButton(onClick = onRemove, enabled = !busy) { Text(stringResource(R.string.settings_remove)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContentRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(88.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = 6, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

// ---- Previews ----

@ThemePreviews
@Composable
private fun BackupCardPreview() = PreviewTheme {
    val backup = SavedBackup(
        "a", "", 1_798_034_700_000, "1.6.2", 48_000, settings = 12, hosts = listOf("Home NAS", "Nextcloud"),
        file = "Before reset.zip", folder = "Download/Materialdrain"
    )
    Column(modifier = Modifier.padding(16.dp)) {
        BackupCard(backup, expanded = true, missing = false, busy = false, {}, {}, {})
        BackupCard(backup.copy(id = "b"), expanded = false, missing = false, busy = false, {}, {}, {})
        BackupCard(backup.copy(id = "c", file = ""), expanded = false, missing = true, busy = false, {}, {}, {})
    }
}
