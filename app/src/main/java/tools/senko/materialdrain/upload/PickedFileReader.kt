package tools.senko.materialdrain.upload

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap // Added for video thumbnail
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import android.system.OsConstants
import android.system.Os
import androidx.core.graphics.drawable.toBitmap
import java.io.BufferedReader
import java.io.ByteArrayOutputStream // Added for video thumbnail
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import tools.senko.materialdrain.text.isTextFile
import tools.senko.materialdrain.util.readContentUriInfo
import tools.senko.materialdrain.R
import tools.senko.materialdrain.ui.media.MediaCovers

private const val TAG = "PickedFileReader"
private const val TEXT_PREVIEW_MAX_LENGTH = 4096 // Max 4KB for text preview
private const val VIDEO_THUMBNAIL_QUALITY = 75 // JPEG quality for video thumbnails
private const val VIDEO_THUMBNAIL_TARGET_TIME_US = 1_000_000L // 1 second for thumbnail
private const val VIDEO_THUMBNAIL_PX = 512 // Longest side a video thumbnail is decoded at, about as big as it's shown
private const val APK_ICON_SIZE_PX = 192 // APK icons are drawn at this size for the preview

/** Reads the picked file's name, size and type, and what its preview shows. What can't be read is left out and told in its detailsError. */
internal fun readPickedFile(uri: Uri, context: Context): PickedFile {
    var newFileName: String? = null
    var newFileSizeBytes: Long? = null
    var newMimeType: String? = null
    var newTextContent: String? = null
    var newErrorMessage: String? = null

    var newAudioDurationMillis: Long? = null
    var newAudioBitrate: Int? = null
    var newAudioArtist: String? = null
    var newAudioAlbum: String? = null
    var newAudioAlbumArt: ByteArray? = null

    var newVideoThumbnail: ByteArray? = null
    var newVideoDurationMillis: Long? = null

    var newPdfPageCount: Int? = null
    var newApkVersionName: String? = null
    var newApkPackageName: String? = null
    var newApkIcon: ByteArray? = null

    try {
        newMimeType = context.contentResolver.getType(uri)
        // Either may be missing: an app's provider needn't give them
        val info = readContentUriInfo(context, uri)
        newFileName = info.displayName
        newFileSizeBytes = info.sizeBytes

        if (isTextFile(newFileName.orEmpty(), newMimeType)) {
            try {
                context.contentResolver.openInputStream(uri)?.use { inputStream ->
                    BufferedReader(InputStreamReader(inputStream)).use { reader ->
                        val charBuffer = CharArray(TEXT_PREVIEW_MAX_LENGTH)
                        val bytesRead = reader.read(charBuffer)
                        if (bytesRead > 0) {
                            newTextContent = String(charBuffer, 0, bytesRead)
                        }
                    }
                }
            } catch (e: IOException) {
                Log.e(TAG, "Error reading text content for preview: ${e.message}", e)
                newErrorMessage = (newErrorMessage ?: "") + context.getString(R.string.upload_could_not_read_file_for)
            }
        }

        if (newMimeType?.startsWith("audio/") == true) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let {
                    newAudioDurationMillis = it
                }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()?.let {
                    newAudioBitrate = it
                }
                newAudioArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                newAudioAlbum = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                // Scaled down as it's read: the cover in the file is often a few MB, and each picked song would keep it whole
                newAudioAlbumArt = retriever.embeddedPicture?.let { runCatching { MediaCovers.scaled(it) }.getOrNull() }
            } catch (e: Exception) {
                Log.e(TAG, "Error extracting audio metadata: ${e.message}", e)
                newErrorMessage = (newErrorMessage ?: "") + context.getString(R.string.upload_could_not_retrieve_audio_metadata)
            } finally {
                retriever.release()
            }
        }

        if (newMimeType?.startsWith("video/") == true) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                newVideoDurationMillis = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                // A frame a second in, else the file's own cover picture, else the very first frame
                // Decoded at the thumbnail's size: a frame of a 4K video is some 33 MB as a full bitmap
                val bitmap = retriever.getScaledFrameAtTime(VIDEO_THUMBNAIL_TARGET_TIME_US, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, VIDEO_THUMBNAIL_PX, VIDEO_THUMBNAIL_PX)
                    ?: retriever.primaryImage
                    ?: retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, VIDEO_THUMBNAIL_PX, VIDEO_THUMBNAIL_PX)
                bitmap?.let {
                    val baos = ByteArrayOutputStream()
                    it.compress(Bitmap.CompressFormat.JPEG, VIDEO_THUMBNAIL_QUALITY, baos)
                    newVideoThumbnail = baos.toByteArray()
                    it.recycle()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error extracting video metadata/thumbnail: ${e.message}", e)
                newErrorMessage = (newErrorMessage ?: "") + context.getString(R.string.upload_could_not_retrieve_video_metadata)
            } finally {
                retriever.release()
            }
        }

        if (newMimeType == "application/pdf") {
            var pfd: ParcelFileDescriptor? = null
            var renderer: PdfRenderer? = null
            try {
                pfd = context.contentResolver.openFileDescriptor(uri, "r")
                pfd?.let {
                    renderer = PdfRenderer(it)
                    newPdfPageCount = renderer.pageCount
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error getting PDF page count: ${e.message}", e)
                newErrorMessage = (newErrorMessage ?: "") + context.getString(R.string.upload_could_not_retrieve_pdf_details)
            } finally {
                renderer?.close()
                pfd?.close()
            }
        }

        if (newMimeType == "application/vnd.android.package-archive") {
            var tempApkFile: File? = null
            var descriptor: ParcelFileDescriptor? = null
            try {
                // PackageManager needs a file path. A file opened from the URI has one of its own (/proc/self/fd/…),
                // so the APK (often hundreds of MB) needn't be copied; only one which isn't a real file (a stream
                // an app writes as it's read) is copied to the cache first
                val apkPath = if (uri.scheme == "content") {
                    descriptor = context.contentResolver.openFileDescriptor(uri, "r")
                    val opened = descriptor?.let { "/proc/self/fd/${it.fd}" }
                    if (opened != null && runCatching { OsConstants.S_ISREG(Os.fstat(descriptor.fileDescriptor).st_mode) }.getOrDefault(false)) {
                        opened
                    } else {
                        tempApkFile = File(context.cacheDir, "temp_apk_preview_${System.currentTimeMillis()}.apk")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(tempApkFile).use { output -> input.copyTo(output) }
                        }
                        tempApkFile.absolutePath
                    }
                } else {
                    uri.path // Already a file path
                }

                apkPath?.let {
                    val pm = context.packageManager
                    val packageInfo: PackageInfo? = pm.getPackageArchiveInfo(it, PackageManager.GET_META_DATA)
                    if (packageInfo != null) {
                        newApkVersionName = packageInfo.versionName
                        newApkPackageName = packageInfo.packageName
                        packageInfo.applicationInfo?.let { appInfo ->
                            // Necessary for getApplicationIcon to work with an archive file
                            appInfo.sourceDir = apkPath
                            appInfo.publicSourceDir = apkPath
                            // Most apps have an adaptive icon rather than a plain bitmap one: toBitmap draws either.
                            // PNG keeps the transparency around the icon, which JPEG would fill with black.
                            val bitmap = pm.getApplicationIcon(appInfo).toBitmap(APK_ICON_SIZE_PX, APK_ICON_SIZE_PX)
                            val baos = ByteArrayOutputStream()
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)
                            newApkIcon = baos.toByteArray()
                        }
                    } else {
                        newErrorMessage = (newErrorMessage ?: "") + context.getString(R.string.upload_could_not_parse_apk_details)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error extracting APK info: ${e.message}", e)
                newErrorMessage = (newErrorMessage ?: "") + context.getString(R.string.upload_could_not_retrieve_apk_details)
            } finally {
                descriptor?.close()
                tempApkFile?.delete()
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Error querying file details: ${e.message}", e)
        newFileName = context.getString(R.string.upload_error_reading_file)
        newFileSizeBytes = null
        newMimeType = null
        newErrorMessage = (newErrorMessage ?: "") + context.getString(R.string.upload_error_accessing_file_details)
    }

    // Each of the details is only read for its own type, so the others are still null here
    return PickedFile(
        uri = uri,
        name = newFileName,
        sizeBytes = newFileSizeBytes,
        mimeType = newMimeType,
        detailsError = newErrorMessage?.trim(),
        textContent = newTextContent,
        audioDurationMillis = newAudioDurationMillis,
        audioBitrate = newAudioBitrate,
        audioArtist = newAudioArtist,
        audioAlbum = newAudioAlbum,
        audioAlbumArt = newAudioAlbumArt,
        videoThumbnail = newVideoThumbnail,
        videoDurationMillis = newVideoDurationMillis,
        pdfPageCount = newPdfPageCount,
        apkVersionName = newApkVersionName,
        apkPackageName = newApkPackageName,
        apkIcon = newApkIcon
    )
}
