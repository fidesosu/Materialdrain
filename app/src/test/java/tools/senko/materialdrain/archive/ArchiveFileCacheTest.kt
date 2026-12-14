package tools.senko.materialdrain.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tools.senko.materialdrain.provider.api.ArchiveEntryDetails
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageRef
import java.io.File

/** The copies of files read out of archives for their previews. */
class ArchiveFileCacheTest {

    @get:Rule
    val temporary = TemporaryFolder()

    private fun node(name: String, archive: String = "me/a.zip", size: Long = 10) = StorageNode(
        ref = StorageRef(path = "$archive/./$name"), name = name.substringAfterLast('/'), isDirectory = false, size = size,
        richDetails = ArchiveEntryDetails(StorageRef(path = archive), name)
    )

    private fun File.fill(bytes: Int, openedAt: Long) = apply { writeBytes(ByteArray(bytes)); setLastModified(openedAt) }

    @Test
    fun `each file has a copy of its own`() {
        val cache = ArchiveFileCache(temporary.root)
        val file = cache.fileFor("host", node("a.png"))
        assertEquals(file, cache.fileFor("host", node("a.png")))
        for (other in listOf(
            cache.fileFor("host2", node("a.png")), cache.fileFor("host", node("a.png", archive = "me/b.zip")),
            cache.fileFor("host", node("sub/a.png")), cache.fileFor("host", node("a.png", size = 11))
        )) assertNotEquals(file, other)
    }

    @Test
    fun `nothing of a file's own name but a plain extension ends up in its copy's`() {
        val cache = ArchiveFileCache(temporary.root)
        for (name in listOf("../../evil.png", "a.png/../../b", "x.p/g", "y.p n g", "z.\u0000mp3", "long.abcdefghijkl")) {
            val file = cache.fileFor("host", node(name))
            assertEquals(temporary.root, file.parentFile)
            assertTrue(file.name, Regex("[0-9a-f]{32}(\\.[a-z0-9]{1,8})?").matches(file.name))
        }
        assertEquals("mp4", cache.fileFor("host", node("Clip.MP4")).extension)
    }

    @Test
    fun `the ones opened longest ago make room`() {
        val cache = ArchiveFileCache(temporary.root, maxBytes = 100)
        cache.makeRoom(0)
        val old = File(temporary.root, "old").fill(40, openedAt = 1_000_000)
        val newer = File(temporary.root, "newer").fill(40, openedAt = 2_000_000)
        cache.makeRoom(20)
        assertTrue("there's room", old.exists() && newer.exists())
        // Opened again, so the other one goes first
        assertTrue(cache.opened(old))
        cache.makeRoom(50)
        assertTrue(old.exists())
        assertFalse(newer.exists())
    }

    @Test
    fun `copies of the last time the app ran aren't used`() {
        val file = ArchiveFileCache(temporary.root).fileFor("host", node("a.png")).fill(10, openedAt = 1_000_000)
        assertFalse(ArchiveFileCache(temporary.root).opened(file))
        assertFalse(file.exists())
    }
}
