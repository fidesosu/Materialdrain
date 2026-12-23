package tools.senko.materialdrain.compat

import android.graphics.Rect
import org.junit.Assume.assumeTrue
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tools.senko.materialdrain.screenshots.AppDriver
import tools.senko.materialdrain.screenshots.Screenshots
import kotlin.math.abs

/** The path at the top of the Lists and Filesystem tabs: always there and as high, so the page under it doesn't jump. */
@RunWith(AndroidJUnit4::class)
class PathRowTest {

    private val app = AppDriver()

    @After
    fun tearDown() {
        app.fake.listingDelayMs = 0
        app.reset()
    }

    /** The bounds of the crumb [text]: the highest one on the screen, the tabs at the bottom having such names too. */
    private fun crumb(text: String) = app.device.findObjects(By.text(text)).map { it.visibleBounds }.minBy { it.top }

    /**
     * That the crumb is where it was, give or take a pixel or two: its touch area is wider than its text and centred on it,
     * and the text is a little narrower when it isn't bold, though it starts at the same place.
     */
    private fun assertStayed(what: String, before: Rect) {
        val now = crumb("Lists")
        val moved = maxOf(abs(now.left - before.left), abs(now.right - before.right), abs(now.top - before.top), abs(now.bottom - before.bottom))
        assertTrue("$what: from $before to $now", moved <= 2)
    }

    @Test
    fun aListOpensAndClosesUnderThePath() {
        app.start()
        app.tapTab("Lists")
        app.waitText("Wallpapers")
        Thread.sleep(600)
        val before = crumb("Lists")
        Screenshots.capture("path-lists")

        app.tap("Wallpapers")
        app.waitText("City lights.png")
        Thread.sleep(600)
        assertStayed("the path moved as a list opened", before)
        assertTrue("no count", app.device.hasObject(By.text("2 files")))
        Screenshots.capture("path-list-open")

        // Its first crumb goes back to the lists, out of a selection too
        app.find(By.text("City lights.png"), "a file").longClick()
        app.waitText("1 selected")
        assertStayed("the path moved as a file was selected", before)
        before.let { app.device.click(it.centerX(), it.centerY()) }
        app.waitText("Mixtape")
        Thread.sleep(600)
        assertStayed("the path moved as the list closed", before)
        Screenshots.capture("path-list-closed")
    }

    @Test
    fun thePathOfTheFirstFolderFadesIntoItsPlace() {
        // Only the tab's first load, which a test before may have had already: they share the app's process
        assumeTrue(app.fake.requests.none { it.startsWith("/api/filesystem/") })
        app.start()
        app.tapTab("Files")
        app.waitText("Sunset over the bay")
        app.fake.listingDelayMs = 3_000
        app.tapTab("Filesystem")
        Thread.sleep(1_000)
        Screenshots.capture("path-filesystem-waiting")
        app.find(By.text("Wallpaper.png"), "the top folder", 10_000)
        Thread.sleep(600)
        Screenshots.capture("path-filesystem-there")
    }
}
