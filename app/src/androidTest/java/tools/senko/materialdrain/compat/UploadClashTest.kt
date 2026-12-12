package tools.senko.materialdrain.compat

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import tools.senko.materialdrain.screenshots.AppDriver
import tools.senko.materialdrain.screenshots.Screenshots
import java.io.File

/**
 * Uploads into a folder of the filesystem, by the names the host is asked to store them under: no file replaces another
 * without a question, also when two picked ones share a name, or the folder isn't listed yet.
 */
@RunWith(AndroidJUnit4::class)
class UploadClashTest {

    private val app = AppDriver()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val root = File(context.cacheDir, "upload-clash")

    @Before
    fun setUp() {
        app.fake.uploads.clear()
    }

    @After
    fun tearDown() {
        app.fake.listingDelayMs = 0
        app.container.pendingShares.value = emptyList()
        root.deleteRecursively()
        app.reset()
    }

    /** Files called [names] (each in a folder of its own, so they can have the same one), shared to the app. */
    private fun share(vararg names: String) {
        app.container.pendingShares.value = names.mapIndexed { i, name ->
            Uri.fromFile(File(File(root, "$i").apply { mkdirs() }, name).apply { writeText("file $i") })
        }
    }

    private fun uploaded(count: Int): List<String> {
        val deadline = System.currentTimeMillis() + 10_000
        while (app.fake.uploads.size < count && System.currentTimeMillis() < deadline) Thread.sleep(100)
        Thread.sleep(500) // one too many would come now
        return app.fake.uploads.toList()
    }

    private fun shareToDocuments(vararg names: String) {
        app.start()
        app.openFolder("Documents")
        app.waitText("Budget 2026.xlsx")
        share(*names)
        app.tap("Upload here")
    }

    @Test
    fun twoFilesWithOneNameBothGoUp() {
        shareToDocuments("new.txt", "new.txt")
        assertEquals(listOf("me/Documents/new.txt", "me/Documents/new (1).txt"), uploaded(2))
    }

    @Test
    fun keepBothGivesOnlyTheTakenNameANumber() {
        shareToDocuments("Notes.txt", "new.txt")
        app.waitText("This file is already here")
        Screenshots.capture("upload-clash")
        app.tap("Keep both")
        assertEquals(listOf("me/Documents/Notes (1).txt", "me/Documents/new.txt"), uploaded(2))
    }

    @Test
    fun overwriteKeepsTheName() {
        shareToDocuments("Notes.txt")
        app.tap("Overwrite")
        assertEquals(listOf("me/Documents/Notes.txt"), uploaded(1))
    }

    @Test
    fun cancelUploadsNothing() {
        shareToDocuments("Notes.txt")
        app.waitText("This file is already here")
        app.tap("Cancel")
        assertEquals(emptyList<String>(), uploaded(0))
    }

    @Test
    fun aFolderStillLoadingIsCheckedToo() {
        app.start()
        app.openFolder()
        app.fake.listingDelayMs = 4_000
        share("Weekend vlog.mp4")
        // A folder no other test here opens: one seen before shows what it had, instead of placeholders
        app.tap("Videos")
        assertTrue("no placeholder rows", app.shows(By.desc("Loading"), 2_000))
        app.tap("Upload here")
        app.waitText("This file is already here")
        assertEquals(emptyList<String>(), uploaded(0))
        // The question would wait for the next test: the app's state outlives its screen
        app.tap("Cancel")
    }
}
