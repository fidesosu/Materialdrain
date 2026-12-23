package tools.senko.materialdrain

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import tools.senko.materialdrain.filesystem.FilesystemViewModel
import tools.senko.materialdrain.settings.AppSettings
import tools.senko.materialdrain.ui.components.PAGE_TRANSITION_MS

/**
 * Where the app is: the [screen] shown, of a host with several tabs of that kind the one with [tabId], and the screen to
 * go back to ([previousScreen]). Kept when Android closes the app (see [rememberAppNavigator]).
 */
@Stable
internal class AppNavigator(screen: Screen, tabId: String?, previousScreen: Screen = Screen.Files) {
    var screen by mutableStateOf(screen)
        private set
    var tabId by mutableStateOf(tabId)
        private set
    var previousScreen by mutableStateOf(previousScreen)
        private set

    /** Set when a file's details lead on to what's inside the file (see browseArchive in App.kt), which is deeper, not back */
    private var goingDeeper by mutableStateOf(false)

    /** Set when going back from inside an archive to its details, which is out of it, not deeper */
    private var goingBack by mutableStateOf(false)

    /**
     * The Filesystem tab whose archive was left for its details: it goes up to the folder the archive is in once its page
     * has slid out, or before anything else is opened
     */
    var leavingArchive by mutableStateOf<FilesystemViewModel?>(null)

    fun finishLeavingArchive() {
        leavingArchive?.let { browser ->
            leavingArchive = null
            browser.navigateToParentPath()
        }
    }

    /** Goes to [screen]; [deeper] or [back] where that's not the way the screens lie (see [isForward]). */
    fun navigateTo(screen: Screen, deeper: Boolean = false, back: Boolean = false) {
        if (this.screen != screen) {
            finishLeavingArchive()
            goingDeeper = false
            goingBack = false
            previousScreen = this.screen
            this.screen = screen
        }
        if (deeper) goingDeeper = true
        if (back) goingBack = true
    }

    fun goBack() = navigateTo(previousScreen)

    /** A tab of the bar: the screen of its kind, as that tab */
    fun selectTab(tab: Tab) = selectTab(tab, deeper = false)

    fun selectTab(tab: Tab, deeper: Boolean) {
        tabId = tab.id
        navigateTo(tab.screen, deeper = deeper)
    }

    /** [tab] instead of the one shown, which the host doesn't have: not a step to go back from. */
    fun fallBackTo(tab: Tab) {
        screen = tab.screen
        tabId = tab.id
    }

    /** Starts over on [screen], as its [tab] when it has one, with nothing to go back to. */
    fun startOn(screen: Screen, tab: Tab?) {
        tab?.let { tabId = it.id }
        previousScreen = screen
        this.screen = screen
    }

    /** Whether going from the page [from] to the page [to] slides forward, with the host's [tabs] in the order of the bar. */
    fun isForward(from: Shown, to: Shown, tabs: List<Tab>): Boolean {
        val initialIndex = tabs.indexOf(from.tab)
        val targetIndex = tabs.indexOf(to.tab)
        return when {
            // Into an archive: from its details, or over the tab it's in
            from.screen == Screen.FileDetail && goingDeeper -> true
            to.screen == Screen.FileDetail && goingBack -> false
            initialIndex == targetIndex && from.screen == to.screen -> to.archive != null
            // Between two tabs: the way they lie in the navigation bar
            initialIndex != -1 && targetIndex != -1 -> targetIndex > initialIndex
            // Into a screen that isn't a tab (a file's details, the settings) is deeper, out of one back
            targetIndex == -1 && initialIndex != -1 -> true
            initialIndex == -1 && targetIndex != -1 -> false
            else -> to.screen.ordinal > from.screen.ordinal
        }
    }

    companion object {
        val Saver = listSaver<AppNavigator, Any?>(
            save = { listOf(it.screen, it.tabId, it.previousScreen) },
            restore = { AppNavigator(it[0] as Screen, it[1] as String?, it[2] as Screen) }
        )
    }
}

/**
 * The app opens on the screen it was last on, and of a host with several tabs of that kind, on the same one, unless it's
 * set to open on one screen (Look and feel, Start screen).
 */
@Composable
internal fun rememberAppNavigator(appSettings: AppSettings): AppNavigator {
    val navigator = rememberSaveable(saver = AppNavigator.Saver) {
        AppNavigator(appSettings.startScreen.value ?: appSettings.lastScreen, appSettings.lastTabId)
    }
    LaunchedEffect(navigator.leavingArchive) {
        if (navigator.leavingArchive != null) {
            delay(PAGE_TRANSITION_MS.toLong())
            navigator.finishLeavingArchive()
        }
    }
    return navigator
}
