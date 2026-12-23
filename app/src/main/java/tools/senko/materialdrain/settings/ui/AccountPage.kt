package tools.senko.materialdrain.settings.ui

import tools.senko.materialdrain.ui.components.ButtonSpinner
import tools.senko.materialdrain.ui.theme.AppShapes
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.automirrored.filled.KeyboardArrowRight
import tools.senko.materialdrain.ui.icons.filled.AccountBalanceWallet
import tools.senko.materialdrain.ui.icons.filled.AccountCircle
import tools.senko.materialdrain.ui.icons.filled.Folder
import tools.senko.materialdrain.ui.icons.automirrored.filled.InsertDriveFile
import tools.senko.materialdrain.ui.icons.filled.Key
import tools.senko.materialdrain.ui.icons.filled.Refresh
import tools.senko.materialdrain.ui.icons.filled.Smartphone
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import tools.senko.materialdrain.ui.components.AppMenu
import tools.senko.materialdrain.ui.components.AppMenuDivider
import tools.senko.materialdrain.ui.components.AppMenuItem
import tools.senko.materialdrain.ui.icons.filled.Image
import tools.senko.materialdrain.ui.icons.filled.Crop
import tools.senko.materialdrain.ui.icons.filled.Delete
import tools.senko.materialdrain.ui.icons.filled.Edit
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tools.senko.materialdrain.auth.ApiKeySource
import tools.senko.materialdrain.provider.pixeldrain.internal.UserInfo
import tools.senko.materialdrain.ui.components.FadeText
import tools.senko.materialdrain.util.formatSize
import java.text.NumberFormat
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import androidx.compose.ui.res.pluralStringResource

/** Where pixeldrain lets the password, two-factor authentication, the e-mail addresses and deleting the account be changed. */
internal const val WEBSITE_SETTINGS_URL = "https://pixeldrain.com/user/settings"

/** Where pixeldrain lets the sessions and API keys be managed. */
internal const val WEBSITE_API_KEYS_URL = "https://pixeldrain.com/user/api_keys"

/**
 * The Account page. Logged out (and without an API key) it's the login; with one it's the account itself: who it is and
 * its plan at the top, then how much of its storage and transfer is used, its statistics, and a card for each part of it
 * that can be changed (profile, security, sharing, billing, the file viewer), with what was removed from it, how this
 * device is signed in and deleting it at the end.
 */
@Composable
fun SettingsEnvironment.AccountPage() {
    val state by accountViewModel.uiState.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(Unit) { accountViewModel.onPageShown() }
    // The checkout of an invoice opens in the browser
    LaunchedEffect(Unit) { accountViewModel.openLinks.collect { openLink(context, it) } }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        if (!state.hasKey) {
            SignedOutHero()
            AccountCard(title = stringResource(R.string.settings_log_in)) { Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { LoginSection() } }
            AccountCard(title = stringResource(R.string.settings_or_use_an_api_key)) { Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { ApiKeySection() } }
            return@Column
        }

        when (val user = state.user) {
            Loadable.Loading -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            is Loadable.Failed -> AccountCard(title = stringResource(R.string.settings_your_account)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(user.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = { accountViewModel.refresh() }) { Text(stringResource(R.string.media_try_again)) }
                }
            }
            is Loadable.Loaded -> {
                AccountHero(user.data, onRefresh = { accountViewModel.refresh() })
                if (!user.data.canUpload) {
                    WarningBanner(stringResource(R.string.settings_verify_an_e_mail_address))
                }
                UsageCard(user.data)
                StatisticsCard(state, accountViewModel)
                ProfileCard(user.data, state, accountViewModel)
                SecurityCard(user.data)
                SharingCard(user.data, state, accountViewModel)
                BillingCard(user.data, state, accountViewModel)
                if (user.data.subscription.fileViewerBranding) BrandingCard(user.data, state, accountViewModel)
                ActivityCard(state, accountViewModel)
            }
        }
        AccountCard(title = stringResource(R.string.settings_this_device)) { Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { DeviceSection() } }
        if (state.user is Loadable.Loaded) DangerCard()
    }
}

// ---- The top of the page ----

/** Logged out: what the page is for, over the login. */
@Composable
private fun SignedOutHero() {
    HeroSurface {
        Icon(Icons.Filled.AccountCircle, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(64.dp))
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.settings_your_pixeldrain_account), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.settings_log_in_to_see_storage),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
        )
    }
}

/** Who the account is: its picture, name and first e-mail address, with its plan and status as tags under them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccountHero(user: UserInfo, onRefresh: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val avatar = rememberAccountAvatar(user.id.ifBlank { user.username })
    // A little of the picture's colour, glowing out from behind it; the rest is the theme's
    val glowTarget = avatar.accent?.let { accentContainer(it, colors.primaryContainer, colors.primary) } ?: Color.Transparent
    val glow by animateColorAsState(glowTarget, label = "heroGlow")
    HeroSurface(glow = glow) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarButton(user, avatar)
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                SelectionContainer {
                    Text(user.username, style = MaterialTheme.typography.headlineSmall, color = colors.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                user.emailAddresses.firstOrNull()?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onPrimaryContainer.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.settings_refresh), tint = colors.onPrimaryContainer) }
        }
        Spacer(Modifier.height(12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            HeroTag(user.subscription.name.ifBlank { stringResource(R.string.settings_free) })
            HeroTag(if (user.otpEnabled) stringResource(R.string.settings_two_factor_on) else stringResource(R.string.settings_two_factor_off))
            if (user.emailAddressPending.isNotBlank()) HeroTag(stringResource(R.string.settings_e_mail_waiting_for_verification))
            if (user.isAdmin) HeroTag(stringResource(R.string.settings_admin))
        }
    }
}

/** How big the picture is in the header. */
private val AvatarSize = 64.dp

/**
 * The account's picture (which moves when it's a GIF or an animated WebP), or its initial without one. Tapped, it offers
 * to choose a picture from the device, to move the square of it that's shown, or to remove it; a picture which isn't
 * square is cropped first (see AvatarCropper). The picture is only kept on this device (see AccountAvatarStore).
 */
@Composable
private fun AvatarButton(user: UserInfo, avatar: AvatarState) {
    val colors = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(avatar.choose) }
    avatar.cropping?.let { AvatarCropper(it, onKeep = avatar.keep, onCancel = avatar.cancelCrop) }
    Box {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(AvatarSize)
                .clip(AvatarShape)
                .background(colors.primary)
                .clickable(onClickLabel = stringResource(R.string.settings_change_picture)) { menuOpen = true }
        ) {
            val picture = avatar.picture
            if (picture != null) {
                AvatarPictureView(picture, contentDescription = stringResource(R.string.settings_your_picture), modifier = Modifier.size(AvatarSize))
            } else {
                Text(user.username.firstOrNull()?.uppercase() ?: "?", style = MaterialTheme.typography.headlineMedium, color = colors.onPrimary)
            }
        }
        // A small pencil on its edge says it can be changed
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(22.dp)
                .clip(CircleShape)
                .background(colors.surface)
                .padding(2.dp)
                .clip(CircleShape)
                .background(colors.secondaryContainer)
        ) {
            Icon(Icons.Filled.Edit, contentDescription = null, tint = colors.onSecondaryContainer, modifier = Modifier.size(12.dp))
        }
        AppMenu(expanded = menuOpen, onDismiss = { menuOpen = false }) {
            Text(
                stringResource(R.string.settings_only_kept_on_this_device),
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            )
            AppMenuItem(
                text = stringResource(R.string.settings_choose_a_picture),
                leadingIcon = Icons.Filled.Image,
                onClick = {
                    menuOpen = false
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
            )
            if (avatar.picture != null) {
                AppMenuItem(text = stringResource(R.string.settings_adjust_crop), leadingIcon = Icons.Filled.Crop, onClick = { menuOpen = false; avatar.recrop() })
                AppMenuDivider()
                AppMenuItem(text = stringResource(R.string.settings_remove_picture), leadingIcon = Icons.Filled.Delete, destructive = true, onClick = { menuOpen = false; avatar.remove() })
            }
        }
    }
}

/**
 * The header's background: the theme's container colour, fading into the cards' colour towards the bottom end, with
 * [glow] (the picture's colour, or transparent) shining out from behind the picture at the top start.
 */
@Composable
private fun HeroSurface(glow: Color = Color.Transparent, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val base = Brush.linearGradient(listOf(colors.primaryContainer, lerp(colors.primaryContainer, colors.surfaceContainerHigh, 0.6f)))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.ExtraLarge)
            .background(base)
            .drawBehind {
                if (glow.alpha == 0f) return@drawBehind
                // Centred on the picture: the padding, then half the picture
                val centre = Offset((20.dp + AvatarSize / 2).toPx(), (20.dp + AvatarSize / 2).toPx())
                drawRect(Brush.radialGradient(listOf(glow, glow.copy(alpha = 0f)), center = centre, radius = size.width * 0.8f))
            }
            .padding(20.dp),
        content = content
    )
}

/** How big the picture is on the settings' account tile. */
private val TileAvatarSize = 48.dp

/**
 * The account at the top of the settings, which opens its page. A card like the other categories' tiles, but bigger and
 * with more in it: the picture, name and e-mail with the plan beside them, then how full the storage and this month's
 * transfer are, and the number of files and the credit. Logged out, it asks to log in. The account is loaded for it once
 * (see AccountViewModel.ensureLoaded), not each time the settings are opened.
 */
@Composable
internal fun SettingsEnvironment.AccountTile(onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val state by accountViewModel.uiState.collectAsState()
    LaunchedEffect(Unit) { accountViewModel.ensureLoaded() }
    val user = (state.user as? Loadable.Loaded)?.data?.takeIf { state.hasKey }
    val avatar = user?.let { rememberAccountAvatar(it.id.ifBlank { it.username }) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AccountCardShape)
            .background(colors.surfaceContainerLow)
            .clickable(onClickLabel = stringResource(R.string.settings_open_your_account), onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(TileAvatarSize).clip(AvatarShape).background(if (user != null) colors.primary else colors.primaryContainer)
            ) {
                val picture = avatar?.picture
                when {
                    picture != null -> AvatarPictureView(picture, contentDescription = null, modifier = Modifier.size(TileAvatarSize))
                    user != null -> Text(user.username.firstOrNull()?.uppercase() ?: "?", style = MaterialTheme.typography.titleLarge, color = colors.onPrimary)
                    else -> Icon(Icons.Filled.AccountCircle, contentDescription = null, tint = colors.onPrimaryContainer, modifier = Modifier.size(28.dp))
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                val title = when {
                    user != null -> user.username
                    state.hasKey -> stringResource(R.string.settings_your_account)
                    else -> stringResource(R.string.settings_log_in_to_pixeldrain)
                }
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val line = when {
                    user != null -> user.emailAddresses.firstOrNull() ?: stringResource(R.string.settings_no_e_mail_address)
                    state.user is Loadable.Failed -> stringResource(R.string.settings_couldn_t_load_the_account)
                    state.hasKey -> stringResource(R.string.settings_loading)
                    else -> stringResource(R.string.settings_to_see_your_storage_statistics)
                }
                Text(line, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (user != null) {
                Text(
                    user.subscription.name.ifBlank { stringResource(R.string.settings_free) },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSecondaryContainer,
                    maxLines = 1,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .clip(AppShapes.Small)
                        .background(colors.secondaryContainer)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.onSurfaceVariant)
        }
        if (user != null) {
            val plan = user.subscription
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                TileMeter(stringResource(R.string.browser_storage), user.storageSpaceUsed, plan.storageSpace, Modifier.weight(1f))
                // The account's own cap when it set one, else the plan's (as on the account's page)
                TileMeter(stringResource(R.string.settings_transfer), user.monthlyTransferUsed, user.monthlyTransferCap.takeIf { it > 0 } ?: plan.monthlyTransferCap, Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            val numbers = NumberFormat.getIntegerInstance()
            Text(
                pluralStringResource(R.plurals.settings_files_and_credit, user.fileCount.toInt(), numbers.format(user.fileCount), formatEuro(user.balanceMicroEur)),
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** A small meter of the account tile: what's used of [limit], or only the amount when there's no limit. */
@Composable
private fun TileMeter(label: String, used: Long, limit: Long, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(
                if (limit > 0) "${formatSize(used)} / ${formatSize(limit)}" else formatSize(used),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1
            )
        }
        Spacer(Modifier.height(4.dp))
        if (limit > 0) {
            val fraction = (used.toDouble() / limit).toFloat().coerceIn(0f, 1f)
            LinearProgressIndicator(
                progress = { fraction },
                color = if (fraction > 0.9f) colors.error else colors.primary,
                modifier = Modifier.fillMaxWidth().height(4.dp)
            )
        } else {
            // No limit: nothing to fill, a quiet line keeps the two alike
            HorizontalDivider(color = colors.outlineVariant, modifier = Modifier.padding(vertical = 1.5.dp))
        }
    }
}

@Composable
private fun HeroTag(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .clip(AppShapes.Small)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

// ---- Usage ----

/** How full the account is: its storage and this month's transfer as meters, and its counts as tiles. */
@Composable
private fun UsageCard(user: UserInfo) {
    val plan = user.subscription
    AccountCard(title = stringResource(R.string.settings_storage_and_transfer)) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            UsageMeter(stringResource(R.string.settings_files), user.storageSpaceUsed, plan.storageSpace)
            if (plan.filesystemAccess || user.filesystemStorageUsed > 0) {
                UsageMeter(stringResource(R.string.files_filesystem), user.filesystemStorageUsed, plan.filesystemStorageLimit)
            }
            // The account's own cap when it set one, else the plan's
            val cap = user.monthlyTransferCap.takeIf { it > 0 } ?: plan.monthlyTransferCap
            UsageMeter(stringResource(R.string.settings_transfer_this_month), user.monthlyTransferUsed, cap)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp)) {
            val numbers = NumberFormat.getIntegerInstance()
            CountTile(Icons.AutoMirrored.Filled.InsertDriveFile, numbers.format(user.fileCount), stringResource(R.string.settings_files))
            CountTile(Icons.Filled.Folder, numbers.format(user.filesystemNodeCount), stringResource(R.string.settings_in_filesystem))
            CountTile(Icons.Filled.AccountBalanceWallet, formatEuro(user.balanceMicroEur), stringResource(R.string.settings_credit))
        }
    }
}

/** What is used of a limit, as a bar; a [limit] of 0 or less is none, and only the amount is shown. */
@Composable
private fun UsageMeter(label: String, used: Long, limit: Long) {
    Column {
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(
                if (limit > 0) "${formatSize(used)} of ${formatSize(limit)}" else stringResource(R.string.settings_no_limit_2, formatSize(used)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(6.dp))
        if (limit > 0) {
            val fraction = (used.toDouble() / limit).toFloat().coerceIn(0f, 1f)
            LinearProgressIndicator(
                progress = { fraction },
                color = if (fraction > 0.9f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth().height(8.dp)
            )
        } else {
            // Without a limit there's nothing to fill: a quiet line keeps the rows alike
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun RowScope.CountTile(icon: ImageVector, value: String, label: String) {
    Column(
        modifier = Modifier
            .weight(1f)
            .clip(AppShapes.Large)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.height(6.dp))
        FadeText(value, style = MaterialTheme.typography.titleMedium)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---- This device ----

/** How this device is signed in: the login (with Log out) or an API key, the form to log in, and the API key field. */
@Composable
private fun SettingsEnvironment.DeviceSection() {
    val authState by authViewModel.uiState.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (authState.activeSource) {
            ApiKeySource.LOGIN -> {
                AccountRow(Icons.Filled.Smartphone, stringResource(R.string.settings_logged_in_as), authState.loggedInUser.orEmpty(), padded = false) {
                    OutlinedButton(onClick = { authViewModel.logout() }, enabled = !authState.isBusy) {
                        if (authState.isBusy) ButtonSpinner(18.dp) else Text(stringResource(R.string.settings_log_out))
                    }
                }
                ApiKeySection(showMessages = true)
            }
            ApiKeySource.MANUAL -> {
                AccountRow(Icons.Filled.Key, stringResource(R.string.settings_signed_in_with), stringResource(R.string.settings_an_api_key), padded = false)
                // The login form under it shows the messages
                ApiKeySection()
                Text(stringResource(R.string.settings_or_log_in), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
                LoginSection()
            }
            // Logged out, the login and the API key have cards of their own (see AccountPage)
            ApiKeySource.NONE -> Text(stringResource(R.string.settings_not_signed_in), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
