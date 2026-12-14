package tools.senko.materialdrain.upload

import android.graphics.Bitmap // Added for video thumbnail
import android.net.Uri
import java.io.ByteArrayOutputStream // Added for video thumbnail
import tools.senko.materialdrain.settings.AppSettings

enum class UploadItemStatus { PENDING, UPLOADING, DONE, FAILED }

data class UploadItem(
    val id: Int,
    val uri: Uri,
    val name: String,
    val sizeBytes: Long?,
    val mimeType: String?,
    /** When the file was last changed on the device, for uploading in that order (AppSettings.uploadInModifiedOrder) */
    val lastModifiedMillis: Long? = null,
    val status: UploadItemStatus = UploadItemStatus.PENDING,
    val uploadedBytes: Long = 0L,
    val fileId: String? = null,
    val errorMessage: String? = null
)

/**
 * [items] in the order they were last changed, oldest first, so the newest goes up last and is at the top of a list
 * ordered by upload. Files whose date isn't known go after the rest, in the order they were picked; files changed at
 * the same moment also keep that order.
 */
internal fun inModifiedOrder(items: List<UploadItem>): List<UploadItem> =
    items.sortedBy { it.lastModifiedMillis ?: Long.MAX_VALUE }

/**
 * The one file picked for upload, with what its preview shows. Which of the details are filled depends on its type:
 * the audio ones for audio, the video ones for video, and so on.
 *
 * Not a data class: it holds pictures as byte arrays, which a data class would only compare by reference anyway. One is
 * made per pick and never changed, so comparing by identity is right.
 */
class PickedFile(
    val uri: Uri,
    val name: String?,
    val sizeBytes: Long?,
    val mimeType: String?,
    /** What couldn't be read of it for the preview (its text, the album, the video frame...), shown under it */
    val detailsError: String? = null,
    val textContent: String? = null,
    // Audio
    val audioDurationMillis: Long? = null,
    val audioBitrate: Int? = null,
    val audioArtist: String? = null,
    val audioAlbum: String? = null,
    val audioAlbumArt: ByteArray? = null,
    // Video
    val videoThumbnail: ByteArray? = null,
    val videoDurationMillis: Long? = null,
    // PDF
    val pdfPageCount: Int? = null,
    // APK
    val apkVersionName: String? = null,
    val apkPackageName: String? = null,
    val apkIcon: ByteArray? = null
)

data class UploadUiState(
    val isLoading: Boolean = false,
    val uploadResult: UploadResult? = null,
    // A failure of the upload itself, shown as a dialog
    val errorMessage: String? = null,
    // Pixeldrain needs the login to upload and there is none: the app asks for it (see App.kt)
    val apiKeyMissing: Boolean = false,
    val uploadTotalSizeBytes: Long? = null,
    val uploadedBytes: Long = 0L,
    val uploadSpeedBytesPerSec: Long = 0L,
    val uploadEtaSeconds: Long? = null,
    // Multi-file selection (used when more than one file is picked)
    val queuedItems: List<UploadItem> = emptyList(),
    val textToUpload: String = "",
    // A single picked file (more than one go to queuedItems)
    val pickedFile: PickedFile? = null
) {
    val hasUploadable: Boolean
        get() = pickedFile != null || textToUpload.isNotBlank() ||
            queuedItems.any { it.status == UploadItemStatus.PENDING || it.status == UploadItemStatus.FAILED }
}

/** The outcome of one upload, the same for every host. */
data class UploadResult(val success: Boolean, val id: String? = null, val message: String? = null)
