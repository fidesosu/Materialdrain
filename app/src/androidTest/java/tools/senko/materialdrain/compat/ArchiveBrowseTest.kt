package tools.senko.materialdrain.compat

import android.content.ContentUris
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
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
import java.util.zip.ZipInputStream

/** Archives opened as folders: from their details and their menu, in the Filesystem tab and over the Files tab. */
@RunWith(AndroidJUnit4::class)
class ArchiveBrowseTest {

    private val app = AppDriver()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var changedHost: Pair<String, ConfigSource>? = null

    @After
    fun tearDown() {
        changedHost?.let { (id, source) -> app.container.providerConfigStore.saveEdit(id, source) }
        savedZips().forEach { context.contentResolver.delete(it, null, null) }
        app.settings.dataSaver.set(false)
        app.reset()
    }

    private fun savedZips() = context.contentResolver.query(
        MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.MediaColumns._ID),
        "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("Project backup%.zip"), null
    )?.use { cursor ->
        buildList { while (cursor.moveToNext()) add(ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cursor.getLong(0))) }
    }.orEmpty()

    private fun settle() = Thread.sleep(700)

    @Test
    fun anArchiveOpensLikeAFolderAndBackLeavesIt(): Unit = with(app) {
        start()
        openFolder("Projects")
        openFile("Project backup.zip", By.textContains("unpacked"))
        settle()
        Screenshots.capture("archive-details")
        tap("Browse")
        waitText("settings.gradle.kts")
        settle()
        Screenshots.capture("archive-top")
        assertTrue("the archive isn't in the path", device.hasObject(By.text("Project backup.zip")))

        // Deeper, then back out one folder at a time, to the details it was opened from, then the folder it's in
        tap("app")
        waitText("build.gradle.kts")
        tap("src")
        waitText("Player.kt")
        settle()
        Screenshots.capture("archive-deep")
        back("build.gradle.kts")
        back("settings.gradle.kts")
        back("unpacked")
        back("Locked.zip")
        assertFalse("still in the archive", device.hasObject(By.text("settings.gradle.kts")))
    }

    @Test
    fun backGoesToWhereTheArchiveWasOpenedFrom(): Unit = with(app) {
        start()
        openFolder("Projects")
        openFile("Project backup.zip", By.textContains("unpacked"))
        tap("Browse")
        // Another file's details in between, and the screen made again (a rotation)
        openFile("README.md", By.textContains("Holiday photos"))
        back("settings.gradle.kts")
        scenario!!.recreate()
        waitText("settings.gradle.kts")
        back("unpacked")
        assertTrue("not the archive's details", device.hasObject(By.text("Project backup.zip")))
        back("Locked.zip")
        assertFalse("still in the archive", device.hasObject(By.text("settings.gradle.kts")))
        // From its menu: to the folder, though it was opened from its details before
        tapDesc("More options for Project backup.zip")
        tap("Browse")
        waitText("settings.gradle.kts")
        back("Locked.zip")
    }

    @Test
    fun theMenuOpensAnArchiveAndNothingInItCanBeChanged(): Unit = with(app) {
        start()
        openFolder("Projects")
        waitText("Locked.zip")
        tapDesc("More options for Project backup.zip")
        tap("Browse")
        waitText("settings.gradle.kts")
        // An empty folder, which the host lists as it does an empty file, opens
        tap("logs")
        waitText("This folder is empty.")
        back("settings.gradle.kts")
        tapDesc("More options for README.md")
        waitText("Download")
        for (action in listOf("Rename", "Move", "Delete", "Browse")) assertFalse(action, device.hasObject(By.text(action)))
        device.pressBack()
        // A file inside, read out of the archive
        openFile("README.md", By.textContains("Holiday photos"))
        settle()
        assertFalse("a file in an archive can't be deleted", device.hasObject(By.desc("Delete")))
        Screenshots.capture("archive-file")
        back("settings.gradle.kts")
    }

    @Test
    fun whatsSelectedInAnArchiveDownloadsAsOneZip(): Unit = with(app) {
        savedZips().forEach { context.contentResolver.delete(it, null, null) }
        if (android.os.Build.VERSION.SDK_INT >= 33) Screenshots.shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        start()
        openFolder("Projects")
        waitText("Locked.zip")
        tapDesc("More options for Project backup.zip")
        tap("Browse")
        find(By.text("docs"), "docs").longClick()
        waitText("1 selected")
        tap("logs")
        tap("LICENSE")
        waitText("3 selected")
        Screenshots.capture("archive-selecting")
        tapDesc("Download")
        tap("As one ZIP")
        waitText("Downloaded")
        val saved = savedZips().single()
        val names = ZipInputStream(context.contentResolver.openInputStream(saved)!!).use { zip ->
            generateSequence { zip.nextEntry }.map { it.name }.toList()
        }
        assertEquals(listOf("LICENSE", "docs/guide.md", "docs/screenshot.png", "logs/"), names.sorted())
    }

    @Test
    fun picturesSongsAndVideosInAnArchiveShowInTheirDetails(): Unit = with(app) {
        start()
        openFolder("Projects")
        waitText("Locked.zip")
        tapDesc("More options for Project backup.zip")
        tap("Browse")
        tap("media")
        // Read out of the archive by itself, and fullscreen
        openFile("Beach.png", By.desc("View fullscreen"))
        settle()
        Screenshots.capture("archive-picture")
        openFullscreenPicture("Beach.png")
        settle()
        Screenshots.capture("archive-picture-fullscreen")
        device.pressBack()
        find(By.text("Details"), "the details")
        back("Pier.png")

        openFile("Night drive.mp3", By.desc("Play"))
        settle()
        Screenshots.capture("archive-song")
        tap(By.desc("Play"), "Play")
        find(By.desc("Pause"), "playing")
        tap(By.desc("Pause"), "Pause")
        back("Pier.png")

        // A big one waits to be asked for
        openFile("Weekend vlog.mp4", By.textContains("Tap to load"))
        settle()
        Screenshots.capture("archive-video-waiting")
        tap(By.textContains("Tap to load"), "Tap to load")
        find(By.desc("Play video"), "the video")
        settle()
        Screenshots.capture("archive-video")
    }

    @Test
    fun anArchiveIsSearchedLikeAFolderAndStaysOpen(): Unit = with(app) {
        start { gridView.set(true) }
        openFolder("Projects")
        waitText("Locked.zip")
        tapDesc("More options for Project backup.zip")
        tap("Browse")
        waitText("settings.gradle.kts")
        settle()
        Screenshots.capture("archive-grid")
        // The same folder after the screen is made again (a rotation)
        tap("app")
        waitText("build.gradle.kts")
        scenario!!.recreate()
        waitText("build.gradle.kts")
        back("settings.gradle.kts")
        // What's deep inside is found
        tapDesc("Search")
        find(By.clazz("android.widget.EditText"), "the search").text = "Player"
        waitText("Player.kt")
        settle()
        Screenshots.capture("archive-search")
    }

    @Test
    fun theDataSaverLoadsNothingOfAnArchiveByItself(): Unit = with(app) {
        start { dataSaver.set(true) }
        openFolder("Projects")
        fake.requests.clear()
        openFile("Project backup.zip", By.text("Browse"))
        settle()
        assertFalse("looked inside by itself", device.hasObject(By.textContains("unpacked")))
        Screenshots.capture("archive-held")
        tap("Browse")
        tap("media")
        openFile("Beach.png", By.textContains("Tap to load"))
        settle()
        Screenshots.capture("archive-picture-held")
        tap(By.textContains("Tap to load"), "Tap to load")
        find(By.desc("View fullscreen"), "the picture")
    }

    @Test
    fun anArchiveThatCantBeOpenedSaysWhy(): Unit = with(app) {
        start()
        openFolder("Projects")
        openFile("Locked.zip", By.textContains("password"))
        settle()
        Screenshots.capture("archive-locked")
    }

    @Test
    fun anArchiveOfTheFilesTabOpensOverIt(): Unit = with(app) {
        // The host's config with its way into archives going by a file's id
        val store = container.providerConfigStore
        val id = store.activeProviderId.value
        val source = store.get(id)!!.source
        prepare()
        changedHost = id to source
        val config = JSONObject(source.text)
        for (name in listOf("archive_info", "archive_file")) {
            config.getJSONObject("endpoints").getJSONObject(name).put("path", "/file/{id}/zip")
        }
        store.saveEdit(id, ConfigSource.of(config.toString())!!)
        launch()
        tapTab("Files")
        openFile("Project backup.zip", By.textContains("unpacked"))
        tap("Browse")
        waitText("settings.gradle.kts")
        settle()
        Screenshots.capture("archive-files-tab")
        tap("docs")
        waitText("guide.md")
        back("settings.gradle.kts")
        back("unpacked")
        back("Sunset over the bay")
        // Again, and out through the path
        tapDesc("More options for Project backup.zip")
        tap("Browse")
        waitText("settings.gradle.kts")
        settle()
        device.findObjects(By.text("Files")).minBy { it.visibleBounds.top }.click()
        waitText("Sunset over the bay")
    }
}
