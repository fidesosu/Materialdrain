package tools.senko.materialdrain.compat

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import tools.senko.materialdrain.screenshots.AppDriver
import tools.senko.materialdrain.ui.theme.ThemeMode

/**
 * The compact player has the cover's colour the miniplayer has (Tint the player). It's made while the miniplayer reads
 * the colour, and stayed grey when that was done before it looked.
 */
@RunWith(AndroidJUnit4::class)
class PlayerTintTest {
    private val app = AppDriver()

    @After
    fun tearDown() {
        with(app.settings) { listOf(tintPlayer, compactPlayer, backgroundAudio).forEach { it.set(false) } }
        app.reset()
    }

    /** The height of the play button on the screen (the lowest one), read again when the app redraws it meanwhile. */
    private fun playButtonY(): Int {
        repeat(5) {
            app.find(By.desc("Pause"), "playing")
            runCatching { app.device.findObjects(By.desc("Pause")).maxOf { it.visibleBounds.centerY() } }.onSuccess { return it }
            Thread.sleep(300)
        }
        error("The play button doesn't stay")
    }

    /** The colours of the card on the screen at the height of its play button, at its left (tinted) and right edges. */
    private fun edges(): Pair<Int, Int> {
        val y = playButtonY()
        val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
        return screen.getPixel(30, y) to screen.getPixel(screen.width - 30, y)
    }

    /** Opens the compact player from the miniplayer, which both have to have the same colour. */
    private fun compare(what: String): Unit = with(app) {
        val mini = edges()
        assertNotEquals("the miniplayer isn't tinted, $what", mini.first, mini.second)
        device.click(device.displayWidth / 3, playButtonY())
        find(By.desc("Next song"), "the compact player")
        Thread.sleep(1_500)
        assertEquals(what, mini.first, edges().first)
    }

    @Test
    fun theCompactPlayerIsTintedAsTheMiniplayerIs(): Unit = with(app) {
        start { backgroundAudio.set(true); tintPlayer.set(true); compactPlayer.set(true) }
        openFolder("Music")
        playSong("Night drive.mp3")
        Thread.sleep(1_500)
        device.pressBack()
        Thread.sleep(1_500)
        compare("first song")
        tapDesc("Next song")
        Thread.sleep(1_500)
        device.pressBack()
        Thread.sleep(1_000)
        compare("after a skip")
        device.pressBack()
        settings.setThemeMode(ThemeMode.DARK)
        Thread.sleep(2_000)
        compare("dark")
    }
}
