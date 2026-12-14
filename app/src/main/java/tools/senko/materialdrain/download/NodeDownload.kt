package tools.senko.materialdrain.download

import tools.senko.materialdrain.provider.api.ErrorCodes
import android.content.res.Resources
import java.io.FilterOutputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import tools.senko.materialdrain.provider.api.ApiResponse
import tools.senko.materialdrain.provider.api.ArchiveEntryDetails
import tools.senko.materialdrain.provider.api.ProviderError
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageProvider
import tools.senko.materialdrain.provider.api.StorageRef
import tools.senko.materialdrain.provider.api.ZipDownloadDetails
import tools.senko.materialdrain.provider.api.ZipDownloadEntry
import tools.senko.materialdrain.R
import tools.senko.materialdrain.archive.archivesOf

/**
 * The extensions of files which are compressed already (pictures, videos, songs, archives): zipped on the device, they
 * are only stored, as compressing them again would take time and save next to nothing.
 */
private val STORED_EXTENSIONS = setOf(
    "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "avif",
    "mp4", "mkv", "webm", "mov", "avi", "m4v",
    "mp3", "m4a", "aac", "ogg", "opus", "flac",
    "zip", "7z", "rar", "gz", "xz", "bz2", "zst", "apk", "jar"
)

/** Reads the file from [provider] into [outputStream], as the file id or the path it has. */
internal suspend fun downloadNode(
    provider: StorageProvider,
    node: StorageNode,
    outputStream: OutputStream,
    resources: Resources,
    onProgress: (Long, Long?) -> Unit
): ApiResponse<Long> {
    // A zip of several things of the host: made by the host, or here as they're downloaded
    (node.richDetails as? ZipDownloadDetails)?.let { zip ->
        if (!zip.hostMade) return zipOnDevice(provider, zip.entries, outputStream, resources, onProgress)
        val browse = provider.browse
            ?: return ApiResponse.Error(ProviderError(ErrorCodes.NOT_SUPPORTED, resources.getString(R.string.files_this_host_can_t_download)))
        return browse.downloadFolderArchive(zip.folderPath.orEmpty(), outputStream, onProgress)
    }
    // A file inside an archive is read from the archive
    (node.richDetails as? ArchiveEntryDetails)?.let { entry ->
        // There's nothing to read of an empty one, which may be an empty folder the host only lists like a file (see
        // looksLikeFolder): asking for that would fail
        if (node.size == 0L) {
            onProgress(0L, 0L)
            return ApiResponse.Success(0L)
        }
        val archives = archivesOf(provider, resources)
            ?: return ApiResponse.Error(ProviderError(ErrorCodes.NOT_SUPPORTED, resources.getString(R.string.files_this_host_can_t_look)))
        return archives.read(entry.archive, entry.entryPath, outputStream, onProgress)
    }
    val id = node.ref.id
    return if (id != null) {
        val store = provider.fileStore
            ?: return ApiResponse.Error(ProviderError(ErrorCodes.NOT_SUPPORTED, resources.getString(R.string.files_this_host_can_t_download_2)))
        // Several ids joined by commas (see DownloadManager.downloadAsZip) are one archive; file ids never contain commas
        if (',' in id) {
            store.downloadArchive(id.split(',').map { StorageRef(id = it) }, outputStream, onProgress)
        } else {
            store.download(StorageRef(id = id), outputStream, onProgress)
        }
    } else {
        val browse = provider.browse
            ?: return ApiResponse.Error(ProviderError(ErrorCodes.NOT_SUPPORTED, resources.getString(R.string.files_this_host_can_t_download_3)))
        browse.download(node.ref.path, outputStream, onProgress)
    }
}

/**
 * Downloads [entries] one after another into one zip archive written to [outputStream], each at its path in it (an
 * entry without a file is an empty folder). Nothing is kept on the device meanwhile: each file goes straight into the
 * archive. The progress is the bytes of all the files so far, against all of theirs when every size is known.
 */
private suspend fun zipOnDevice(
    provider: StorageProvider,
    entries: List<ZipDownloadEntry>,
    outputStream: OutputStream,
    resources: Resources,
    onProgress: (Long, Long?) -> Unit
): ApiResponse<Long> {
    val files = entries.mapNotNull { it.node }
    val total = files.takeIf { list -> list.all { it.size != null } }?.sumOf { it.size ?: 0L }
    // The archive writes into the download's stream, which its caller closes; and a host closing the stream it's given
    // mustn't close the archive
    val zip = ZipOutputStream(KeptOpen(outputStream))
    var done = 0L
    // Closed however it ends, for the compressor it holds; a failed zip's file is deleted by the download anyway
    try {
        for (entry in entries) {
            val node = entry.node
            if (node == null) {
                zip.putNextEntry(ZipEntry(entry.path.trimEnd('/') + "/"))
                zip.closeEntry()
                continue
            }
            val extension = node.name.substringAfterLast('.', "").lowercase()
            zip.setLevel(if (extension in STORED_EXTENSIONS) Deflater.NO_COMPRESSION else Deflater.BEST_SPEED)
            zip.putNextEntry(ZipEntry(entry.path))
            val before = done
            when (val response = downloadNode(provider, node, KeptOpen(zip), resources) { read, _ -> onProgress(before + read, total) }) {
                is ApiResponse.Success -> done += response.data
                is ApiResponse.Error -> return ApiResponse.Error(response.error.copy(message = "${node.name}: ${response.error.message}"))
            }
            zip.closeEntry()
        }
    } finally {
        // Writes what's left of the archive, then only flushes the stream under it (see KeptOpen)
        runCatching { zip.close() }
    }
    return ApiResponse.Success(done)
}

/** Writes through to [out], but leaves it open when it's closed itself. */
private class KeptOpen(out: OutputStream) : FilterOutputStream(out) {
    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
    override fun close() = flush()
}

/**
 * [entries] at paths of their own in a zip: a second file of the same name in one folder gets the next free name, as a
 * download does in Downloads (see nextDuplicateName); a zip can't hold two entries at one path.
 */
internal fun withFreePaths(entries: List<ZipDownloadEntry>): List<ZipDownloadEntry> {
    val taken = HashSet<String>()
    return entries.map { entry ->
        val folder = entry.path.substringBeforeLast('/', "")
        var name = entry.path.substringAfterLast('/')
        fun path() = if (folder.isEmpty()) name else "$folder/$name"
        while (!taken.add(path().lowercase())) name = nextDuplicateName(name)
        entry.copy(path = path())
    }
}
