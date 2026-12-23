package tools.senko.materialdrain.settings.ui

import tools.senko.materialdrain.ui.theme.AppShapes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.automirrored.filled.KeyboardArrowLeft
import tools.senko.materialdrain.ui.icons.automirrored.filled.KeyboardArrowRight
import tools.senko.materialdrain.ui.icons.automirrored.filled.OpenInNew
import tools.senko.materialdrain.ui.icons.filled.Language
import tools.senko.materialdrain.ui.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import tools.senko.materialdrain.util.parseDateTime
import java.text.NumberFormat
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Currency
import java.util.Locale
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R

/** The corners of the account page's cards, the same as the file details' cards. */
internal val AccountCardShape = AppShapes.Card

@Composable
internal fun WarningBanner(message: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(AccountCardShape)
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
        Spacer(Modifier.width(12.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
    }
}

// ---- Building blocks of the account's cards ----

/** A card of the page: its [title] (and an [action] beside it), then its rows. */
@Composable
internal fun AccountCard(
    title: String,
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AccountCardShape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f).padding(top = 8.dp, bottom = 4.dp)
            )
            action?.invoke()
        }
        content()
    }
}

/** A smaller title inside a card, above a group of its rows. */
@Composable
internal fun CardSubtitle(text: String, action: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp)) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
internal fun CardDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        // Under the text, not the icons, like the file details
        modifier = Modifier.padding(start = 56.dp, end = 16.dp)
    )
}

/** A short explanation inside a card. */
@Composable
internal fun CardNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
    )
}

/** The buttons at the bottom of a card, wrapping onto a second line when they don't fit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CardButtons(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
    ) { content() }
}

/**
 * One detail of the account: its icon, its name over its value, an optional line under it, and whatever [trailing] is
 * at its end (a button, a switch).
 */
@Composable
internal fun AccountRow(
    icon: ImageVector,
    label: String,
    value: String,
    supporting: String? = null,
    monospace: Boolean = false,
    padded: Boolean = true,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (padded) 16.dp else 0.dp, end = if (padded) 8.dp else 0.dp, top = 8.dp, bottom = 8.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SelectionContainer {
                Text(value, style = MaterialTheme.typography.bodyLarge, fontFamily = if (monospace) FontFamily.Monospace else null)
            }
            supporting?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        trailing?.invoke()
    }
}

/** A setting which is on or off, as a row with a switch; the whole row turns it. */
@Composable
internal fun AccountSwitchRow(icon: ImageVector, title: String, summary: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onChange(!checked) }
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/**
 * What [loadable] holds, or a spinner while it loads, or why it couldn't be: for what only the website allows, with a
 * link to it.
 */
@Composable
internal fun <T> LoadableRows(loadable: Loadable<T>, content: @Composable (T) -> Unit) {
    when (loadable) {
        Loadable.Loading -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        is Loadable.Failed -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)) {
            Text(
                loadable.message,
                style = MaterialTheme.typography.bodySmall,
                color = if (loadable.websiteOnly) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f)
            )
            if (loadable.websiteOnly) WebsiteLink(WEBSITE_SETTINGS_URL, stringResource(R.string.settings_this))
        }
        is Loadable.Loaded -> content(loadable.data)
    }
}

/**
 * For what pixeldrain only lets its website do: an icon which, tapped, first says where it goes, then opens [url] in the
 * browser. [what] names what is done there, as the start of a sentence ("Changing your password").
 */
@Composable
internal fun WebsiteLink(url: String, what: String) {
    val context = LocalContext.current
    var asking by remember { mutableStateOf(false) }
    IconButton(onClick = { asking = true }) {
        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.settings_on_pixeldrain_com_2, what), tint = MaterialTheme.colorScheme.primary)
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            icon = { Icon(Icons.Filled.Language, contentDescription = null) },
            title = { Text(stringResource(R.string.settings_open_pixeldrain_com)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.settings_can_only_be_done_on, what))
                    Text(
                        url.removePrefix("https://"),
                        style = MaterialTheme.typography.bodyLarge,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            },
            confirmButton = { Button(onClick = { asking = false; openLink(context, url) }) { Text(stringResource(R.string.browser_open)) } },
            dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.browser_cancel)) } }
        )
    }
}

/** A month, with buttons to the one before and after (not past the current one). */
@Composable
internal fun MonthSwitcher(month: YearMonth, onChange: (YearMonth) -> Unit) {
    val isCurrent = !month.isBefore(YearMonth.now(ZoneOffset.UTC))
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onChange(month.minusMonths(1)) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.settings_month_before))
        }
        Text(month.format(MonthFormat), style = MaterialTheme.typography.labelLarge)
        IconButton(onClick = { onChange(month.plusMonths(1)) }, enabled = !isCurrent) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.settings_month_after))
        }
    }
}

internal val MonthFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM yyyy")

/** "€12.50" from micro euros (1000000 = €1). */
internal fun formatEuro(microEur: Long): String {
    val format = NumberFormat.getCurrencyInstance(Locale.getDefault()).apply { currency = Currency.getInstance("EUR") }
    return format.format(microEur / 1_000_000.0)
}

/** "€0.05" with a sign, for the parts of a transaction. */
internal fun formatEuroSigned(microEur: Long): String = (if (microEur > 0) "+" else "") + formatEuro(microEur)

/** "3 Oct 2026, 14:05" for an API date; the text itself when it can't be read. */
internal fun formatAccountDate(date: String?, withTime: Boolean = true): String {
    val instant = parseDateTime(date) ?: return date.orEmpty()
    val formatter = if (withTime) DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT) else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    return formatter.withZone(java.time.ZoneId.systemDefault()).format(instant)
}
