package tools.senko.materialdrain.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tools.senko.materialdrain.provider.api.FileList

/** The app starts fresh only after being away at least as long as the setting says, see AwayReset. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class AwayResetTest {

    private lateinit var settings: AppSettings
    private var clock = 1_000_000_000_000L
    private lateinit var reset: AwayReset

    @Before
    fun setUp() {
        settings = AppSettings(RuntimeEnvironment.getApplication())
        reset = AwayReset(settings) { clock }
        settings.freshStartAfterMinutes.set(60)
        settings.setFilesystemPath("host", "photos/2026")
        settings.openedList = SavedOpenedList("host", FileList("a", "Holiday", fileCount = 3, canEdit = true))
        settings.openedFile = SavedOpenedFile("host", "abc", "")
    }

    private fun awayFor(minutes: Long) {
        reset.onStopped()
        clock += minutes * 60_000L
        reset.onStarted()
    }

    private fun assertKept() {
        assertEquals(0L, settings.freshStartAt.value)
        assertEquals("photos/2026", settings.filesystemPath("host"))
        assertNotNull(settings.openedList)
        assertNotNull(settings.openedFile)
    }

    @Test
    fun shortAbsenceKeepsEverything() {
        awayFor(59)
        assertKept()
    }

    @Test
    fun longAbsenceStartsFresh() {
        awayFor(60)
        assertEquals(clock, settings.freshStartAt.value)
        assertNull(settings.filesystemPath("host"))
        assertNull(settings.openedList)
        assertNull(settings.openedFile)
    }

    @Test
    fun neverStartsFreshWhenTurnedOff() {
        settings.freshStartAfterMinutes.set(0)
        awayFor(10_000)
        assertKept()
    }

    @Test
    fun clockSetBackDoesNotStartFresh() {
        reset.onStopped()
        clock -= 120 * 60_000L
        reset.onStarted()
        assertKept()
    }

    @Test
    fun firstOpenDoesNotStartFresh() {
        reset.onStarted()
        assertKept()
    }

    @Test
    fun eachAbsenceCountsOnce() {
        awayFor(90)
        val first = settings.freshStartAt.value
        // Brought to the front again without leaving first (a second onStart): no new fresh start
        clock += 90 * 60_000L
        reset.onStarted()
        assertEquals(first, settings.freshStartAt.value)
    }

    @Test
    fun wasAwayBounds() {
        assertFalse(AwayReset.wasAway(leftAt = 0, now = 10_000_000, minutes = 1))
        assertTrue(AwayReset.wasAway(leftAt = 1, now = 1 + 60_000, minutes = 1))
        assertFalse(AwayReset.wasAway(leftAt = 1, now = 60_000, minutes = 1))
    }
}
