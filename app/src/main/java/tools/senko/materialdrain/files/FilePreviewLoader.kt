package tools.senko.materialdrain.files

import kotlinx.coroutines.isActive
import androidx.annotation.StringRes
import android.app.Application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.cancellation.CancellationException
import tools.senko.materialdrain.provider.api.ApiResponse
import tools.senko.materialdrain.provider.api.ProviderError
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageProvider
import tools.senko.materialdrain.util.formatSize
import tools.senko.materialdrain.R
import tools.senko.materialdrain.archive.ArchiveFileCache
import tools.senko.materialdrain.archive.MAX_ARCHIVE_PREVIEW_BYTES
import tools.senko.materialdrain.archive.isInArchive
import tools.senko.materialdrain.download.downloadNode
import tools.senko.materialdrain.text.isTextFile
import kotlinx.coroutines.CoroutineScope

internal const val MAX_TEXT_PREVIEW_FETCH_SIZE_BYTES = 1 * 1024 * 1024 // 1MB
private const val MAX_TEXT_PREVIEW_DISPLAY_LENGTH = 8 * 1024 // 8KB

/** The most of a text that's loaded when it's asked for anyway, past [MAX_TEXT_PREVIEW_FETCH_SIZE_BYTES] (see FilesViewModel.loadWholeText). */
internal const val MAX_TEXT_LOAD_ANYWAY_BYTES = 16 * 1024 * 1024

/** Passes at most [limit] bytes on to [target]: writing more stops the copy with an IOException, and sets [overflowed]. */
private class LimitedOutputStream(target: OutputStream, private val limit: Long) : FilterOutputStream(target) {
    @Volatile
    var overflowed = false
        private set
    private var written = 0L

    override fun write(b: Int) {
        ensureRoom(1)
        out.write(b)
    }

    // FilterOutputStream's own would pass an array on one byte at a time
    override fun write(b: ByteArray, off: Int, len: Int) {
        ensureRoom(len)
        out.write(b, off, len)
    }

    private fun ensureRoom(len: Int) {
        if (written + len > limit) {
            overflowed = true
            throw IOException("More than $limit bytes")
        }
        written += len
    }
}

/** Where PDFs are kept for their preview, in the app's cache, and how many of them. */
private const val PDF_CACHE_FOLDER = "pdf-preview"
private const val PDF_CACHE_KEPT = 5

/** The most of a PDF that's loaded for its preview: Android draws the pages from a whole file on the device. */
internal const val MAX_PDF_PREVIEW_BYTES = 64L * 1024 * 1024

/** The most that's copied into the app for a preview without being asked for: a bigger file waits for a tap (see FileCopyState.Large). */
private const val MAX_AUTO_LOAD_BYTES = 16L * 1024 * 1024

/**
 * Loads what the details of a file preview it with, into [state]: its text, the copy a PDF's pages are drawn from, and the
 * copy of a picture, song or video inside an archive. What loads for one file is stopped when another is opened ([clear],
 * or the same kind of preview loaded for it).
 */
internal class FilePreviewLoader(
    private val application: Application,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<FilesUiState>,
    private val provider: () -> StorageProvider,
    private val hostId: () -> String
) {
    private var textJob: Job? = null
    private var pdfJob: Job? = null
    private var archiveMediaJob: Job? = null

    private val archiveFiles = ArchiveFileCache(File(application.cacheDir, "archive-files"))

    /** Stops what's loading and forgets what was loaded, for the next file. */
    fun clear() {
        textJob?.cancel()
        pdfJob?.cancel()
        archiveMediaJob?.cancel()
        state.update {
            it.copy(
                isLoadingTextPreview = false,
                textPreviewContent = null, textPreviewFullContent = null,
                textPreviewErrorMessage = null, textPreviewCanLoadAnyway = false,
                pdfPreview = null,
                archiveMedia = null
            )
        }
    }

    /**
     * Loads a PDF into the app's cache for its preview: Android draws a PDF's pages from a file on the device (see
     * PdfPreview). One already there from before is used again; the cache holds only the last few, see [trimPdfCache].
     * A big one waits to be [asked] for, see [loadCopy].
     */
    fun loadPdf(node: StorageNode, asked: Boolean = false) {
        pdfJob?.cancel()
        fun show(copy: FileCopyState?) = state.update { it.copy(pdfPreview = copy) }
        if (!isPdf(node.name, node.previewMimeType())) return show(null)
        val folder = File(application.cacheDir, PDF_CACHE_FOLDER)
        // By host and file, and its size and date, so a changed file isn't shown from an older copy
        val name = "${hostId()}|${node.key}|${node.size}|${node.modifiedAt ?: node.createdAt}".hashCode().toUInt().toString(16)
        val file = File(folder, "$name.pdf")
        pdfJob = startCopy(
            node, file, File(folder, "$name.part"), MAX_PDF_PREVIEW_BYTES, asked, ::show,
            notLoaded = R.string.files_pdf_not_loaded, notSaved = R.string.files_pdf_not_saved,
            isThere = { (file.isFile && file.length() > 0).also { if (it) file.setLastModified(System.currentTimeMillis()) } },
            whenCopied = { trimPdfCache(folder, keep = file) }
        )
    }

    /**
     * Reads a picture, song or video out of its archive for its preview, which has no other address to show it from. A big
     * one waits to be [asked] for, see [loadCopy].
     */
    fun loadArchiveMedia(node: StorageNode, asked: Boolean = false) {
        archiveMediaJob?.cancel()
        fun show(copy: FileCopyState?) = state.update { it.copy(archiveMedia = copy) }
        if (!node.isInArchive || !isMedia(node)) return show(null)
        if (node.size == 0L) return show(FileCopyState.Failed(application.getString(R.string.files_file_is_empty)))
        val file = archiveFiles.fileFor(hostId(), node)
        // Its own name each time: one given up on may still be on its way out, and would delete the next one's
        val partial = File(file.parentFile, "${file.name}.${System.nanoTime()}.part")
        archiveMediaJob = startCopy(
            node, file, partial, MAX_ARCHIVE_PREVIEW_BYTES, asked, ::show,
            notLoaded = R.string.files_file_not_loaded, notSaved = R.string.files_file_not_saved,
            isThere = { archiveFiles.opened(file) },
            beforeCopy = { withContext(Dispatchers.IO) { archiveFiles.makeRoom(node.size ?: 0L) } },
            whenCopied = { withContext(Dispatchers.IO) { archiveFiles.makeRoom(0L, keep = file) } }
        )
    }

    /** Loads the copy the preview is shown from whatever its size (up to the most): tapped while it waited, or it left the cache. */
    fun loadCopy() {
        val node = state.value.fileInfo ?: return
        if (node.isInArchive && isMedia(node)) loadArchiveMedia(node, asked = true) else loadPdf(node, asked = true)
    }

    /** Whether the preview of [node] plays or draws the file itself: a picture, a song or a video. */
    private fun isMedia(node: StorageNode): Boolean =
        node.previewMimeType()?.let { type -> listOf("image/", "audio/", "video/").any { type.startsWith(it) } } == true

    /**
     * Copies [node] to [file] for its preview, telling [show] how it goes: at once when the copy [isThere] already, and not
     * at all when it's over [limit], or so big that it waits to be [asked] for. The job of the copying, if there is any.
     */
    private fun startCopy(
        node: StorageNode,
        file: File,
        partial: File,
        limit: Long,
        asked: Boolean,
        show: (FileCopyState) -> Unit,
        @StringRes notLoaded: Int,
        @StringRes notSaved: Int,
        isThere: () -> Boolean,
        beforeCopy: suspend () -> Unit = {},
        whenCopied: suspend () -> Unit
    ): Job? {
        val size = node.size
        val tooBig = FileCopyState.Failed(application.getString(R.string.files_pdf_too_big, formatSize(limit)))
        when {
            size != null && size > limit -> show(tooBig)
            isThere() -> show(FileCopyState.Ready(file))
            !asked && size != null && size > MAX_AUTO_LOAD_BYTES -> show(FileCopyState.Large(size))
            else -> {
                show(FileCopyState.Loading(0L, size))
                return scope.launch {
                    beforeCopy()
                    val outcome = copyIntoCache(node, file, partial, limit, tooBig, notLoaded, notSaved) { read, total ->
                        show(FileCopyState.Loading(read, total ?: size))
                    }
                    if (outcome is FileCopyState.Ready) whenCopied()
                    show(outcome)
                }
            }
        }
        return null
    }

    /**
     * Copies [node] to [file] in the app's cache, over [partial] until all of it is there. Never more than [limit], which
     * ends in [tooBig]: a host which doesn't tell the size mustn't fill the device with a huge file.
     */
    private suspend fun copyIntoCache(
        node: StorageNode,
        file: File,
        partial: File,
        limit: Long,
        tooBig: FileCopyState.Failed,
        @StringRes notLoaded: Int,
        @StringRes notSaved: Int,
        onProgress: (read: Long, total: Long?) -> Unit
    ): FileCopyState = withContext(Dispatchers.IO) {
        var lastShown = 0L
        try {
            partial.parentFile?.mkdirs()
            val out = LimitedOutputStream(FileOutputStream(partial), limit)
            val response = try {
                out.use {
                    downloadNodeTo(node, it) { read, total ->
                        // Often enough to move the bar, not on every buffer
                        if (read - lastShown >= 256 * 1024 || read == total) {
                            lastShown = read
                            if (isActive) onProgress(read, total)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The cap stops the copy by throwing, whichever way the host passes that on
                ApiResponse.Error(ProviderError("preview_failed", e.message.orEmpty()))
            }
            when {
                out.overflowed -> tooBig
                response is ApiResponse.Error -> FileCopyState.Failed(response.error.message.ifBlank { application.getString(notLoaded) })
                partial.renameTo(file) -> FileCopyState.Ready(file)
                else -> FileCopyState.Failed(application.getString(notSaved))
            }
        } catch (e: IOException) {
            // The cache can't be written to, e.g. the device is full
            FileCopyState.Failed(application.getString(notSaved))
        } finally {
            // Gone already once it's renamed; otherwise what was loaded is of no use, cancelled or not
            partial.delete()
        }
    }

    /** Keeps the cache of PDFs to the last few opened, [keep] (the one just loaded) among them. */
    private fun trimPdfCache(folder: File, keep: File) {
        folder.listFiles { it: File -> it.extension == "pdf" && it != keep }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(PDF_CACHE_KEPT - 1)
            ?.forEach { it.delete() }
    }

    /** Reads the file from the provider, as the file id or the path it has. */
    private suspend fun downloadNodeTo(
        node: StorageNode,
        outputStream: OutputStream,
        onProgress: (Long, Long?) -> Unit
    ): ApiResponse<Long> = downloadNode(provider(), node, outputStream, application.resources, onProgress)

    /**
     * Loads the text of [node] for its preview, up to [limit] bytes: a bigger one says so, and (under the limit of
     * [FilesViewModel.loadWholeText]) that it can be loaded anyway.
     */
    fun loadText(node: StorageNode, limit: Int = MAX_TEXT_PREVIEW_FETCH_SIZE_BYTES) {
        textJob?.cancel()
        // Not text: nothing to say about it (the details show the file's kind already), but the text of the previous file
        // mustn't stay on screen
        if (!isTextFile(node.name, node.previewMimeType())) {
            state.update { it.copy(isLoadingTextPreview = false, textPreviewContent = null, textPreviewFullContent = null, textPreviewErrorMessage = null, textPreviewCanLoadAnyway = false) }
            return
        }

        val maxSize = formatSize(limit.toLong())
        val size = node.size ?: 0L
        val canLoadAnyway = limit < MAX_TEXT_LOAD_ANYWAY_BYTES && size <= MAX_TEXT_LOAD_ANYWAY_BYTES
        if (size > limit) {
            state.update {
                it.copy(
                    isLoadingTextPreview = false, textPreviewContent = null, textPreviewFullContent = null,
                    textPreviewErrorMessage = application.getString(R.string.files_too_big_to_preview_max, maxSize),
                    textPreviewCanLoadAnyway = canLoadAnyway
                )
            }
            return
        }

        state.update { it.copy(isLoadingTextPreview = true, textPreviewContent = null, textPreviewFullContent = null, textPreviewErrorMessage = null, textPreviewCanLoadAnyway = false) }
        textJob = scope.launch {
            // Capped as well: a host which doesn't tell the size (or tells it wrong) mustn't fill the memory with a huge file
            val bytes = ByteArrayOutputStream()
            val buffer = LimitedOutputStream(bytes, limit.toLong())
            val response = try {
                downloadNodeTo(node, buffer) { _, _ -> }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The cap stops the copy by throwing, whichever way the host passes that on
                ApiResponse.Error(ProviderError("preview_failed", e.message.orEmpty()))
            }
            if (buffer.overflowed) {
                state.update {
                    it.copy(
                        isLoadingTextPreview = false,
                        textPreviewErrorMessage = application.getString(R.string.files_too_big_to_preview_max, maxSize),
                        textPreviewCanLoadAnyway = limit < MAX_TEXT_LOAD_ANYWAY_BYTES
                    )
                }
                return@launch
            }
            when (response) {
                is ApiResponse.Success -> {
                    val content = bytes.toString(Charsets.UTF_8.name())
                    // The preview on the page shows the start, cut at a line; the fullscreen view the whole file
                    val start = if (content.length > MAX_TEXT_PREVIEW_DISPLAY_LENGTH) {
                        content.substring(0, MAX_TEXT_PREVIEW_DISPLAY_LENGTH).substringBeforeLast('\n')
                    } else {
                        content
                    }
                    state.update {
                        it.copy(isLoadingTextPreview = false, textPreviewContent = start, textPreviewFullContent = content)
                    }
                }
                is ApiResponse.Error -> {
                    state.update {
                        it.copy(
                            isLoadingTextPreview = false,
                            textPreviewErrorMessage = response.error.message.ifBlank { application.getString(R.string.files_error_fetching_text_preview) }
                        )
                    }
                }
            }
        }
    }
}
