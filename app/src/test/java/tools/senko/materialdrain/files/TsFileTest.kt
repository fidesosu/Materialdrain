package tools.senko.materialdrain.files

import org.junit.Assert.assertEquals
import org.junit.Test
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageRef

/** ".ts" is both TypeScript and an MPEG recording: told apart by size (see tsIsVideo). */
class TsFileTest {
    private fun type(size: Long?, reported: String? = null) =
        StorageNode(StorageRef(path = "a.ts"), "a.ts", isDirectory = false, size = size, mimeType = reported).previewMimeType()

    @Test
    fun smallOnesAreCode() {
        assertEquals("text/plain", type(4_000))
        assertEquals("text/plain", type(null))
        assertEquals("text/plain", type(4_000, "application/octet-stream"))
        assertEquals("text/plain", type(4_000, "video/mp2t"))
    }

    @Test
    fun bigOnesAreVideo() {
        assertEquals("video/mp2t", type(50_000_000))
    }

    @Test
    fun aUsefulTypeOfTheHostStays() {
        assertEquals("application/typescript", type(50_000_000, "application/typescript"))
    }
}
