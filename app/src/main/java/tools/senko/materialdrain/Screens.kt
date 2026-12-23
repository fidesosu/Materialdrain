package tools.senko.materialdrain

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.vector.ImageVector
import tools.senko.materialdrain.provider.api.HostScreen
import tools.senko.materialdrain.provider.api.ScreenConfig
import tools.senko.materialdrain.ui.icons.symbols.Folder
import tools.senko.materialdrain.ui.icons.symbols.HardDrive
import tools.senko.materialdrain.ui.icons.symbols.Lists
import tools.senko.materialdrain.ui.icons.symbols.Settings
import tools.senko.materialdrain.ui.icons.symbols.Symbols
import tools.senko.materialdrain.ui.icons.symbols.Upload
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.filled.Cloud
import tools.senko.materialdrain.ui.icons.filled.CloudSync
import tools.senko.materialdrain.ui.icons.filled.Code
import tools.senko.materialdrain.ui.icons.filled.Description
import tools.senko.materialdrain.ui.icons.filled.Dns
import tools.senko.materialdrain.ui.icons.filled.Folder
import tools.senko.materialdrain.ui.icons.filled.FolderCopy
import tools.senko.materialdrain.ui.icons.filled.FolderShared
import tools.senko.materialdrain.ui.icons.filled.FolderZip
import tools.senko.materialdrain.ui.icons.filled.Image
import tools.senko.materialdrain.ui.icons.filled.Key
import tools.senko.materialdrain.ui.icons.filled.Movie
import tools.senko.materialdrain.ui.icons.filled.MusicNote
import tools.senko.materialdrain.ui.icons.filled.PhotoCamera
import tools.senko.materialdrain.ui.icons.filled.Storage
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable

/** The screens of the app. [icon] is null for the one that isn't reached from the navigation, a file's details. */
enum class Screen(@StringRes val titleRes: Int, private val iconOf: (() -> ImageVector)?) {
    Upload(R.string.upload_upload, { Symbols.Upload }),
    Files(R.string.settings_files, { Symbols.Folder }),
    Filesystem(R.string.files_filesystem, { Symbols.HardDrive }),
    FileDetail(R.string.screen_file_details, null),
    Lists(R.string.screen_lists, { Symbols.Lists }),
    Settings(R.string.browser_settings, { Symbols.Settings });

    // Looked up when asked for, so the enum doesn't build its icons when it's first touched
    val icon: ImageVector? get() = iconOf?.invoke()
}

/** The screen's name in the app's language. */
val Screen.title: String
    @Composable get() = stringResource(titleRes)

/** [HostScreen] is provider-api's own (it can't reference [Screen], which lives in the app module); this is the
 * one place the two are matched up. */
fun HostScreen.toScreen(): Screen = when (this) {
    HostScreen.UPLOAD -> Screen.Upload
    HostScreen.FILES -> Screen.Files
    HostScreen.LISTS -> Screen.Lists
    HostScreen.FILESYSTEM -> Screen.Filesystem
}

/**
 * One tab of the active host: a screen of [screen]'s kind, set up by its entry in the host's config ([config]; null for
 * the built-in Pixeldrain, which has none). A host can have several tabs of one kind (two Filesystem tabs with their own
 * roots), told apart by [id], see ScreenConfig.tabId.
 */
data class Tab(val screen: Screen, val config: ScreenConfig? = null) {
    val id: String get() = config?.tabId ?: screen.name.lowercase()

    /** Its own name from the config, or the screen's. */
    val title: String
        @Composable get() = config?.name?.takeIf { it.isNotBlank() } ?: screen.title

    /** Its own icon from the config (see [TabIcons]), or the screen's. */
    val icon: ImageVector get() = config?.icon?.let { TabIcons[it.trim().lowercase()] } ?: requireNotNull(screen.icon)
}

/** The icons a config can give a tab (ScreenConfig.icon), by name. */
val TabIcons: Map<String, ImageVector> by lazy {
    mapOf(
        "upload" to Symbols.Upload,
        "files" to Symbols.Folder,
        "folder" to Icons.Filled.Folder,
        "drive" to Symbols.HardDrive,
        "storage" to Icons.Filled.Storage,
        "server" to Icons.Filled.Dns,
        "cloud" to Icons.Filled.Cloud,
        "sync" to Icons.Filled.CloudSync,
        "list" to Symbols.Lists,
        "photo" to Icons.Filled.PhotoCamera,
        "image" to Icons.Filled.Image,
        "video" to Icons.Filled.Movie,
        "music" to Icons.Filled.MusicNote,
        "document" to Icons.Filled.Description,
        "code" to Icons.Filled.Code,
        "archive" to Icons.Filled.FolderZip,
        "backup" to Icons.Filled.FolderCopy,
        "shared" to Icons.Filled.FolderShared,
        "key" to Icons.Filled.Key
    )
}
