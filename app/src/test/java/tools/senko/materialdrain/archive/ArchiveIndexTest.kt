package tools.senko.materialdrain.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tools.senko.materialdrain.provider.api.ArchiveEntry
import tools.senko.materialdrain.provider.api.ArchiveEntryDetails
import tools.senko.materialdrain.provider.api.StorageRef
import tools.senko.materialdrain.files.sorted

/** An archive's folders, made from its listing. */
class ArchiveIndexTest {

    private val archive = StorageRef(path = "me/a.zip")

    private fun index(vararg entries: ArchiveEntry) = ArchiveIndex(archive, entries.toList(), isKnownExtension = { it == "txt" })
    private fun file(path: String, size: Long = 10) = ArchiveEntry(path, isDirectory = false, size = size)
    private fun ArchiveIndex.names(inside: String) = children(inside)?.map { if (it.isDirectory) it.name + "/" else it.name }?.sorted()

    @Test
    fun `folders only their files tell of`() {
        val index = index(file("a/b/c.txt"), file("a/d.txt"), file("e.txt"))
        assertEquals(listOf("a/", "e.txt"), index.names(""))
        assertEquals(listOf("b/", "d.txt"), index.names("a"))
        assertEquals(listOf("c.txt"), index.names("a/b"))
        assertNull(index.names("nope"))
        assertEquals(3, index.fileCount)
        assertEquals(30L, index.unpackedBytes)
    }

    @Test
    fun `folders and files can be opened and read by what they're given`() {
        val index = index(file("./a/b.txt"))
        val folder = index.children("")!!.single()
        assertEquals("me/a.zip/./a", folder.ref.path)
        assertEquals("a", ArchivePath.parse(folder.ref.path)?.inside)
        val file = index.children("a")!!.single()
        assertEquals("me/a.zip/./a/b.txt", file.ref.path)
        // As the archive itself names it, to ask for it
        assertEquals(ArchiveEntryDetails(archive, "./a/b.txt"), file.richDetails)
    }

    @Test
    fun `a name that goes up is left out`() {
        val index = index(file("../../evil.txt"), file("a/../../evil.txt"), file("good.txt"))
        assertEquals(listOf("good.txt"), index.names(""))
        assertEquals(1, index.fileCount)
    }

    @Test
    fun `empty folders, said or guessed, open empty`() {
        val index = index(ArchiveEntry("said", isDirectory = true, size = 0), ArchiveEntry("guessed", null, 0), ArchiveEntry("empty.txt", null, 0))
        assertEquals(listOf("empty.txt", "guessed/", "said/"), index.names(""))
        assertEquals(emptyList<String>(), index.names("said"))
        assertEquals(emptyList<String>(), index.names("guessed"))
        assertEquals(1, index.fileCount)
    }

    @Test
    fun `a folder listed after what's in it`() {
        val index = index(file("a/b.txt"), ArchiveEntry("a", null, 0))
        assertEquals(listOf("a/"), index.names(""))
        assertEquals(listOf("b.txt"), index.names("a"))
    }
}
