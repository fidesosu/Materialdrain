package tools.senko.materialdrain.hosts

import tools.senko.materialdrain.ui.components.ButtonSpinner
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.filled.Check
import tools.senko.materialdrain.ui.icons.filled.Close
import tools.senko.materialdrain.ui.icons.filled.Cloud
import tools.senko.materialdrain.ui.icons.filled.CloudOff
import tools.senko.materialdrain.ui.icons.filled.ExpandMore
import tools.senko.materialdrain.ui.icons.filled.QuestionMark
import tools.senko.materialdrain.ui.icons.filled.Refresh
import tools.senko.materialdrain.ui.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import tools.senko.materialdrain.auth.ApiKeySource
import tools.senko.materialdrain.auth.SessionManager
import tools.senko.materialdrain.provider.PIXELDRAIN_PROVIDER_ID
import tools.senko.materialdrain.provider.ProviderConfigStore
import tools.senko.materialdrain.provider.StoredProvider
import tools.senko.materialdrain.provider.hostTypeOf
import tools.senko.materialdrain.ui.LocalReduceMotion
import tools.senko.materialdrain.ui.components.AppMenu
import tools.senko.materialdrain.ui.components.AppMenuDefaults
import tools.senko.materialdrain.ui.components.AppMenuItem
import tools.senko.materialdrain.ui.components.FloatingCardShape
import tools.senko.materialdrain.ui.components.MenuEdge
import tools.senko.materialdrain.ui.components.MenuSide
import tools.senko.materialdrain.ui.components.floatingCardBorder
import tools.senko.materialdrain.ui.components.floatingCardColor
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews
import tools.senko.materialdrain.ui.components.AppMenuPreview
import tools.senko.materialdrain.ui.icons.filled.Storage
import tools.senko.materialdrain.ui.icons.filled.Dns
import tools.senko.materialdrain.ui.icons.filled.CloudSync
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import androidx.compose.ui.platform.LocalResources
import androidx.annotation.StringRes

/** Whether a host has a sign-in, shown next to its name in the switcher. */
enum class HostStatus(@StringRes val labelRes: Int) {
    SIGNED_IN(R.string.app_signed_in),
    NOT_SIGNED_IN(R.string.app_not_signed_in),
    NO_SIGN_IN_NEEDED(R.string.app_no_sign_in_needed)
}

/** The status in the app's language. */
val HostStatus.label: String
    @Composable get() = stringResource(labelRes)

/**
 * One host in the switcher. [detail] is the more specific line, e.g. the user the host is signed in as; [address] where
 * the host is, e.g. "nas.local/Documents", null when its config has none yet.
 */
data class HostOption(
    val id: String,
    val name: String,
    /** The kind of host, e.g. "WebDAV" */
    val kindLabel: String,
    val icon: ImageVector,
    val status: HostStatus,
    val detail: String,
    val address: String?
)

/**
 * Every host the user can switch to: the built-in Pixeldrain first, then the configured ones in the order they were
 * added. Built on each call, so it always reflects the current sign-ins.
 */
@Composable
fun hostOptions(
    configStore: ProviderConfigStore,
    sessionManager: SessionManager,
    signedInUser: String?,
): List<HostOption> {
    val source = sessionManager.activeSource()
    val pixeldrain = HostOption(
        id = PIXELDRAIN_PROVIDER_ID,
        name = stringResource(R.string.app_pixeldrain),
        kindLabel = stringResource(R.string.app_pixeldrain),
        icon = Icons.Filled.Cloud,
        status = if (source == ApiKeySource.NONE) HostStatus.NOT_SIGNED_IN else HostStatus.SIGNED_IN,
        detail = when (source) {
            ApiKeySource.LOGIN -> signedInUser?.let { stringResource(R.string.settings_signed_in_as, it) } ?: stringResource(R.string.app_signed_in)
            ApiKeySource.MANUAL -> stringResource(R.string.app_api_key_saved)
            ApiKeySource.NONE -> stringResource(R.string.app_no_api_key_yet)
        },
        address = "pixeldrain.com"
    )
    return listOf(pixeldrain) + configStore.providers.collectAsState().value.map { it.toHostOption(configStore) }
}

@Composable
private fun StoredProvider.toHostOption(configStore: ProviderConfigStore): HostOption {
    val type = hostTypeOf(config)
    val creds = configStore.credentials(id)
    val signedIn = creds.apiKey.isNotBlank() || creds.loginToken != null || creds.hasPassword
    val status = when {
        !type.needsSignIn -> HostStatus.NO_SIGN_IN_NEEDED
        signedIn -> HostStatus.SIGNED_IN
        else -> HostStatus.NOT_SIGNED_IN
    }
    return HostOption(
        id = id,
        name = config.name,
        kindLabel = stringResource(type.shortLabel),
        icon = type.icon,
        status = status,
        detail = when {
            status == HostStatus.SIGNED_IN && creds.username.isNotBlank() -> stringResource(R.string.settings_signed_in_as, creds.username)
            else -> status.label
        },
        address = type.address
    )
}

/** Green: the host answers. Grey: not checked yet, or no address to check. Red: it doesn't answer. */
private val ReachableColor = Color(0xFF2E7D32)
private val UnreachableColor = Color(0xFFC62828)

@Composable
private fun Reachability.color(): Color = when (this) {
    Reachability.REACHABLE -> ReachableColor
    Reachability.UNREACHABLE -> UnreachableColor
    Reachability.UNKNOWN, Reachability.OFFLINE -> MaterialTheme.colorScheme.outline
}

/** The symbol in the status badge, so the state doesn't hang on the colour alone. */
private val Reachability.symbol: ImageVector
    get() = when (this) {
        Reachability.REACHABLE -> Icons.Filled.Check
        Reachability.UNREACHABLE -> Icons.Filled.Close
        Reachability.UNKNOWN -> Icons.Filled.QuestionMark
        Reachability.OFFLINE -> Icons.Filled.CloudOff
    }

/** What the switcher says about a host's last check, e.g. "Reachable · 84 ms". */
@Composable
private fun HostCheck?.label(): String = when {
    this == null -> stringResource(R.string.app_checking)
    checking && checkedAtMillis == 0L -> stringResource(R.string.app_checking)
    reachability == Reachability.REACHABLE -> latencyMillis?.let { stringResource(R.string.app_reachable_ms, it) } ?: stringResource(R.string.app_reachable)
    reachability == Reachability.UNREACHABLE -> message ?: stringResource(R.string.app_not_reachable)
    reachability == Reachability.OFFLINE -> stringResource(R.string.app_this_device_is_offline)
    else -> message ?: stringResource(R.string.app_not_checked_yet)
}

private val SwitcherHeight = 40.dp
private val MenuWidth = 320.dp

/**
 * The host the browser is using, shown in the top bar: a floating card with the host's icon, its status badge (see
 * [StatusBadge]) and its name. Tapping it opens the list of hosts under it, in the same floating card look as the sort
 * menus: each with where it is, whether it answers (checked ahead of time by [HostHealth], so it's known before the
 * list opens) and whether it's signed in. Choosing one makes it the active host; the gear, or "Sign in", opens its own
 * settings.
 */
@Composable
fun HostSwitcher(
    hosts: List<HostOption>,
    activeId: String,
    checks: Map<String, HostCheck>,
    onSelect: (String) -> Unit,
    onOpenHostSettings: (String) -> Unit,
    onManage: () -> Unit,
    onOpened: () -> Unit,
    onRefresh: () -> Unit,
) {
    // The app's texts, for those its callbacks show
    val res = LocalResources.current
    var expanded by remember { mutableStateOf(false) }
    val active = hosts.firstOrNull { it.id == activeId } ?: hosts.first()
    val activeCheck = checks[active.id]
    val activeCheckLabel = activeCheck.label()
    val chevronTurn by animateFloatAsState(if (expanded && !LocalReduceMotion.current) 180f else 0f, label = "chevron")

    Box {
        Surface(
            onClick = {
                expanded = true
                onOpened()
            },
            shape = FloatingCardShape,
            color = floatingCardColor(),
            border = floatingCardBorder(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .height(SwitcherHeight)
                .widthIn(min = 150.dp, max = 240.dp)
                .semantics { contentDescription = res.getString(R.string.app_host_tap_to_switch_hosts, active.name, activeCheckLabel) }
        ) {
            Row(
                modifier = Modifier.padding(start = 10.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HostIcon(active, activeCheck, size = 26.dp, badgeSize = 12.dp, highlighted = false)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = active.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp).rotate(chevronTurn)
                )
            }
        }

        AppMenu(
            expanded = expanded,
            onDismiss = { expanded = false },
            side = MenuSide.Below,
            edge = MenuEdge.Center,
            minWidth = MenuWidth
        ) {
            HostMenuEntries(
                hosts = hosts,
                activeId = activeId,
                checks = checks,
                onSelect = {
                    expanded = false
                    onSelect(it)
                },
                onOpenHostSettings = {
                    expanded = false
                    onOpenHostSettings(it)
                },
                onManage = {
                    expanded = false
                    onManage()
                },
                onRefresh = onRefresh
            )
        }
    }
}

/** The entries of the switcher's menu: when the hosts were checked, each host, and Manage hosts. */
@Composable
private fun HostMenuEntries(
    hosts: List<HostOption>,
    activeId: String,
    checks: Map<String, HostCheck>,
    onSelect: (String) -> Unit,
    onOpenHostSettings: (String) -> Unit,
    onManage: () -> Unit,
    onRefresh: () -> Unit
) {
    MenuHeader(checks.values, onRefresh)
    hosts.forEach { host ->
        HostRow(
            host = host,
            check = checks[host.id],
            active = host.id == activeId,
            onClick = { onSelect(host.id) },
            onOpenSettings = { onOpenHostSettings(host.id) }
        )
    }
    Spacer(Modifier.height(4.dp))
    AppMenuItem(text = stringResource(R.string.app_manage_hosts), leadingIcon = Icons.Filled.Settings, onClick = onManage)
}

/** "Hosts", when they were last checked, and a button to check them all again now. */
@Composable
private fun MenuHeader(checks: Collection<HostCheck>, onRefresh: () -> Unit) {
    // Ticks along while the menu is open, so "1 min ago" doesn't stay "just now"
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(15_000)
        }
    }
    val checking = checks.any { it.checking }
    val lastChecked = checks.maxOfOrNull { it.checkedAtMillis }?.takeIf { it > 0 }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.app_hosts), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                when {
                    checking -> stringResource(R.string.app_checking)
                    lastChecked != null -> stringResource(R.string.app_checked, ago(now - lastChecked))
                    else -> stringResource(R.string.app_not_checked_yet)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onClick = onRefresh, enabled = !checking) {
            if (checking) {
                ButtonSpinner(18.dp)
            } else {
                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.app_check_the_hosts_again))
            }
        }
    }
}

@Composable
private fun ago(millis: Long): String {
    val minutes = millis / 60_000
    return when {
        minutes < 1 -> stringResource(R.string.app_just_now)
        minutes < 60 -> stringResource(R.string.app_min_ago, minutes)
        else -> stringResource(R.string.app_h_ago, minutes / 60)
    }
}

/**
 * A host in the list: its icon with the status badge, its name, what and where it is, and whether it answers and is
 * signed in. The active host has the tinted highlight of the menus' current choice.
 */
@Composable
private fun HostRow(
    host: HostOption,
    check: HostCheck?,
    active: Boolean,
    onClick: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    val variant = MaterialTheme.colorScheme.onSurfaceVariant
    val reachability = check?.reachability ?: Reachability.UNKNOWN
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppMenuDefaults.ItemShape)
            .background(if (active) accent.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
    ) {
        HostIcon(host, check, size = 40.dp, badgeSize = 16.dp, highlighted = active)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                host.name,
                style = MaterialTheme.typography.bodyLarge,
                color = if (active) accent else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                listOfNotNull(host.kindLabel, host.address).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = variant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "${check.label()} · ${host.detail}",
                style = MaterialTheme.typography.labelSmall,
                color = if (reachability == Reachability.UNREACHABLE) UnreachableColor else variant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (host.status == HostStatus.NOT_SIGNED_IN) {
            TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.settings_sign_in)) }
        } else {
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.app_settings_of, host.name), tint = variant)
            }
        }
    }
}

/** The host's kind in a circle, with its [StatusBadge] on the lower corner, like a contact's presence. */
@Composable
private fun HostIcon(host: HostOption, check: HostCheck?, size: Dp, badgeSize: Dp, highlighted: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(modifier = Modifier.size(size)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(if (highlighted) colors.primary.copy(alpha = 0.2f) else colors.secondaryContainer)
        ) {
            Icon(
                host.icon,
                contentDescription = null,
                tint = if (highlighted) colors.primary else colors.onSecondaryContainer,
                modifier = Modifier.size(size * 0.55f)
            )
        }
        StatusBadge(
            check,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(badgeSize)
        )
    }
}

/**
 * Whether the host answers: a tick on green, a cross on red, a question mark on grey (not checked, no address) or a
 * crossed-out cloud (the device is offline). While a check runs, a thin ring spins around it.
 */
@Composable
private fun StatusBadge(check: HostCheck?, modifier: Modifier = Modifier) {
    val reachability = check?.reachability ?: Reachability.UNKNOWN
    Box(contentAlignment = Alignment.Center, modifier = modifier) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .matchParentSize()
                .clip(CircleShape)
                .background(reachability.color())
                // Keeps the badge apart from the icon under it
                .border(1.5.dp, MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
        ) {
            Icon(reachability.symbol, contentDescription = null, tint = Color.White, modifier = Modifier.matchParentSize().padding(3.dp))
        }
        if (check == null || check.checking) {
            CircularProgressIndicator(strokeWidth = 1.5.dp, modifier = Modifier.matchParentSize())
        }
    }
}

// ---- Previews ----

/** Made-up hosts: the built-in Pixeldrain, a NAS that answers, one that doesn't and isn't signed in, one being checked. */
private val PreviewHosts = listOf(
    HostOption("pixeldrain", "Pixeldrain", "Pixeldrain", Icons.Filled.Cloud, HostStatus.SIGNED_IN, "Signed in as sam", "pixeldrain.com"),
    HostOption("nas", "Home NAS", "SMB", Icons.Filled.Storage, HostStatus.SIGNED_IN, "Signed in as sam", "192.168.1.20"),
    HostOption("dav", "Work files", "WebDAV", Icons.Filled.Dns, HostStatus.NOT_SIGNED_IN, "Not signed in", "dav.example.com"),
    HostOption("s3", "Backups", "S3", Icons.Filled.CloudSync, HostStatus.NO_SIGN_IN_NEEDED, "No sign-in needed", null)
)
private val PreviewChecks = mapOf(
    "pixeldrain" to HostCheck(Reachability.REACHABLE, latencyMillis = 84, checkedAtMillis = 1),
    "nas" to HostCheck(Reachability.REACHABLE, latencyMillis = 3, checkedAtMillis = 1),
    "dav" to HostCheck(Reachability.UNREACHABLE, message = "Address not found", checkedAtMillis = 1),
    "s3" to HostCheck(checking = true)
)

/** The switcher in the top bar: for a host that answers, and one that doesn't. In the interactive preview it opens. */
@ThemePreviews
@Composable
private fun HostSwitcherPreview() {
    PreviewTheme(padding = 8.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HostSwitcher(PreviewHosts, "pixeldrain", PreviewChecks, onSelect = {}, onOpenHostSettings = {}, onManage = {}, onOpened = {}, onRefresh = {})
            HostSwitcher(PreviewHosts, "dav", PreviewChecks, onSelect = {}, onOpenHostSettings = {}, onManage = {}, onOpened = {}, onRefresh = {})
        }
    }
}

/** Its menu, open: each host with whether it answers and is signed in. */
@ThemePreviews
@Composable
private fun HostMenuPreview() {
    PreviewTheme(padding = 8.dp) {
        AppMenuPreview {
            HostMenuEntries(PreviewHosts, "nas", PreviewChecks, onSelect = {}, onOpenHostSettings = {}, onManage = {}, onRefresh = {})
        }
    }
}
