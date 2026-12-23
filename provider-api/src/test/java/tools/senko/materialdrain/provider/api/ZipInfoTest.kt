package tools.senko.materialdrain.provider.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The answers of ?zip_info, as the Pixeldrain API gave them for real archives. */
class ZipInfoTest {

    // A test.7z with test/file1.txt and test/folder1/{file2.txt, folder2.json}
    private val sevenZip =
        """{"size":351,"children":{"test":{"size":351,"children":{"file1.txt":{"size":323},"folder1":{"size":28,"children":{"file2.txt":{"size":28},"folder2.json":{"size":0}}}}}}}"""

    private val entries = (ZipInfo.entries(sevenZip) as ApiResponse.Success).data.associateBy { it.path }

    @Test
    fun `everything in the archive is listed with its path and size`() {
        assertEquals(setOf("test", "test/file1.txt", "test/folder1", "test/folder1/file2.txt", "test/folder1/folder2.json"), entries.keys)
        assertEquals(323L, entries.getValue("test/file1.txt").size)
        assertEquals(28L, entries.getValue("test/folder1/file2.txt").size)
    }

    @Test
    fun `what has children is a folder and what has a size is a file`() {
        assertEquals(true, entries.getValue("test/folder1").isDirectory)
        assertEquals(false, entries.getValue("test/file1.txt").isDirectory)
    }

    @Test
    fun `an empty folder written without children could be a file too`() {
        // Exactly as the API gave it: folder2.json is an empty folder, without "children"
        assertEquals(null, entries.getValue("test/folder1/folder2.json").isDirectory)
    }

    @Test
    fun `a password protected archive gives its reason`() {
        val answer = """{"success":false,"value":"invalid_zip_file","message":"This file is not a valid zip file"}"""
        val error = ZipInfo.entries(answer) as ApiResponse.Error
        assertEquals("invalid_zip_file", error.error.code)
        assertEquals("This archive is either not valid or has a password.", error.error.message)
    }

    @Test
    fun `an answer which is not json is an error, not a crash`() {
        assertTrue(ZipInfo.entries("<html>oops</html>") is ApiResponse.Error)
    }
}
