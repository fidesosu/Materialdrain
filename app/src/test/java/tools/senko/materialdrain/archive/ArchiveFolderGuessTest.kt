package tools.senko.materialdrain.archive

import org.junit.Assert.assertEquals
import org.junit.Test

/** Telling an empty folder from an empty file, where an archive's listing has them the same. */
class ArchiveFolderGuessTest {

    private val extensions = setOf("txt", "json", "log", "jpg", "py", "md", "app")

    private fun isFolder(name: String, files: List<String> = emptyList(), folders: List<String> = emptyList()) =
        looksLikeFolder(name, files, folders, isKnownExtension = { it in extensions })

    private fun assertFolders(vararg names: String) = names.forEach { assertEquals(it, true, isFolder(it)) }
    private fun assertFiles(vararg names: String) = names.forEach { assertEquals(it, false, isFolder(it)) }

    @Test
    fun `files known to be empty`() = assertFiles(".gitkeep", ".nomedia", "__init__.py", "LICENSE", "Makefile", ".gitignore")

    @Test
    fun `folders known by name, or by what looks like an extension`() =
        assertFolders(".git", ".github", "node_modules", "Player.app", "Foo.framework", "pip-24.egg-info", "conf.d")

    @Test
    fun `an extension files have makes a file`() = assertFiles("empty.txt", "photo.JPG", "notes.backup.log")

    @Test
    fun `anything else is a folder`() = assertFolders("logs", "New folder", "v1.2", "2026.12.14", "Mr. Smith", ".hidden-thing")

    @Test
    fun `it's like the files beside it`() {
        assertEquals(false, isFolder("log.003", files = listOf("log.001", "log.002")))
        assertEquals(false, isFolder("part 3", files = listOf("part 1", "part 2")))
        assertEquals(false, isFolder("c.xyz", files = listOf("a.xyz")))
    }

    @Test
    fun `it's like the folders beside it`() {
        assertEquals(true, isFolder("2025", folders = listOf("2024")))
        assertEquals(true, isFolder("day2.json", folders = listOf("day1.json")))
    }

    @Test
    fun `beside both, they don't count`() {
        assertEquals(true, isFolder("part 3", files = listOf("part 1"), folders = listOf("part 2")))
        assertEquals(false, isFolder("c.json", files = listOf("a.json"), folders = listOf("b.json")))
    }

    @Test
    fun `an empty folder named like a file can't be told`() {
        // Pixeldrain's own sample: folder2.json is an empty folder
        assertEquals(false, isFolder("folder2.json", files = listOf("file2.txt")))
    }
}
