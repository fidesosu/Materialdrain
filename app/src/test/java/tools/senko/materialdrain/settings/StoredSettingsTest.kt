package tools.senko.materialdrain.settings

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import tools.senko.materialdrain.Screen
import tools.senko.materialdrain.files.SortableField
import tools.senko.materialdrain.ui.VibrationStrength

/**
 * The settings are read from where every version so far has kept them: a key that changes would put that setting back to
 * its default on every device which has the app. Each is stored here under its key, as anything but its default.
 */
@RunWith(RobolectricTestRunner::class)
class StoredSettingsTest {

    private class Stored(val value: Any, val setting: AppSettings.() -> StateFlow<*>)

    private val stored = mapOf(
        "hide_search_index" to Stored(false) { hideSearchIndex },
        "reduce_animations" to Stored(true) { reduceAnimations },
        "blurred_backdrop" to Stored(false) { blurredBackdrop },
        "swipe_between_tabs" to Stored(true) { swipeBetweenTabs },
        "upload_in_modified_order" to Stored(true) { uploadInModifiedOrder },
        "confirm_download_tap" to Stored(false) { confirmDownloadTap },
        "loop_videos" to Stored(true) { loopVideos },
        "gesture_navigation" to Stored(true) { gestureNavigation },
        "files_sort_ascending" to Stored(false) { sortAscending },
        "folders_first" to Stored(false) { foldersFirst },
        "bar_labels" to Stored(false) { barLabels },
        "compact_rows" to Stored(true) { compactRows },
        "grid_view" to Stored(true) { gridView },
        "relative_dates" to Stored(false) { relativeDates },
        "swipe_between_files" to Stored(true) { swipeBetweenFiles },
        "confirm_exit" to Stored(false) { confirmExit },
        "autoplay" to Stored(false) { autoplay },
        "resume_videos" to Stored(false) { resumeVideos },
        "player_gestures" to Stored(true) { playerGestures },
        "background_audio" to Stored(true) { backgroundAudio },
        "tint_player" to Stored(true) { tintPlayer },
        "compact_player" to Stored(true) { compactPlayer },
        "undo_close_song" to Stored(true) { undoCloseSong },
        "vibration" to Stored(false) { vibration },
        "vibrate_player" to Stored(false) { vibratePlayer },
        "vibrate_nav_swipe" to Stored(false) { vibrateNavSwipe },
        "copy_link_after_upload" to Stored(true) { copyLinkAfterUpload },
        "open_after_download" to Stored(true) { openAfterDownload },
        "download_subfolder" to Stored(true) { downloadSubfolder },
        "documents_provider" to Stored(true) { documentsProvider },
        "block_screenshots" to Stored(true) { blockScreenshots },
        "biometric_lock" to Stored(true) { biometricLock },
        "global_search" to Stored(true) { globalSearch },
        "search_all_pages" to Stored(false) { searchAllPages },
        "search_all_hosts" to Stored(true) { searchAllHosts },
        "search_everywhere" to Stored(false) { searchEverywhere },
        "text_wrap" to Stored(false) { textWrap },
        "data_saver" to Stored(true) { dataSaver },
        "data_saver_mobile_only" to Stored(true) { dataSaverMobileOnly },
        "data_saver_hold_thumbnails" to Stored(false) { holdThumbnails },
        "data_saver_hold_previews" to Stored(false) { holdPreviews },
        "data_saver_hold_config_updates" to Stored(false) { holdConfigUpdates },
        "data_saver_hold_host_checks" to Stored(false) { holdHostChecks },
        "check_updates_on_opening" to Stored(false) { checkUpdatesOnOpening },
        "check_updates_in_background" to Stored(true) { checkUpdatesInBackground },
        "show_whats_new" to Stored(false) { showWhatsNew },
        "seek_step_seconds" to Stored(30) { seekStepSeconds },
        "fresh_start_after_minutes" to Stored(240) { freshStartAfterMinutes },
        "lock_timeout_seconds" to Stored(300) { lockTimeoutSeconds },
        "search_result_limit" to Stored(50) { searchResultLimit },
        "default_speed" to Stored(1.5f) { defaultSpeed },
        "files_sort_field" to Stored(SortableField.SIZE) { sortField },
        "vibration_strength" to Stored(VibrationStrength.STRONG) { vibrationStrength },
        "start_screen" to Stored(Screen.Lists) { startScreen }
    )

    private val context: Context = RuntimeEnvironment.getApplication()
    private val prefs = context.getSharedPreferences("pixeldrain_prefs", Context.MODE_PRIVATE)

    @Before
    fun setUp() = prefs.edit { clear() }

    @Test
    fun whatEarlierVersionsStoredIsRead() {
        val fresh = AppSettings(context)
        // Otherwise a setting that isn't read at all would pass
        stored.forEach { (key, stored) -> assertNotEquals("$key is tested with its default", stored.value, stored.setting(fresh).value) }
        prefs.edit {
            stored.forEach { (key, stored) ->
                when (val value = stored.value) {
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is Float -> putFloat(key, value)
                    is Enum<*> -> putString(key, value.name)
                }
            }
        }
        val settings = AppSettings(context)
        stored.forEach { (key, stored) -> assertEquals(key, stored.value, stored.setting(settings).value) }
    }

    @Test
    fun aChangeIsFollowedAndKept() {
        val settings = AppSettings(context)
        settings.gridView.set(true)
        settings.startScreen.set(Screen.Files)
        assertEquals(true, settings.gridView.value)
        assertEquals(listOf(true, Screen.Files), AppSettings(context).let { listOf(it.gridView.value, it.startScreen.value) })
        settings.startScreen.set(null)
        assertEquals(null, AppSettings(context).startScreen.value)
    }
}
