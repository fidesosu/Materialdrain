package tools.senko.materialdrain.update

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import tools.senko.materialdrain.R
import tools.senko.materialdrain.settings.ui.openLink
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews
import tools.senko.materialdrain.ui.theme.AppShapes
import tools.senko.materialdrain.util.formatSize

/** Why a header tapped in the full update sheet can't be chosen (see [UpdateSheet]). */
private sealed interface HeaderNote {
    /** An older build: Android doesn't install one over a newer one. [release]: its release page, for a stable one */
    data class Older(val release: String?) : HeaderNote

    /** A dev build other than the newest: only the newest one's APK is kept */
    data object DevGone : HeaderNote

    /** The release still to come */
    data object NotReleased : HeaderNote
}

/**
 * Offers [update]. The small sheet is as it was: what it is, everything it brings that this build doesn't have, then
 * Update (the newest, download and install), Later, or Skip this version. Swiped up, it grows into the whole screen with
 * every build's changes, where a newer stable release can be picked instead ([onInstallRelease]); an older build, or a
 * dev build no longer kept, says why it can't be.
 */
@Composable
fun UpdateSheet(
    update: AvailableUpdate,
    installed: InstalledBuild,
    download: UpdateDownload,
    onUpdate: () -> Unit,
    onLater: () -> Unit,
    onSkip: () -> Unit,
    onInstallRelease: (versionName: String) -> Unit
) {
    val context = LocalContext.current
    var filter by rememberSaveable { mutableStateOf(ChangeFilter.ALL) }
    var selected by remember { mutableStateOf<HistoryRow.Header?>(null) }
    var note by remember { mutableStateOf<HeaderNote?>(null) }
    // The newest release's own list goes back further than what it brings: the full sheet shows all of it
    val history = update.info.changes.ifEmpty { update.changes }
    val rows = remember(history, installed, filter) { historyRows(history, installed, filter) }
    val smallKeys = remember(update.changes) { update.changes.take(SMALL_CHANGES).map { HistoryRow.Change(it, newer = true).key }.toSet() }
    // Whether a header is the offered update itself
    fun isOffered(header: HistoryRow.Header) = header.name == update.info.versionName &&
        (header.kind == HeaderKind.DEV) == update.isDev
    val choice = selected?.takeUnless(::isOffered)

    ChangesSheet(
        rows = rows,
        smallKeys = smallKeys,
        smallCount = update.changes.size,
        filter = filter,
        onFilterChange = { filter = it; selected = null; note = null },
        onDismiss = onLater,
        empty = stringResource(R.string.app_this_version_came_without_a),
        selected = selected?.key,
        onHeaderClick = { header ->
            note = null
            when {
                !header.newer -> note = HeaderNote.Older(header.name.takeIf { header.kind == HeaderKind.STABLE })
                isOffered(header) -> selected = header
                header.kind == HeaderKind.DEV -> note = HeaderNote.DevGone
                header.name == null -> note = HeaderNote.NotReleased
                else -> selected = header
            }
        },
        onCollapsed = { selected = null; note = null },
        header = { UpdateHeader(update, installed) },
        footer = { close ->
            UpdateFooter(
                installed = installed,
                download = download,
                note = note,
                choice = choice?.name,
                onOpenRelease = { name -> openLink(context, "$RELEASES_URL/tag/v$name") },
                onUpdate = {
                    val name = choice?.name
                    if (name != null) onInstallRelease(name) else onUpdate()
                },
                onLater = { close(onLater) },
                onSkip = { close(onSkip) }
            )
        }
    )
}

/** The top of the update sheet: which version it is, and what the list under it is. */
@Composable
private fun UpdateHeader(update: AvailableUpdate, installed: InstalledBuild) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.app_materialdrain, update.info.versionName), style = MaterialTheme.typography.headlineSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (update.isDev) stringResource(R.string.app_development_build) else stringResource(R.string.app_stable_release),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier
                        .clip(AppShapes.Small)
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                )
                if (update.info.size > 0) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        formatSize(update.info.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Text(
            stringResource(R.string.app_what_s_new_since_your, installed.versionName),
            style = MaterialTheme.typography.titleMedium
        )
    }
}

/**
 * The bottom of the update sheet: why a tapped build can't be chosen ([note]), the download, and the buttons. Update
 * installs the newest, or [choice] once a newer stable release is chosen in the full sheet.
 */
@Composable
private fun UpdateFooter(
    installed: InstalledBuild,
    download: UpdateDownload,
    note: HeaderNote?,
    choice: String?,
    onOpenRelease: (String) -> Unit,
    onUpdate: () -> Unit,
    onLater: () -> Unit,
    onSkip: () -> Unit
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(top = 8.dp)) {
        if (note != null) {
            Column {
                Text(
                    when (note) {
                        is HeaderNote.Older -> stringResource(R.string.update_older_not_installable)
                        HeaderNote.DevGone -> stringResource(R.string.update_dev_build_not_kept)
                        HeaderNote.NotReleased -> stringResource(R.string.update_not_released_yet)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (note is HeaderNote.Older && note.release != null) {
                    TextButton(onClick = { onOpenRelease(note.release) }) { Text(stringResource(R.string.update_open_release_page)) }
                }
            }
        }
        when (download) {
            is UpdateDownload.Running -> {
                val progress = download.progress
                if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            is UpdateDownload.Failed -> Text(
                download.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
            UpdateDownload.None -> if (!installed.updatable) Text(
                stringResource(R.string.app_this_build_is_signed_for),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = onSkip) { Text(stringResource(R.string.app_skip_this_version)) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onLater) { Text(stringResource(R.string.app_later)) }
            Spacer(Modifier.width(8.dp))
            Button(
                enabled = download !is UpdateDownload.Running,
                onClick = { if (installed.updatable) onUpdate() else openLink(context, "$RELEASES_URL/") }
            ) {
                Text(
                    when {
                        !installed.updatable -> stringResource(R.string.app_releases)
                        download is UpdateDownload.Running -> stringResource(R.string.app_downloading)
                        download is UpdateDownload.Failed -> stringResource(R.string.media_try_again)
                        choice != null -> stringResource(R.string.update_install_version, choice)
                        else -> stringResource(R.string.settings_update)
                    }
                )
            }
        }
    }
}

/**
 * One change: the part before its first colon (most changes start with what they're about, "Wallpaper colours on Android
 * 10 and 11 too: …") in bold, the first lines of the rest; tapping shows all of it.
 */
@Composable
internal fun ChangeRow(change: UpdateChange) {
    var expanded by rememberSaveable(change.time, change.text) { mutableStateOf(false) }
    val headline = change.text.substringBefore(": ", "").takeIf { it.isNotEmpty() && it.length <= 120 }
    val text = buildAnnotatedString {
        if (headline != null) {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(headline) }
            append(": ")
            append(change.text.substringAfter(": "))
        } else {
            append(change.text)
        }
    }
    Row(modifier = Modifier.fillMaxWidth().clip(AppShapes.Small).clickable { expanded = !expanded }) {
        Text("•", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.animateContentSize()
        )
    }
}

// ---- Previews ----

private val previewInstalled = InstalledBuild("1.6.2", 900_000, 1_790_000_000, updatable = true, isDev = false)

private val previewChanges = listOf(
    "Wallpaper colours on Android 10 and 11 too: where Android doesn't colour apps from the wallpaper itself (before 12), the app makes its colours from the wallpaper's main colour the way Android 12 does, and follows it when the wallpaper changes.",
    "The app lock keeps the app shut until it's unlocked: while locked, nothing of it is drawn, open dialogs and menus close, and nothing is loaded from the host.",
    "Other apps can no longer connect to the song player: only the app itself and the system's media controls can.",
    "A file picked for upload no longer shows as \"Error reading file\" when the app it comes from leaves out its name or size.",
    "An SMB file's address on the device opens only that file."
).mapIndexed { i, text -> UpdateChange(1_792_000_000L - i * 3600, text, "1.6.4-dev.${5 - i}", null) }

private fun previewUpdate(changes: List<UpdateChange> = previewChanges, isDev: Boolean = false) = AvailableUpdate(
    info = UpdateInfo("1.6.4", 950_000, 1_792_000_000, "Materialdrain-1.6.4.apk", "", 14_680_064, changes),
    isDev = isDev,
    apkUrl = "",
    changes = changes
)

/** The small sheet's look, without its window: its header, changes and footer. */
@Composable
private fun SmallSheetPreview(update: AvailableUpdate, installed: InstalledBuild, download: UpdateDownload, note: HeaderNote? = null) {
    Surface {
        Column(modifier = Modifier.padding(24.dp)) {
            UpdateHeader(update, installed)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                update.changes.forEach { ChangeRow(it) }
            }
            UpdateFooter(installed, download, note, choice = null, onOpenRelease = {}, onUpdate = {}, onLater = {}, onSkip = {})
        }
    }
}

@ThemePreviews
@Composable
private fun UpdateSheetPreview() = PreviewTheme {
    SmallSheetPreview(previewUpdate(), previewInstalled, UpdateDownload.None)
}

@ThemePreviews
@Composable
private fun UpdateSheetDownloadingPreview() = PreviewTheme {
    SmallSheetPreview(previewUpdate(previewChanges.take(3), isDev = true), previewInstalled, UpdateDownload.Running(0.4f))
}

@ThemePreviews
@Composable
private fun UpdateSheetFailedPreview() = PreviewTheme {
    SmallSheetPreview(
        previewUpdate(previewChanges.take(2)), previewInstalled,
        UpdateDownload.Failed("The downloaded file isn't the one the release describes. Try again.")
    )
}

@ThemePreviews
@Composable
private fun UpdateSheetOlderNotePreview() = PreviewTheme {
    SmallSheetPreview(previewUpdate(previewChanges.take(1)), previewInstalled, UpdateDownload.None, HeaderNote.Older("1.6.0"))
}
