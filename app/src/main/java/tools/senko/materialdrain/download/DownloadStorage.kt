package tools.senko.materialdrain.download

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tools.senko.materialdrain.settings.AppSettings
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream
import tools.senko.materialdrain.R

private const val TAG = "DownloadStorage"

/** Where the entries of unfinished downloads kept for a retry are listed (see DownloadManager.PartialDownload). */
private const val PARTIAL_DOWNLOADS_PREFS = "partial_downloads"
private const val PARTIAL_DOWNLOADS_KEY = "entries"

/** How many names a download tries when its own is taken, before MediaStore names it (see insertDownloadEntry). */
private const val MAX_NAME_TRIES = 100

/**
 * The name a download tries next when [name] is taken in Downloads: the number in brackets at the end of the part before
 * the first dot one up, or " (1)" put there when it has none. "senko.jpg" becomes "senko (1).jpg", "senko (2).jpg"
 * "senko (3).jpg", "archive.tar.gz" "archive (1).tar.gz". Brackets anywhere else ("a (2) b.jpg") are left alone, and a
 * dot the name starts with (".bashrc") isn't the first.
 */
internal fun nextDuplicateName(name: String): String {
    val dot = name.indexOf('.', startIndex = 1).let { if (it < 0) name.length else it }
    val base = name.substring(0, dot)
    val extensions = name.substring(dot)
    val number = DUPLICATE_NUMBER.find(base)
    val next = number?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it < Long.MAX_VALUE }?.plus(1)
    return if (number != null && next != null) base.substring(0, number.range.first) + "($next)" + extensions else "$base (1)$extensions"
}

private val DUPLICATE_NUMBER = Regex("""\((\d+)\)$""")

/**
 * [name] with the characters MediaStore doesn't allow in a file name (those FAT doesn't) replaced by "_", as MediaStore
 * would: the name tried is then the name saved, unless it's taken.
 */
internal fun validFileName(name: String): String =
    name.map { if (it.code < 0x20 || it.code == 0x7F || it in "\"*/:<>?\\|") '_' else it }.joinToString("")

/**
 * The downloads' files on the device: their entries in Downloads (MediaStore), and the unfinished ones kept there for a
 * retry, which are deleted with the next start of the app ([scope]).
 */
internal class DownloadStorage(private val application: Application, private val appSettings: AppSettings, scope: CoroutineScope) {

    /** The entries of unfinished downloads, kept until they're finished or deleted: a run that ends first leaves them behind */
    private val partialPrefs = application.getSharedPreferences(PARTIAL_DOWNLOADS_PREFS, Context.MODE_PRIVATE)

    init {
        // Left by a run before this one: nothing goes on from them any more
        val left = partialPrefs.getStringSet(PARTIAL_DOWNLOADS_KEY, emptySet()).orEmpty()
        if (left.isNotEmpty()) scope.launch(Dispatchers.IO) { left.forEach { forgetPartial(Uri.parse(it), delete = true) } }
    }

    fun rememberPartial(uri: Uri) = synchronized(partialPrefs) {
        val now = partialPrefs.getStringSet(PARTIAL_DOWNLOADS_KEY, emptySet()).orEmpty()
        partialPrefs.edit().putStringSet(PARTIAL_DOWNLOADS_KEY, now + uri.toString()).apply()
    }

    /** No longer kept for a retry: finished, or (with [delete]) given up, its unfinished file deleted. */
    fun forgetPartial(uri: Uri, delete: Boolean) {
        synchronized(partialPrefs) {
            val now = partialPrefs.getStringSet(PARTIAL_DOWNLOADS_KEY, emptySet()).orEmpty()
            if (uri.toString() in now) partialPrefs.edit().putStringSet(PARTIAL_DOWNLOADS_KEY, now - uri.toString()).apply()
        }
        if (delete) runCatching { application.contentResolver.delete(uri, null, null) }
    }

    /** How much of the unfinished download at [uri] is there, or null when its entry is gone. */
    fun partialSize(uri: Uri): Long? =
        runCatching { application.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull()

    /** The entry in Downloads for a new download, see [insertDownloadEntry], and what writes to it; nulls when it can't be made. */
    suspend fun prepareDownloadTargetUriAndStream(fileName: String, folder: String?): Pair<Uri?, OutputStream?> {
        return withContext(Dispatchers.IO) {
            val context = application.applicationContext
            val contentResolver = context.contentResolver
            var outputStream: OutputStream? = null
            var uri: Uri? = null
            try {
                uri = insertDownloadEntry(contentResolver, fileName, folder)
                uri?.let {
                    val rawOutputStream = contentResolver.openOutputStream(it)
                    if (rawOutputStream != null) {
                        outputStream = BufferedOutputStream(rawOutputStream, DOWNLOAD_WRITE_BUFFER_BYTES)
                    } else {
                        Log.e(TAG, "ContentResolver.openOutputStream returned null for $uri")
                    }
                }
                if (outputStream == null && uri != null) {
                    contentResolver.delete(uri, null, null)
                    uri = null
                    throw IOException(application.getString(R.string.files_failed_to_open_output_stream, uri))
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to prepare download target for '$fileName': ${e.message}", e)
                uri?.let { contentResolver.delete(it, null, null) }
                return@withContext null to null
            }
            uri to outputStream
        }
    }

    /**
     * Makes the entry in Downloads that a download is written to, named [fileName], or when that's taken the next name of
     * [nextDuplicateName]. MediaStore would pick its own for a name that's taken, but puts the number after the last dot
     * ("archive.tar (1).gz") and adds one to a name with a number already ("senko (2) (1).jpg"). Whether a name is taken
     * can't be asked beforehand, as the app doesn't see the files other apps put in Downloads; so each name is tried, and
     * an entry MediaStore renamed is deleted for the next name. After [MAX_NAME_TRIES] MediaStore's own name is kept.
     */
    private fun insertDownloadEntry(contentResolver: ContentResolver, fileName: String, folder: String?): Uri? {
        var candidate = validFileName(fileName)
        repeat(MAX_NAME_TRIES) {
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, downloadEntryValues(candidate, folder)) ?: return null
            val savedName = displayNameOf(contentResolver, uri)
            // Renamed for a name that's taken: MediaStore added " (n)" to it. Kept when it changed it otherwise, e.g. cut
            // off a name too long, which another try wouldn't change
            if (savedName == null || savedName == candidate || savedName.length <= candidate.length) return uri
            contentResolver.delete(uri, null, null)
            candidate = nextDuplicateName(candidate)
        }
        return contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, downloadEntryValues(validFileName(fileName), folder))
    }

    /**
     * What the entry in Downloads is made with: its name, its type, and where it goes, which is under the app's own
     * folder there when that's chosen, and in [folder] under that (the folders of a downloaded folder, "Photos/2026").
     */
    private fun downloadEntryValues(fileName: String, folder: String?) = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
        // The type of the name's extension, never the host's: when the extension doesn't match the type MediaStore adds
        // the type's own (a .rmbak the host calls a zip became .rmbak.zip). An unknown extension gets the generic type
        put(MediaStore.MediaColumns.MIME_TYPE, downloadedFileMimeType(fileName).takeIf { it != "*/*" } ?: "application/octet-stream")
        // Download itself, or its folder of the app's own (Files and transfers, Download folder)
        val base = if (appSettings.downloadSubfolder.value) "${Environment.DIRECTORY_DOWNLOADS}/$DOWNLOAD_SUBFOLDER" else Environment.DIRECTORY_DOWNLOADS
        val inside = folder?.split('/')?.filter { it.isNotBlank() }?.joinToString("/") { validFileName(it) }.orEmpty()
        put(MediaStore.MediaColumns.RELATIVE_PATH, if (inside.isEmpty()) base else "$base/$inside")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }

    /** The name MediaStore gave the entry at [uri], which is still pending (only its owner sees it, and only when asked). */
    private fun displayNameOf(contentResolver: ContentResolver, uri: Uri): String? {
        val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
        val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            contentResolver.query(uri, projection, Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE) }, null)
        } else {
            @Suppress("DEPRECATION")
            contentResolver.query(MediaStore.setIncludePending(uri), projection, null, null, null)
        }
        return cursor?.use { if (it.moveToFirst()) it.getString(0) else null }
    }

    /** Shows the finished download at [uri] to the other apps, or without [success] deletes it. */
    suspend fun finalizeMediaStoreEntry(uri: Uri, success: Boolean) {
        withContext(Dispatchers.IO) {
            val context = application.applicationContext
            val contentResolver = context.contentResolver
            if (success) {
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                try {
                    contentResolver.update(uri, contentValues, null, null)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to clear IS_PENDING flag for $uri: ${e.message}", e)
                }
            } else {
                try {
                    contentResolver.delete(uri, null, null)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to delete MediaStore entry $uri after failed download/cancellation: ${e.message}", e)
                }
            }
        }
    }
}
