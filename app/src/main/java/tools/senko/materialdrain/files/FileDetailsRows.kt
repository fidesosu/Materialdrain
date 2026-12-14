package tools.senko.materialdrain.files

import tools.senko.materialdrain.ui.theme.AppShapes
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.automirrored.filled.OpenInNew
import tools.senko.materialdrain.ui.icons.filled.ContentCopy
import tools.senko.materialdrain.ui.icons.filled.DataUsage
import tools.senko.materialdrain.ui.icons.filled.Download
import tools.senko.materialdrain.ui.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tools.senko.materialdrain.provider.api.PixeldrainRichDetails
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.ui.components.ExpandableText
import tools.senko.materialdrain.ui.components.FadeText
import tools.senko.materialdrain.util.formatApiDateTimeString
import tools.senko.materialdrain.util.formatSize
import tools.senko.materialdrain.util.parseDateTime
import java.text.NumberFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import android.content.res.Resources
import tools.senko.materialdrain.archive.ArchivePath

/** The corners of the cards on this page, the same as the app's other floating cards. */
internal val DetailCardShape = AppShapes.Card

// ---- Stats ----

/** Pixeldrain's counts of the file: views, downloads and the bandwidth it used. */
@Composable
internal fun StatsRow(rich: PixeldrainRichDetails) {
    val numbers = NumberFormat.getIntegerInstance()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        rich.views?.let { StatTile(Icons.Filled.Visibility, numbers.format(it), stringResource(R.string.files_views)) }
        rich.downloads?.let { StatTile(Icons.Filled.Download, numbers.format(it), stringResource(R.string.files_downloads)) }
        rich.bandwidthUsed?.let { StatTile(Icons.Filled.DataUsage, formatSize(it), stringResource(R.string.files_bandwidth)) }
    }
}

@Composable
private fun RowScope.StatTile(icon: ImageVector, value: String, label: String) {
    Column(
        modifier = Modifier
            .weight(1f)
            .clip(DetailCardShape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.height(6.dp))
        FadeText(value, style = MaterialTheme.typography.titleLarge)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---- Details ----

@Composable
internal fun DetailsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(DetailCardShape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(vertical = 8.dp)
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp)
        )
        content()
    }
}

@Composable
internal fun RowDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        // Under the text, not the icons, like the lists in the system settings
        modifier = Modifier.padding(start = 56.dp, end = 16.dp)
    )
}

/**
 * One detail: its icon, its name over its value (selectable), an optional line under the value, and buttons to copy or
 * open it. The value shows [collapsedLines] lines at most, and all of it when tapped (see [ExpandableText]).
 *
 * Everything is placed from the top, where a one-line row centred it: a value unfolding only grows the row downwards,
 * its name and value and the icons staying where they are, as far down as centring put them when the value was one line.
 */
@Composable
internal fun DetailRow(
    icon: ImageVector,
    label: String,
    value: String,
    supporting: String? = null,
    monospace: Boolean = false,
    collapsedLines: Int = 3,
    cutInMiddle: Boolean = true,
    onCopy: (() -> Unit)? = null,
    onOpen: (() -> Unit)? = null
) {
    val hasButtons = onCopy != null || onOpen != null
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            // Where centring put it beside a one-line value (and line under it)
            modifier = Modifier.padding(top = if (hasButtons) 12.dp else if (supporting != null) 16.dp else 8.dp).size(24.dp)
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f).padding(top = if (hasButtons) 4.dp else 0.dp, end = 8.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ExpandableText(
                value,
                style = MaterialTheme.typography.bodyLarge,
                fontFamily = if (monospace) FontFamily.Monospace else null,
                collapsedLines = collapsedLines,
                cutInMiddle = cutInMiddle
            )
            supporting?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        onOpen?.let {
            IconButton(onClick = it) { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.files_open, label), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (onCopy != null) {
            IconButton(onClick = onCopy) { Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.files_copy, label), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else if (onOpen == null) {
            Spacer(Modifier.width(12.dp))
        }
    }
}

/** "3 days ago" for a date as the hosts write it; null when it can't be read. */
internal fun relativeTime(date: String): String? = parseDateTime(date)?.let {
    DateUtils.getRelativeTimeSpanString(it.toEpochMilli(), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
}

/** The folder a path-based file is in, e.g. "/Photos/2024"; null for files with an id, or at the top. */
internal fun folderOf(file: StorageNode): String? {
    if (file.ref.id != null && file.ref.path.isBlank()) return null
    // Inside an archive, the archive is one of the folders
    val path = ArchivePath.parse(file.ref.path)?.let { "${it.archive.path.trim('/')}/${it.inside}" } ?: file.ref.path.trim('/')
    if (!path.contains('/')) return null
    return "/" + path.trim('/').substringBeforeLast('/')
}

/** When Pixeldrain deletes the file by itself, e.g. "after 10 downloads"; null when it doesn't. */
internal fun autoDeleteText(rich: PixeldrainRichDetails, res: Resources): String? {
    val date = rich.deleteAfterDate?.takeIf { it.isNotBlank() && !it.startsWith("0001") }?.let { formatApiDateTimeString(it) }
    val downloads = rich.deleteAfterDownloads?.takeIf { it > 0 }
    return when {
        date != null && downloads != null -> res.getQuantityString(R.plurals.files_deletes_on_or_after, downloads, date, downloads)
        date != null -> res.getString(R.string.files_deletes_on, date)
        downloads != null -> res.getQuantityString(R.plurals.files_deletes_after, downloads, downloads)
        else -> null
    }
}
