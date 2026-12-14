package tools.senko.materialdrain.archive

import tools.senko.materialdrain.provider.api.ArchiveEntryDetails
import tools.senko.materialdrain.provider.api.StorageNode
import java.io.File
import java.security.MessageDigest
import tools.senko.materialdrain.files.key

/** The most of a picture, song or video inside an archive that's read for its preview; a bigger one can only be downloaded. */
internal const val MAX_ARCHIVE_PREVIEW_BYTES = 512L * 1024 * 1024

/**
 * Copies of the pictures, songs and videos inside archives whose details were opened, in [folder] (of the app's cache): a
 * file in an archive has no address to show or play it from, so it's read out of it first. The ones opened longest ago
 * make room for new ones, so that all of them together stay under [maxBytes].
 *
 * Only for as long as the app runs: an archive can have been replaced by another one since.
 */
internal class ArchiveFileCache(private val folder: File, private val maxBytes: Long = MAX_ARCHIVE_PREVIEW_BYTES) {

    private var emptied = false

    /**
     * Where the copy of [node], a file inside an archive on [hostId], is or will be. Its name is made here, with nothing
     * of the archive's in it but a plain extension (which the players go by): what's in an archive can be called anything.
     */
    fun fileFor(hostId: String, node: StorageNode): File {
        val entry = node.richDetails as? ArchiveEntryDetails
        val key = listOf(hostId, entry?.archive?.path, entry?.archive?.id, entry?.entryPath, node.size).joinToString("\n")
        val name = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
        val extension = node.name.substringAfterLast('.', "").lowercase().takeIf { EXTENSION.matches(it) }
        return File(folder, if (extension == null) name else "$name.$extension")
    }

    /** The copy at [file] if it's there, kept longer for being opened again. */
    @Synchronized
    fun opened(file: File): Boolean {
        emptyOnce()
        if (!file.isFile || file.length() == 0L) return false
        file.setLastModified(System.currentTimeMillis())
        return true
    }

    /** Makes room for [bytes] more by deleting the copies opened longest ago, but not [keep]. */
    @Synchronized
    fun makeRoom(bytes: Long, keep: File? = null) {
        emptyOnce()
        folder.mkdirs()
        val copies = folder.listFiles().orEmpty().filter { it != keep }.sortedByDescending { it.lastModified() }
        var left = maxBytes - bytes - (keep?.length() ?: 0L)
        for (copy in copies) {
            left -= copy.length()
            if (left < 0) copy.delete()
        }
    }

    /** What's left of the last time the app ran. */
    private fun emptyOnce() {
        if (emptied) return
        emptied = true
        folder.listFiles()?.forEach { it.delete() }
    }

    private companion object {
        val EXTENSION = Regex("[a-z0-9]{1,8}")
    }
}
