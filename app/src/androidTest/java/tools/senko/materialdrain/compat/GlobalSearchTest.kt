package tools.senko.materialdrain.compat

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tools.senko.materialdrain.provider.ConfigSource
import tools.senko.materialdrain.screenshots.AppDriver
import tools.senko.materialdrain.screenshots.Screenshots

/**
 * The search everywhere (Settings, Global Search) on the made-up account, and on a second host with the same files: what
 * it finds opens where it is, on either host, and without it the search is as it always was.
 */
@RunWith(AndroidJUnit4::class)
class GlobalSearchTest {

    private val app = AppDriver()
    private val store get() = app.container.providerConfigStore
    private var first = ""
    private var second: String? = null

    @After
    fun tearDown() {
        second?.let {
            store.setActive(first)
            store.remove(it)
        }
        with(app.settings) {
            setSearchAllHosts(false)
            setGlobalSearch(false)
            searchEverywhere.set(true)
        }
        app.reset()
    }

    /** The same host again by another address, with a login of its own. */
    private fun addSecondHost() {
        first = store.activeProviderId.value
        val config = JSONObject(store.get(first)!!.source.text)
        config.remove("meta")
        config.put("name", "NAS").put("base_url", "https://nas.example/api")
        second = store.import(ConfigSource.of(config.toString())!!).also { store.savePasswordCredentials(it, "sam", "screenshots") }
    }

    private fun AppDriver.search(text: String) {
        tapDesc("Search")
        find(By.clazz("android.widget.EditText"), "the search").text = text
    }

    /** Back closes the keyboard first, when it's up. */
    private fun AppDriver.closeSearch() {
        repeat(2) {
            if (!shows(By.clazz("android.widget.EditText"), 500)) return
            device.pressBack()
            device.wait(Until.gone(By.clazz("android.widget.EditText")), 1_500)
        }
    }

    /** Taps the match whose card says [place]. */
    private fun AppDriver.tapMatch(place: String) = tap(By.textStartsWith(place), place)

    @Test
    fun withoutItTheSearchIsOfThePageOnly(): Unit = with(app) {
        startOnFiles()
        search("Beach")
        waitText("Showing 0 of 12")
        assertFalse(device.hasObject(By.text("Everywhere")))
        closeSearch()
        tapTab("Lists")
        waitText("Mixtape")
        assertFalse("no search in the overview", shows(By.desc("Search"), 1_000))
    }

    @Test
    fun everyPageIsSearchedAndWhatsFoundOpensWhereItIs(): Unit = with(app) {
        startOnFiles { setGlobalSearch(true) }
        // A file deep in the filesystem
        search("Lighthouse")
        waitText("Filesystem › Photos/Holiday 2026")
        Screenshots.capture("global-search")
        tapMatch("Filesystem › Photos/Holiday 2026")
        find(By.text("Details"), "details of the file")
        // Back is its folder
        back("Old town.jpg")
        // A list, and the folder of the same name
        search("Holiday")
        waitText("Lists • 4 files")
        tapMatch("Filesystem › Photos • Folder")
        waitText("Old town.jpg")
        search("Holiday")
        tapMatch("Lists • 4 files")
        waitText("Weekend vlog.mp4")
        // Only this list, which is remembered for the next time
        search("Trip")
        tap("Holiday 2026")
        waitText("Showing 0 of 4")
        closeSearch()
        search("Trip")
        waitText("Showing 0 of 4")
        tap("Everywhere")
        tapMatch("Files • 402")
        waitText("Trip itinerary.pdf")
    }

    @Test
    fun theListsOverviewHasOnlyTheSearchEverywhere(): Unit = with(app) {
        startOnFiles { setGlobalSearch(true); searchEverywhere.set(false) }
        tapTab("Lists")
        waitText("Mixtape")
        search("Lighthouse")
        waitText("Filesystem › Photos/Holiday 2026")
        assertFalse(device.hasObject(By.text("Everywhere")))
    }

    @Test
    fun aMatchOnAnotherHostSwitchesToIt(): Unit = with(app) {
        addSecondHost()
        prepare { setSearchAllHosts(true); setGlobalSearch(true) }
        launch()
        tapTab("Files")
        waitText("Sunset over the bay")

        // A file in a folder
        search("Lighthouse")
        waitText("NAS • Filesystem")
        assertFalse(shows(By.textContains("couldn't be searched"), 1_500))
        Screenshots.capture("global-search-hosts")
        tapMatch("NAS • Filesystem")
        find(By.text("Details"), "details of the file")
        Screenshots.capture("global-search-switched")
        assertEquals(second, store.activeProviderId.value)
        // Not emptied again by the switch
        Thread.sleep(1_500)
        assertTrue(device.hasObject(By.text("Lighthouse.jpg")))
        back("Old town.jpg")

        // A list, back on the first one
        val firstName = store.get(first)!!.config.name
        search("Mixtape")
        tapMatch("$firstName • Lists")
        waitText("Ocean waves.flac")
        Thread.sleep(1_500)
        assertTrue(device.hasObject(By.text("Ocean waves.flac")))
        assertEquals(first, store.activeProviderId.value)

        // A file of the account, a folder
        search("Budget")
        tapMatch("NAS • Files")
        find(By.text("Details"), "details of the file")
        waitText("Budget 2026.xlsx")
        back("Sunset over the bay")
        search("Holiday")
        tapMatch("$firstName • Filesystem › Photos • Folder")
        waitText("Old town.jpg")
        Thread.sleep(1_500)
        assertTrue(device.hasObject(By.text("Old town.jpg")))
    }

    @Test
    fun notificationsOpensAndroidsPageWithEveryKind(): Unit = with(app) {
        // Without it Android's page only has the switch that turns them on
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        if (android.os.Build.VERSION.SDK_INT >= 33) Screenshots.shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        startOnFiles()
        openScreenMenu()
        tap("Settings")
        scrollTo("Notifications and vibration")
        tap("Notifications and vibration")
        tap("Notifications")
        // Android 16 folds away the kinds which haven't been used yet
        val unused = "Show unused categories"
        find(By.text(java.util.regex.Pattern.compile("Transfer progress|$unused")), "kinds of notifications")
        if (shows(By.text(unused))) tap(unused)
        for (kind in listOf("Transfer progress", "Completed transfers", "Failed transfers", "App updates")) {
            scrollTo(kind)
            waitText(kind)
        }
        Screenshots.capture("notifications-page")
        assertTrue(device.currentPackageName.contains("settings"))
        context.startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
