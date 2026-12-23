package tools.senko.materialdrain.settings

import tools.senko.materialdrain.update.UpdateWorker
import tools.senko.materialdrain.ui.VibrationStrength
import android.content.Context
import android.content.SharedPreferences
import tools.senko.materialdrain.documents.HostDocumentsProvider
import androidx.biometric.BiometricManager
import tools.senko.materialdrain.auth.LOCK_AUTHENTICATORS
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import androidx.core.content.edit
import tools.senko.materialdrain.Screen
import tools.senko.materialdrain.files.SortableField
import tools.senko.materialdrain.provider.api.FileList
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.ui.theme.DEFAULT_THEME_COLOR
import tools.senko.materialdrain.ui.theme.ThemeMode
import tools.senko.materialdrain.ui.theme.ThemeSettings
import tools.senko.materialdrain.R

/** The settings, and nothing else: this file is part of Android's backups (see res/xml/backup_rules.xml). */
private const val PREFS_NAME = "app_settings"

/**
 * What the app remembers of this device (the last screen, the open file, the update checks), which isn't backed up. The
 * settings were in it too before they had a file of their own, see [AppSettings.moved]; SessionManager looks in it for an
 * API key of the versions before 1.5.0.
 */
private const val STATE_PREFS_NAME = "pixeldrain_prefs"
private const val THEME_MODE_PREF = "theme_mode"
private const val WALLPAPER_COLORS_PREF = "theme_wallpaper_colors"
private const val THEME_COLOR_PREF = "theme_color"
private const val BLACK_BACKGROUND_PREF = "theme_black_background"
private const val LAST_SCREEN_PREF = "last_screen"
private const val LAST_TAB_PREF = "last_tab"
private const val FILESYSTEM_PATH_PREFIX = "filesystem_path_"
private const val VIEW_LOOK_PREFIX = "view_look_"
private const val OPENED_LIST_ID_PREF = "opened_list_id"
private const val OPENED_LIST_TITLE_PREF = "opened_list_title"
private const val OPENED_LIST_COUNT_PREF = "opened_list_count"
private const val OPENED_LIST_CAN_EDIT_PREF = "opened_list_can_edit"
private const val OPENED_LIST_HOST_PREF = "opened_list_host"
private const val OPENED_FILE_ID_PREF = "opened_file_id"
private const val OPENED_FILE_PATH_PREF = "opened_file_path"
private const val OPENED_FILE_HOST_PREF = "opened_file_host"
private const val ASKED_NOTIFICATION_PERMISSION_PREF = "asked_notification_permission"
private const val START_SCREEN_PREF = "start_screen"
private const val LEFT_AT_PREF = "left_at"
private const val DEFAULT_SPEED_PREF = "default_speed"
private const val SKIPPED_UPDATE_CODE_PREF = "skipped_update_code"
private const val LAST_UPDATE_CHECK_PREF = "last_update_check"
private const val NOTIFIED_UPDATE_CODE_PREF = "notified_update_code"
private const val LAST_SEEN_COMMIT_TIME_PREF = "last_seen_commit_time"
private const val BIOMETRIC_LOCK_PREF = "biometric_lock"
private const val BLOCK_SCREENSHOTS_PREF = "block_screenshots"

/** Puts [value] as what it is: a preference keeps its type, and reading it as another one fails. */
private fun SharedPreferences.Editor.putAny(key: String, value: Any) {
    when (value) {
        is Boolean -> putBoolean(key, value)
        is Int -> putInt(key, value)
        is Long -> putLong(key, value)
        is Float -> putFloat(key, value)
        is String -> putString(key, value)
    }
}

/** The choices for [AppSettings.searchResultLimit]; 0 is no limit. */
val SEARCH_RESULT_LIMITS = listOf(0, 200, 50, 20)

/**
 * The screens the app can open on (see [AppSettings.startScreen]), besides the one it was last on: Upload last, as only
 * a host with nothing else to upload to has it (see rememberHostTabs).
 */
val START_SCREENS = listOf(Screen.Files, Screen.Lists, Screen.Filesystem, Screen.Upload)

/** The choices for [AppSettings.freshStartAfterMinutes]; 0 never starts fresh. */
val FRESH_START_AFTERS = listOf(0, 15, 60, 240, 1440)

/** The choices for [AppSettings.seekStepSeconds]. */
val SEEK_STEPS = listOf(5, 10, 15, 30)

/** The choices for [AppSettings.lockTimeoutSeconds]; 0 asks every time the app comes back. */
val LOCK_TIMEOUTS = listOf(0, 30, 60, 300)

/** Pixeldrain keeps the paths of the files of a filesystem in this file, it is re-created when removed. */
const val SEARCH_INDEX_FILE_NAME = ".search_index.gz"

/** Said when the search index is deleted (a string resource). */
val SEARCH_INDEX_DELETE_WARNING = R.string.app_pixeldrain_uses_this_file_for_your

fun StorageNode.isSearchIndex(): Boolean = !isDirectory && name == SEARCH_INDEX_FILE_NAME

/**
 * How a file list is laid out: rows, a grid of big pictures, or Smart, either one picked by what's in it (the grid for
 * pictures and videos, see BrowserScreen's smartLayoutIsGrid). Whether rows are compact is chosen apart, whichever.
 */
enum class ListLayout { LIST, GRID, SMART }

/**
 * A folder's (or a screen's, or an open list's) own look, chosen in the View page of the ⋮ menu at the top: what it sets
 * is used there over the Look and feel's defaults ([AppSettings.gridView], [AppSettings.compactRows]); null keeps the
 * default. A Filesystem folder's look can be for its [subfolders] too, all the way down: the ones without a look of their
 * own have the nearest such folder's above them (see BrowserScreen's inheritedPath).
 */
data class ViewLook(val layout: ListLayout? = null, val compact: Boolean? = null, val subfolders: Boolean = false) {
    val isEmpty: Boolean get() = layout == null && compact == null

    /** As it's kept in the preferences: the layout's name (or -), then 1, 0 or - for compact, then r if for [subfolders]. */
    fun encode(): String = "${layout?.name ?: "-"};${compact?.let { if (it) "1" else "0" } ?: "-"}" + if (subfolders) ";r" else ""

    companion object {
        fun decode(text: String): ViewLook {
            val (layout, compact, subfolders) = (text.split(';') + listOf("-", "-", "-")).take(3)
            return ViewLook(
                layout = ListLayout.entries.firstOrNull { it.name == layout },
                compact = when (compact) { "1" -> true; "0" -> false; else -> null },
                subfolders = subfolders == "r"
            )
        }
    }
}

/** The list open on the Lists screen when the app was closed, with the host it belongs to. */
data class SavedOpenedList(val hostId: String, val list: FileList)

/** The file open in the details when the app was closed, with the host it belongs to. Only files with an id are kept. */
data class SavedOpenedFile(val hostId: String, val id: String, val path: String)

class AppSettings(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val state = appContext.getSharedPreferences(STATE_PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * A setting as a backup sees it: [read] gives the value a backup has for it, or null when it isn't one the setting
     * can have (a backup file can hold anything); [reload] shows the stored value again.
     */
    private class Stored(val read: (JsonPrimitive) -> Any?, val reload: () -> Unit)

    /** Every setting by its key, filled in as they're made below: what a backup saves and what a restore may set. */
    private val stored = LinkedHashMap<String, Stored>()

    /** The settings found in the file they shared with this device's state, see [moved]. */
    private val movedKeys = mutableListOf<String>()

    /** Takes the setting [key] over from the old file, once; one that's in the new file already stays as it is. */
    private fun moved(key: String) {
        val value = state.all[key] ?: return
        movedKeys += key
        if (!prefs.contains(key)) prefs.edit { putAny(key, value) }
    }

    /** Makes [key] known to the backups, and takes it over from the old file. Called before the setting is first read. */
    private fun register(key: String, read: (JsonPrimitive) -> Any?, reload: () -> Unit) {
        moved(key)
        stored[key] = Stored(read, reload)
    }

    /** Hides the search index file from the filesystem, on by default. */
    val hideSearchIndex = booleanSetting("hide_search_index", true)

    /** The user's own choice to reduce animations, see [systemAnimationsDisabled] for the system's. */
    val reduceAnimations = booleanSetting("reduce_animations", false)

    /** Shows the thumbnail of a file, blurred, behind its preview. On by default. */
    val blurredBackdrop = booleanSetting("blurred_backdrop", true)

    init {
        val reload = ::reloadTheme
        register(THEME_MODE_PREF, enumNames<ThemeMode>(), reload)
        register(WALLPAPER_COLORS_PREF, { it.asBoolean() }, reload)
        register(THEME_COLOR_PREF, { it.asInt() }, reload)
        register(BLACK_BACKGROUND_PREF, { it.asBoolean() }, reload)
    }

    private fun reloadTheme() {
        _theme.value = readTheme()
    }

    private fun readTheme() = ThemeSettings(
        mode = enumPref(THEME_MODE_PREF, ThemeMode.SYSTEM),
        wallpaperColors = prefs.getBoolean(WALLPAPER_COLORS_PREF, true),
        color = prefs.getInt(THEME_COLOR_PREF, DEFAULT_THEME_COLOR),
        blackBackground = prefs.getBoolean(BLACK_BACKGROUND_PREF, false)
    )

    private val _theme: MutableStateFlow<ThemeSettings> = MutableStateFlow(readTheme())
    /** How the app is coloured: light or dark, from the wallpaper or a chosen colour, black or not (Look and feel). */
    val theme: StateFlow<ThemeSettings> = _theme.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit { putString(THEME_MODE_PREF, mode.name) }
        _theme.value = _theme.value.copy(mode = mode)
    }

    fun setWallpaperColors(enabled: Boolean) {
        prefs.edit { putBoolean(WALLPAPER_COLORS_PREF, enabled) }
        _theme.value = _theme.value.copy(wallpaperColors = enabled)
    }

    fun setThemeColor(color: Int) {
        prefs.edit { putInt(THEME_COLOR_PREF, color) }
        _theme.value = _theme.value.copy(color = color)
    }

    fun setBlackBackground(enabled: Boolean) {
        prefs.edit { putBoolean(BLACK_BACKGROUND_PREF, enabled) }
        _theme.value = _theme.value.copy(blackBackground = enabled)
    }

    /** A swipe sideways across a tab goes to the tab beside it. Off by default. */
    val swipeBetweenTabs = booleanSetting("swipe_between_tabs", false)

    /**
     * Uploads several files in the order they were last changed on the device, oldest first, one after another, so they
     * reach the host (and get their upload dates) in that order. Off by default: then several go at once, which is
     * faster.
     */
    val uploadInModifiedOrder = booleanSetting("upload_in_modified_order", false)

    /** The Download button in a file's details asks to be tapped again before it starts; off, one tap starts it. */
    val confirmDownloadTap = booleanSetting("confirm_download_tap", true)

    /** Whether videos start over when they end. One choice for all videos, set with the loop button of the player. */
    val loopVideos = booleanSetting("loop_videos", false)

    /**
     * Swipes between the tabs, with only the thin tab strip at the bottom (see TabStrip), instead of the bottom bar (Look
     * and feel, Navigation). Off by default.
     */
    val gestureNavigation = booleanSetting("gesture_navigation", false)

    /** The field every sortable file list in the app is sorted by (Files, Filesystem, and an opened list's files share
     * one order, like a standing preference rather than something tied to one screen). Kept across restarts. */
    val sortField = enumSetting("files_sort_field", SortableField.NAME)

    /** The direction of [sortField], kept across restarts. */
    val sortAscending = booleanSetting("files_sort_ascending", true)

    fun toggleSortDirection() = sortAscending.set(!sortAscending.value)

    /** Choosing the field already sorted on flips its direction; choosing another field starts it ascending. */
    fun changeSortOrder(field: SortableField) {
        if (field == sortField.value) toggleSortDirection() else { sortField.set(field); sortAscending.set(true) }
    }

    /** Folders come before files in the filesystem, whatever the list is sorted by. On by default. */
    val foldersFirst = booleanSetting("folders_first", true)

    // ---- Look and feel ----

    /** Every tab of the bottom bar has its name under its icon; off, only the chosen one has. */
    val barLabels = booleanSetting("bar_labels", true)

    /**
     * The rows of the file lists are lower, with smaller pictures, so more of them fit. Off by default. Only the default:
     * a folder with its own look (see [viewLooks]) keeps that.
     */
    val compactRows = booleanSetting("compact_rows", false)

    /** The file lists are a grid of big pictures instead of rows. Off by default. Only the default, as [compactRows]. */
    val gridView = booleanSetting("grid_view", false)

    init {
        state.all.keys.filter { it.startsWith(VIEW_LOOK_PREFIX) }.forEach(::moved)
    }

    private fun readViewLooks() = prefs.all.mapNotNull { (key, value) ->
        if (key.startsWith(VIEW_LOOK_PREFIX) && value is String) key.removePrefix(VIEW_LOOK_PREFIX) to ViewLook.decode(value) else null
    }.toMap()

    private val viewLooksState = MutableStateFlow(readViewLooks())
    /**
     * The folders' and screens' own looks (see [ViewLook]), by the key of what they're the look of: the host, the tab and
     * the folder or list (see BrowserScreen's viewKey).
     */
    val viewLooks: StateFlow<Map<String, ViewLook>> = viewLooksState.asStateFlow()

    /** Gives what [key] stands for its own [look]; null (or one that sets nothing) goes back to the defaults. */
    fun setViewLook(key: String, look: ViewLook?) {
        val kept = look?.takeUnless { it.isEmpty }
        prefs.edit { if (kept == null) remove(VIEW_LOOK_PREFIX + key) else putString(VIEW_LOOK_PREFIX + key, kept.encode()) }
        viewLooksState.value = if (kept == null) viewLooksState.value - key else viewLooksState.value + (key to kept)
    }

    /** The file lists say how long ago a file changed ("3 days ago"); off, the date and time itself. */
    val relativeDates = booleanSetting("relative_dates", true)

    // ---- Navigation ----

    /** A swipe sideways across a file's details goes to the file beside it in the list it was opened from. Off by default. */
    val swipeBetweenFiles = booleanSetting("swipe_between_files", false)

    /** The screen the app opens on, null for the one it was last on (the default). One of [START_SCREENS]. */
    val startScreen: Setting<Screen?> = setting(
        START_SCREEN_PREF,
        backup = { value -> value.contentOrNull?.takeIf { name -> START_SCREENS.any { it.name == name } } },
        read = { prefs.getString(START_SCREEN_PREF, null)?.let { name -> START_SCREENS.firstOrNull { it.name == name } } }
    ) { screen -> prefs.edit { if (screen == null) remove(START_SCREEN_PREF) else putString(START_SCREEN_PREF, screen.name) } }

    /**
     * After how many minutes away the app starts fresh (see AwayReset): the folders, the open list and details, the
     * scroll go back to the start, and the screen to the one [startScreen] opens on. One of [FRESH_START_AFTERS], 0 for never.
     */
    val freshStartAfterMinutes = intSetting("fresh_start_after_minutes", 60, FRESH_START_AFTERS)

    /** When the app last went to the background, in milliseconds since 1970; 0 for never. Kept across restarts. */
    var leftAt: Long
        get() = state.getLong(LEFT_AT_PREF, 0L)
        set(value) = state.edit { putLong(LEFT_AT_PREF, value) }

    private val freshStartAtState = MutableStateFlow(0L)
    /**
     * When the app last started fresh in this process (see AwayReset), 0 for not yet. The screens and ViewModels which
     * keep where the user was follow it and go back to the start.
     */
    val freshStartAt: StateFlow<Long> = freshStartAtState.asStateFlow()

    /**
     * Forgets where the user was inside the screens: the open list, the open file details and the folder of every
     * Filesystem tab, so they open at the start; then tells [freshStartAt] the time [now].
     */
    fun startFresh(now: Long) {
        state.edit {
            state.all.keys.filter { it.startsWith(FILESYSTEM_PATH_PREFIX) }.forEach { remove(it) }
        }
        openedList = null
        openedFile = null
        freshStartAtState.value = now
    }

    /** Back at the top of the app asks to be pressed again before it closes the app. On by default. */
    val confirmExit = booleanSetting("confirm_exit", true)

    // ---- Media ----

    /** A video starts playing as soon as the player opens; off, it waits for play. On by default. */
    val autoplay = booleanSetting("autoplay", true)

    /** A video opened again goes on from where it was left (see VideoPositions). On by default. */
    val resumeVideos = booleanSetting("resume_videos", true)

    /** How far the skip buttons and a double tap go, in seconds: one of [SEEK_STEPS]. */
    val seekStepSeconds = intSetting("seek_step_seconds", 10, SEEK_STEPS)

    /** The speed videos and songs start at, 1 for their own. */
    val defaultSpeed = setting(
        DEFAULT_SPEED_PREF,
        backup = { value -> value.takeUnless { it.isString }?.floatOrNull?.takeIf { it in 0.25f..4f } },
        read = { prefs.getFloat(DEFAULT_SPEED_PREF, 1f) }
    ) { speed -> prefs.edit { putFloat(DEFAULT_SPEED_PREF, speed) } }

    /** In the video player, a swipe up or down on the left changes the brightness, on the right the volume. Off by default. */
    val playerGestures = booleanSetting("player_gestures", false)

    /**
     * A song goes on playing after its details are left and the app is closed, with its controls in the notification and
     * on the lock screen (see PlaybackService). Off by default: it stops with its details, as it always did.
     */
    val backgroundAudio = booleanSetting("background_audio", false)

    /** The miniplayer of a background song takes the colour of its cover, fading into its own. Off by default. */
    val tintPlayer = booleanSetting("tint_player", false)

    /**
     * The song player opened from the miniplayer is a card about a third of the screen high, which the miniplayer grows
     * into, instead of the whole screen. Off by default.
     */
    val compactPlayer = booleanSetting("compact_player", false)

    /** Swiping the miniplayer down offers an Undo on the snackbar, which puts the song and its queue back. Off by default. */
    val undoCloseSong = booleanSetting("undo_close_song", false)

    // ---- Vibration ----

    /** The app's vibrations (see AppHaptics), where each of the ones below is on. On by default. */
    val vibration = booleanSetting("vibration", true)

    /** How strong the vibrations are. Light by default. */
    val vibrationStrength = enumSetting("vibration_strength", VibrationStrength.LIGHT)

    /** The miniplayer's swipes vibrate when letting go would open, skip or close, and again when the finger goes back. */
    val vibratePlayer = booleanSetting("vibrate_player", true)

    /** With swipe navigation, a swipe going to another tab vibrates lightly (see TabStrip). */
    val vibrateNavSwipe = booleanSetting("vibrate_nav_swipe", true)

    // ---- Files and transfers ----

    /** When an upload is done, the links of the uploaded files are copied (for hosts which have links). Off by default. */
    val copyLinkAfterUpload = booleanSetting("copy_link_after_upload", false)

    /** A file downloaded on its own (not one of several) is opened when it's done. Off by default. */
    val openAfterDownload = booleanSetting("open_after_download", false)

    /** Downloads go into a folder of their own, Download/Materialdrain, instead of Download itself. Off by default. */
    val downloadSubfolder = booleanSetting("download_subfolder", false)

    private val documentsProviderSetting = booleanSetting("documents_provider", false)
    /**
     * The hosts which have folders show in the system's file picker (see HostDocumentsProvider), so other apps can open
     * their files. Off by default, and never while the fingerprint lock is on: the picker doesn't ask for it.
     */
    val documentsProvider: StateFlow<Boolean> = documentsProviderSetting

    fun setDocumentsProvider(enabled: Boolean) {
        documentsProviderSetting.set(enabled)
        HostDocumentsProvider.notifyRootsChanged(appContext)
    }

    // ---- Privacy and security ----

    /**
     * Screenshots and screen recordings of the app come out black, and the recent apps show it blank (FLAG_SECURE). That
     * keeps adb's screencap out too. Off by default.
     */
    val blockScreenshots = booleanSetting(BLOCK_SCREENSHOTS_PREF, false)

    /** How long the app may be away before the lock asks again, in seconds: one of [LOCK_TIMEOUTS], 0 for every time. */
    val lockTimeoutSeconds = intSetting("lock_timeout_seconds", 30, LOCK_TIMEOUTS)

    private val biometricLockSetting = booleanSetting(BIOMETRIC_LOCK_PREF, false)
    /** Asks for the fingerprint, face or screen lock when the app is opened again, see AppLock. Off by default. */
    val biometricLock: StateFlow<Boolean> = biometricLockSetting

    fun setBiometricLock(enabled: Boolean) {
        biometricLockSetting.set(enabled)
        // The file picker shows no hosts while the app is locked
        HostDocumentsProvider.notifyRootsChanged(appContext)
    }

    /** What the lock can ask for on this device: BIOMETRIC_SUCCESS, or why not (see BiometricManager.canAuthenticate). */
    fun biometricLockStatus(): Int = BiometricManager.from(appContext).canAuthenticate(LOCK_AUTHENTICATORS)

    /** Whether this device has a fingerprint, face or screen lock to ask for. */
    fun biometricLockAvailable(): Boolean = biometricLockStatus() == BiometricManager.BIOMETRIC_SUCCESS

    /**
     * How many matches a search shows at most, 0 for all of them (the default). For slower devices: a search through a big
     * folder tree can match thousands of files, and only the cards on screen are drawn, but each match still costs a little.
     */
    val searchResultLimit = intSetting("search_result_limit", 0, SEARCH_RESULT_LIMITS)

    // ---- Global Search (see GlobalSearch) ----
    // Its two steps build on each other: every host means every page of it, as one page of each host would be odd. The
    // setters keep to that, and keep one of them on while Global Search is, so it's never on without doing anything

    private val globalSearchSetting = booleanSetting("global_search", false)
    /** The search offers to look everywhere, not only through the page that's open. Off by default. */
    val globalSearch: StateFlow<Boolean> = globalSearchSetting

    fun setGlobalSearch(enabled: Boolean) {
        if (enabled && !searchAllPagesSetting.value) searchAllPagesSetting.set(true)
        globalSearchSetting.set(enabled)
    }

    private val searchAllPagesSetting = booleanSetting("search_all_pages", true)
    /** Everywhere is every tab of the host: its files, its lists and its folders. */
    val searchAllPages: StateFlow<Boolean> = searchAllPagesSetting

    /** Turned off, there's nothing left to search everywhere in: every host and Global Search itself go off with it. */
    fun setSearchAllPages(enabled: Boolean) {
        searchAllPagesSetting.set(enabled)
        if (!enabled) {
            searchAllHostsSetting.set(false)
            globalSearchSetting.set(false)
        }
    }

    private val searchAllHostsSetting = booleanSetting("search_all_hosts", false)
    /** Everywhere is every host, not only the active one. Off by default. */
    val searchAllHosts: StateFlow<Boolean> = searchAllHostsSetting

    fun setSearchAllHosts(enabled: Boolean) {
        if (enabled) searchAllPagesSetting.set(true)
        searchAllHostsSetting.set(enabled)
    }

    /** Which of the two the search was last set to: everywhere, or only the page that's open. */
    val searchEverywhere = booleanSetting("search_everywhere", true)

    /** Whether long lines of a text preview wrap onto the next line, or scroll sideways. On by default. */
    val textWrap = booleanSetting("text_wrap", true)

    // ---- Data saver (see DataSaver, which works out when it applies) ----

    /** What the app would load by itself is only loaded when asked for. Off by default. */
    val dataSaver = booleanSetting("data_saver", false)

    /** The data saver only applies on mobile data (a metered network), not on Wi-Fi. Off by default: it always applies. */
    val dataSaverMobileOnly = booleanSetting("data_saver_mobile_only", false)

    /** With the data saver, the thumbnails in the lists wait to be asked for. */
    val holdThumbnails = booleanSetting("data_saver_hold_thumbnails", true)

    /** With the data saver, a file's preview (picture, video, song, text, PDF, archive) waits to be asked for. */
    val holdPreviews = booleanSetting("data_saver_hold_previews", true)

    /** With the data saver, the configs aren't checked for updates when the app starts, only from the hosts' page. */
    val holdConfigUpdates = booleanSetting("data_saver_hold_config_updates", true)

    /** With the data saver, the hosts aren't checked in the background, only from the host switcher's refresh. */
    val holdHostChecks = booleanSetting("data_saver_hold_host_checks", true)

    /**
     * The folder last open on a Filesystem tab, null when none is saved. [tabKey] is the host's id for its usual tab, and
     * the host's and the tab's for one of several (see FilesystemViewModel.bind), so each tab opens where it was left.
     */
    fun filesystemPath(tabKey: String): String? = state.getString(FILESYSTEM_PATH_PREFIX + tabKey, null)

    fun setFilesystemPath(tabKey: String, path: String) = state.edit { putString(FILESYSTEM_PATH_PREFIX + tabKey, path) }

    /** The list open on the Lists screen, kept across restarts. Set to null when the list is closed. */
    var openedList: SavedOpenedList?
        get() {
            val id = state.getString(OPENED_LIST_ID_PREF, null) ?: return null
            val host = state.getString(OPENED_LIST_HOST_PREF, null) ?: return null
            val list = FileList(
                id = id,
                title = state.getString(OPENED_LIST_TITLE_PREF, null).orEmpty(),
                fileCount = state.getInt(OPENED_LIST_COUNT_PREF, 0),
                canEdit = state.getBoolean(OPENED_LIST_CAN_EDIT_PREF, false)
            )
            return SavedOpenedList(host, list)
        }
        set(value) = state.edit {
            if (value == null) {
                remove(OPENED_LIST_ID_PREF)
                remove(OPENED_LIST_HOST_PREF)
            } else {
                putString(OPENED_LIST_ID_PREF, value.list.id)
                putString(OPENED_LIST_HOST_PREF, value.hostId)
                putString(OPENED_LIST_TITLE_PREF, value.list.title)
                putInt(OPENED_LIST_COUNT_PREF, value.list.fileCount)
                putBoolean(OPENED_LIST_CAN_EDIT_PREF, value.list.canEdit)
            }
        }

    /** The file open in the details, kept across restarts. Set to null when the details are closed. */
    var openedFile: SavedOpenedFile?
        get() {
            val id = state.getString(OPENED_FILE_ID_PREF, null) ?: return null
            val host = state.getString(OPENED_FILE_HOST_PREF, null) ?: return null
            return SavedOpenedFile(host, id, state.getString(OPENED_FILE_PATH_PREF, null).orEmpty())
        }
        set(value) = state.edit {
            if (value == null) {
                remove(OPENED_FILE_ID_PREF)
                remove(OPENED_FILE_HOST_PREF)
                remove(OPENED_FILE_PATH_PREF)
            } else {
                putString(OPENED_FILE_ID_PREF, value.id)
                putString(OPENED_FILE_HOST_PREF, value.hostId)
                putString(OPENED_FILE_PATH_PREF, value.path)
            }
        }

    /** The screen the app was last on, so it opens there again. Kept across restarts. */
    var lastScreen: Screen
        get() = state.getString(LAST_SCREEN_PREF, null)?.let { name -> enumValues<Screen>().firstOrNull { it.name == name } } ?: Screen.Files
        set(value) = state.edit { putString(LAST_SCREEN_PREF, value.name) }

    /** The tab the app was last on (see ScreenConfig.tabId), for a host with several tabs of one kind; null for none yet. */
    var lastTabId: String?
        get() = state.getString(LAST_TAB_PREF, null)
        set(value) = state.edit { if (value == null) remove(LAST_TAB_PREF) else putString(LAST_TAB_PREF, value) }

    // ---- Updates (see AppUpdates) ----

    /** Looks for a newer version when the app opens (at most every few hours), and offers it. On by default. */
    val checkUpdatesOnOpening = booleanSetting("check_updates_on_opening", true)

    // A development build looks for the next ones from the start: whoever installed one wants them
    /** The development builds count as updates too, not only the stable releases. */
    val includeDevUpdates = booleanSetting(
        "include_dev_updates",
        runCatching { appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName }.getOrNull()?.contains("-dev.") == true
    )

    /** The versionCode of the update the user chose to skip: the check on opening doesn't offer it again. */
    var skippedUpdateCode: Long
        get() = state.getLong(SKIPPED_UPDATE_CODE_PREF, 0L)
        set(value) = state.edit { putLong(SKIPPED_UPDATE_CODE_PREF, value) }

    private val checkUpdatesInBackgroundSetting = booleanSetting("check_updates_in_background", false)
    /** Looks for a newer version once a day in the background too, with a notification when one is out. Off by default. */
    val checkUpdatesInBackground: StateFlow<Boolean> = checkUpdatesInBackgroundSetting

    fun setCheckUpdatesInBackground(enabled: Boolean) {
        checkUpdatesInBackgroundSetting.set(enabled)
        UpdateWorker.schedule(appContext, enabled)
    }

    /** The versionCode of the update the background check last told about: each version gets one notification. */
    var notifiedUpdateCode: Long
        get() = state.getLong(NOTIFIED_UPDATE_CODE_PREF, 0L)
        set(value) = state.edit { putLong(NOTIFIED_UPDATE_CODE_PREF, value) }

    /** After an update, the app shows what it brought the first time it opens. On by default. */
    val showWhatsNew = booleanSetting("show_whats_new", true)

    /** The commit time (BuildConfig.COMMIT_TIME) of the build which opened last: what an update's changes are newer than. */
    var lastSeenCommitTime: Long
        get() = state.getLong(LAST_SEEN_COMMIT_TIME_PREF, 0L)
        set(value) = state.edit { putLong(LAST_SEEN_COMMIT_TIME_PREF, value) }

    /** When the app last looked for updates, in milliseconds since 1970. */
    var lastUpdateCheck: Long
        get() = state.getLong(LAST_UPDATE_CHECK_PREF, 0L)
        set(value) = state.edit { putLong(LAST_UPDATE_CHECK_PREF, value) }

    /** Whether the app has asked for the notification permission (Android 13+) already: it asks only once. */
    var askedNotificationPermission: Boolean
        get() = state.getBoolean(ASKED_NOTIFICATION_PERMISSION_PREF, false)
        set(value) = state.edit { putBoolean(ASKED_NOTIFICATION_PERMISSION_PREF, value) }

    private inline fun <reified T : Enum<T>> enumPref(key: String, default: T): T =
        prefs.getString(key, null)?.let { name -> enumValues<T>().firstOrNull { it.name == name } } ?: default

    /**
     * The setting stored under [key], with [read] and [store] for its value here and [backup] for its value in a backup
     * (as it's put in the preferences, null when it isn't valid).
     */
    private fun <T> setting(key: String, backup: (JsonPrimitive) -> Any?, read: () -> T, store: (T) -> Unit): Setting<T> {
        lateinit var setting: Setting<T>
        register(key, backup) { setting.show(read()) }
        setting = Setting(read(), store)
        return setting
    }

    private fun booleanSetting(key: String, default: Boolean) =
        setting(key, { it.asBoolean() }, { prefs.getBoolean(key, default) }) { value -> prefs.edit { putBoolean(key, value) } }

    private fun intSetting(key: String, default: Int, choices: List<Int>) =
        setting(key, { value -> value.asInt()?.takeIf { it in choices } }, { prefs.getInt(key, default) }) { value -> prefs.edit { putInt(key, value) } }

    private inline fun <reified T : Enum<T>> enumSetting(key: String, default: T) =
        setting(key, enumNames<T>(), { enumPref(key, default) }) { value -> prefs.edit { putString(key, value.name) } }

    private inline fun <reified T : Enum<T>> enumNames(): (JsonPrimitive) -> Any? =
        { value -> value.contentOrNull?.takeIf { name -> enumValues<T>().any { it.name == name } } }

    private fun JsonPrimitive.asBoolean(): Boolean? = if (isString) null else booleanOrNull
    private fun JsonPrimitive.asInt(): Int? = if (isString) null else intOrNull

    // ---- Backups (see backup/BackupStore) ----

    init {
        // The settings the old file still had are in the new one: only once they're on disk there, they go from the old
        if (movedKeys.isNotEmpty() && prefs.edit().commit()) state.edit { movedKeys.forEach { remove(it) } }
    }

    /** The settings the user changed, and the folders' own looks, by their keys. Nothing of this device's state. */
    fun export(): Map<String, JsonPrimitive> = prefs.all.mapNotNull { (key, value) ->
        if (key !in stored && !key.startsWith(VIEW_LOOK_PREFIX)) return@mapNotNull null
        when (value) {
            is Boolean -> key to JsonPrimitive(value)
            is Number -> key to JsonPrimitive(value)
            is String -> key to JsonPrimitive(value)
            else -> null
        }
    }.toMap()

    /** What of [values], from a backup, are settings this version has, with a value they can have. */
    private fun valid(values: Map<String, JsonPrimitive>): Map<String, Any> = values.mapNotNull { (key, value) ->
        val read = if (key.startsWith(VIEW_LOOK_PREFIX)) value.contentOrNull?.let { ViewLook.decode(it).takeUnless { look -> look.isEmpty }?.encode() }
        else stored[key]?.read?.invoke(value)
        read?.let { key to it }
    }.toMap()

    /**
     * Replaces the settings with those of a backup ([values], see [export]), shown at once. One the backup doesn't have
     * goes back to its default. The app lock is only turned on where this device has something to unlock it with, and
     * neither the lock nor the blocking of screenshots is turned off by a backup.
     */
    fun restore(values: Map<String, JsonPrimitive>) {
        val restored = valid(values).toMutableMap()
        val lock = biometricLock.value || (restored[BIOMETRIC_LOCK_PREF] == true && biometricLockAvailable())
        if (lock) restored[BIOMETRIC_LOCK_PREF] = true else restored.remove(BIOMETRIC_LOCK_PREF)
        if (blockScreenshots.value) restored[BLOCK_SCREENSHOTS_PREF] = true
        prefs.edit {
            prefs.all.keys.forEach { if (it in stored || it.startsWith(VIEW_LOOK_PREFIX)) remove(it) }
            restored.forEach { (key, value) -> putAny(key, value) }
        }
        stored.values.forEach { it.reload() }
        viewLooksState.value = readViewLooks()
        HostDocumentsProvider.notifyRootsChanged(appContext)
        UpdateWorker.schedule(appContext, checkUpdatesInBackground.value)
    }

    /** True when animations are turned off in the Android settings ("Remove animations" / animator scale 0). */
    fun systemAnimationsDisabled(): Boolean =
        Settings.Global.getFloat(appContext.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}
