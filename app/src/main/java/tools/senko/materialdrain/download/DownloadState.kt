package tools.senko.materialdrain.download

import android.net.Uri
import android.provider.MediaStore
import tools.senko.materialdrain.files.key

enum class DownloadStatus {
    PENDING,
    DOWNLOADING,
    COMPLETED,
    FAILED,
    /** Stopped by the user; nothing was saved. */
    CANCELLED
}

data class FileDownloadState(
    val fileId: String,
    val fileName: String,
    val totalBytes: Long?,
    val downloadedBytes: Long = 0L,
    val progressFraction: Float = 0f,
    val bytesPerSecond: Long = 0L,
    val etaSeconds: Long? = null,
    val status: DownloadStatus = DownloadStatus.PENDING,
    val message: String? = null, // For individual success/error messages
    val targetUri: Uri? = null // To store the MediaStore URI
)

/**
 * A batch of files downloaded one after another. [doneBytes] are the bytes of the files finished so far; [totalBytes] is
 * null when a file's size is unknown, then the batch shows how many files are done but no percentage.
 */
data class DownloadBatch(
    val totalFiles: Int,
    val doneFiles: Int = 0,
    val totalBytes: Long?,
    val doneBytes: Long = 0L
)

/**
 * The downloads, by node key, and the batch they belong to (null when no batch runs). Kept apart from the screens' UI
 * states: it changes with every progress tick, and the screens which don't show the progress shouldn't redraw for those.
 */
data class DownloadsState(
    val active: Map<String, FileDownloadState> = emptyMap(),
    val batch: DownloadBatch? = null
) {
    /** Whether a download is waiting or running. */
    val isDownloading: Boolean
        get() = batch != null || active.values.any { it.status == DownloadStatus.PENDING || it.status == DownloadStatus.DOWNLOADING }
}

/** How several things are downloaded: each file on its own (folders made again in Download), or all in one zip. */
enum class DownloadStyle { SEPARATELY, ZIP }

/**
 * A download of folders big enough to be asked about first (see DownloadManager.downloadItems): [title] is what's
 * downloaded, with its [fileCount] files of [totalBytes] (null when a size isn't known).
 */
data class DownloadConfirmation(
    val title: String,
    val fileCount: Int,
    val totalBytes: Long?,
    val style: DownloadStyle,
    internal val start: () -> Unit
)
