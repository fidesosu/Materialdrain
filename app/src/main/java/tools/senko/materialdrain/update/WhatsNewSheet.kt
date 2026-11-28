package tools.senko.materialdrain.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tools.senko.materialdrain.R
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews

/**
 * Once after an update: what the version now installed brought since the one before ([changes], newest first), with the
 * same list as the update sheet. Swiped up, it grows into the whole screen with the changes of every build before too
 * ([history], the ones this build came with), under their builds' headers.
 */
@Composable
fun WhatsNewSheet(installed: InstalledBuild, changes: List<UpdateChange>, history: List<UpdateChange>, onClose: () -> Unit) {
    var filter by rememberSaveable { mutableStateOf(ChangeFilter.ALL) }
    val rows = remember(history, changes, installed, filter) { historyRows(history.ifEmpty { changes }, installed, filter) }
    val smallKeys = remember(changes) { changes.take(SMALL_CHANGES).map { HistoryRow.Change(it, newer = false).key }.toSet() }
    ChangesSheet(
        rows = rows,
        smallKeys = smallKeys,
        smallCount = changes.size,
        filter = filter,
        onFilterChange = { filter = it },
        onDismiss = onClose,
        header = { WhatsNewHeader(installed.versionName) },
        footer = { close -> WhatsNewFooter(onClose = { close(onClose) }) }
    )
}

@Composable
private fun WhatsNewHeader(versionName: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        Text(stringResource(R.string.app_what_s_new), style = MaterialTheme.typography.headlineSmall)
        Text(
            stringResource(R.string.app_materialdrain, versionName),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun WhatsNewFooter(onClose: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Spacer(Modifier.weight(1f))
        Button(onClick = onClose) { Text(stringResource(R.string.app_got_it)) }
    }
}

// ---- Previews ----

/** The small sheet's look, without its window. */
@ThemePreviews
@Composable
private fun WhatsNewSheetPreview() = PreviewTheme {
    Surface {
        Column(modifier = Modifier.padding(24.dp)) {
            WhatsNewHeader("1.6.5")
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                listOf(
                    "Lists show the shape of what's coming while they load: rows (or tiles, in the grid view) like the files', with soft bars where the names and details will be.",
                    "A failed download can be tried again: \"Try again\" on its message, or on its notification when the app was in the background.",
                    "Light or dark as the app is set, everywhere."
                ).mapIndexed { i, text -> UpdateChange(1_792_000_000L - i, text) }.forEach { ChangeRow(it) }
            }
            WhatsNewFooter(onClose = {})
        }
    }
}
