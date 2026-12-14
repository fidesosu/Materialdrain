package tools.senko.materialdrain.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tools.senko.materialdrain.provider.api.StorageRef

/** Folders inside archives as paths of the file browser. */
class ArchivePathTest {

    @Test
    fun `a folder inside an archive has the archive's path in its own`() {
        val path = ArchivePath(StorageRef(path = "me/Backups/photos.zip"), "2026/June")
        assertEquals("me/Backups/photos.zip/./2026/June", path.path)
        assertEquals(path, ArchivePath.parse(path.path))
    }

    @Test
    fun `the top of an archive`() {
        val path = ArchivePath(StorageRef(path = "photos.zip"), "")
        assertEquals("photos.zip/.", path.path)
        assertEquals(path, ArchivePath.parse("photos.zip/."))
        assertEquals(path, ArchivePath.parse("/photos.zip/./"))
    }

    @Test
    fun `an archive which only has an id`() {
        val path = ArchivePath(StorageRef(id = "a/b c.é"), "2026")
        assertEquals(path, ArchivePath.parse(path.path))
        assertEquals("a/b c.é", ArchivePath.parse(path.path)?.archive?.id)
    }

    @Test
    fun `the host's own folders aren't inside an archive`() {
        for (path in listOf("", "/", "me", "me/photos.zip", "me/.config", "me/a./b", "me/v1.0/.git/hooks")) {
            assertNull(path, ArchivePath.parse(path))
        }
    }
}
