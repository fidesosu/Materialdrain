package tools.senko.materialdrain.download

import tools.senko.materialdrain.settings.AppSettings
import android.app.Application
import java.util.concurrent.ConcurrentHashMap
import tools.senko.materialdrain.ui.media.HostRequestAuth
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import android.content.ClipData
import android.content.Intent
import androidx.core.content.FileProvider
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext
import tools.senko.materialdrain.UiMessageAction
import tools.senko.materialdrain.UiMessages
import tools.senko.materialdrain.provider.ProviderConfigStore
import tools.senko.materialdrain.provider.ProviderRegistry
import tools.senko.materialdrain.provider.api.ApiResponse
import tools.senko.materialdrain.provider.api.ArchiveEntryDetails
import tools.senko.materialdrain.provider.api.ProviderCapability
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageProvider
import tools.senko.materialdrain.provider.api.StorageRef
import tools.senko.materialdrain.provider.api.ZipDownloadDetails
import tools.senko.materialdrain.provider.api.ZipDownloadEntry
import tools.senko.materialdrain.transfer.TransferInfo
import tools.senko.materialdrain.transfer.TransferKind
import tools.senko.materialdrain.transfer.TransferOutcome
import tools.senko.materialdrain.transfer.TransferRegistry
import tools.senko.materialdrain.transfer.TransferSpeedTracker
import tools.senko.materialdrain.transfer.estimateEtaSeconds
import tools.senko.materialdrain.R
import tools.senko.materialdrain.archive.ArchivePath
import tools.senko.materialdrain.archive.browseOf
import tools.senko.materialdrain.files.key

private const val TAG = "DownloadManager"
internal const val DOWNLOAD_WRITE_BUFFER_BYTES = 256 * 1024
private const val MAX_FILES_PER_ZIP = 100

/** From how many files, or how many bytes, a download of folders asks first (see DownloadManager.downloadItems). */
private const val LARGE_DOWNLOAD_FILES = 100
private const val LARGE_DOWNLOAD_BYTES = 1024L * 1024 * 1024

/** The folder in the app's cache that files shared with another app are saved into (see DownloadManager.shareFile). */
private const val SHARED_FOLDER = "shared"

/** How long a file shared with another app is kept, for that app to read it, before the next share clears it. */
private const val SHARED_KEEP_MS = 24L * 60 * 60 * 1000

/** The authority of the app's FileProvider for those files (see AndroidManifest.xml). */
internal const val FILE_PROVIDER_SUFFIX = ".files"

/** The folder of the app's own in Download, when downloads go there (AppSettings.downloadSubfolder). */
const val DOWNLOAD_SUBFOLDER = "Materialdrain"

/**
 * Downloads files of the active host into the device's Downloads folder: single files, batches one after another, and
 * several files as zip archives where the host can. Shared by the whole app (see AppContainer), so any screen can start a
 * download and the downloads run on whichever screen is open. Each one is a transfer of [transfers] (the notification, and
 * cancelling it), and its outcome goes to the snackbar ([messages]).
 */
class DownloadManager(
    private val application: Application,
    private val registry: ProviderRegistry,
    private val configStore: ProviderConfigStore,
    private val transfers: TransferRegistry,
    private val messages: UiMessages,
    private val appSettings: AppSettings
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _downloads = MutableStateFlow(DownloadsState())
    val downloads: StateFlow<DownloadsState> = _downloads.asStateFlow()

    /** A download of folders waiting to be confirmed, for being big (see [downloadItems]); null while none is. */
    private val _confirmation = MutableStateFlow<DownloadConfirmation?>(null)
    val confirmation: StateFlow<DownloadConfirmation?> = _confirmation.asStateFlow()

    /** Starts the download waiting in [confirmation]. */
    fun confirmDownload() {
        _confirmation.value?.start?.invoke()
        _confirmation.value = null
    }

    private fun resumeTexts() = ResumeTexts(
        httpStatus = { application.getString(R.string.files_resume_http_status, it) },
        wrongPart = application.getString(R.string.files_resume_wrong_part)
    )

    /** A download that failed on its own (not one of a batch), which "Try again" starts again, from [partial] when it can. */
    private class FailedDownload(val node: StorageNode, val folder: String?, val partial: PartialDownload?)

    /**
     * What a failed download left in Downloads: its entry, still pending (other apps don't see it), with what came before
     * it stopped, and the file's address on the host, which the rest is asked from.
     */
    private class PartialDownload(val uri: Uri, val url: String)

    private val storage = DownloadStorage(application, appSettings, scope)

    private val failed = ConcurrentHashMap<String, FailedDownload>()

    /** Starts the download that failed with [key] again: from where it stopped, when the host can send the rest. */
    fun retry(key: String) {
        val download = failed.remove(key) ?: return
        start(download.node, queue = null, batchId = null, folder = download.folder, partial = download.partial)
    }

    /** Drops the download waiting in [confirmation]; nothing is downloaded. */
    fun dismissConfirmation() {
        _confirmation.value = null
    }

    private fun provider(): StorageProvider = registry.resolve(configStore.activeProviderId.value)

    /** Changes the download of [key], when there is one. */
    private fun updateDownload(key: String, transform: (FileDownloadState) -> FileDownloadState) {
        _downloads.update { state ->
            val current = state.active[key] ?: return@update state
            state.copy(active = state.active + (key to transform(current)))
        }
    }

    /** Drops what's known of the downloads of [keys], e.g. of files which were deleted. */
    fun forget(keys: Collection<String>) {
        _downloads.update { it.copy(active = it.active - keys.toSet()) }
    }

    /**
     * Starts the download and returns its job. When [queue] is given, cancelling this download cancels the queue too.
     * [folder] is where in Download it goes, below where downloads go (see DownloadStorage).
     */
    fun download(node: StorageNode, queue: Job? = null, batchId: String? = null, folder: String? = null): Job =
        start(node, queue, batchId, folder, partial = null)

    private fun start(node: StorageNode, queue: Job?, batchId: String?, folder: String?, partial: PartialDownload?): Job {
        val key = node.key
        // A new download of a file that failed before starts over: what that one left is deleted
        if (partial == null) failed.remove(key)?.partial?.let { old -> scope.launch(Dispatchers.IO) { storage.forgetPartial(old.uri, delete = true) } }
        val size = node.size ?: 0L

        _downloads.update { state ->
            val newDownloadState = FileDownloadState(
                fileId = key,
                fileName = node.name,
                totalBytes = size,
                status = DownloadStatus.PENDING
            )
            state.copy(active = state.active + (key to newDownloadState))
        }

        // A file of a batch reports into the batch's transfer, see downloadSequentially
        val transferId = batchId ?: "download-$key"
        val provider = provider()
        // Started lazily so that the transfer is registered before it can possibly finish
        val downloadJob = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            var targetUri: Uri? = null
            var outputStream: OutputStream? = null
            var downloadSuccessful = false
            var outcome = TransferOutcome.FAILED
            var outcomeMessage: String? = null
            // Failed, with what came kept for a retry to go on from (see PartialDownload)
            var keepPartial = false

            try {
                // Going on from where a failed try stopped: its entry in Downloads, and how much of the file is there
                val resumeFrom = partial?.let { p -> storage.partialSize(p.uri)?.let { size -> p to size } }
                if (partial != null && resumeFrom == null) storage.forgetPartial(partial.uri, delete = true)
                if (resumeFrom != null) {
                    targetUri = resumeFrom.first.uri
                } else {
                    _downloads.value.active[key]?.let {
                        targetUri = it.targetUri
                    }
                    if (targetUri == null) {
                        val (uri, stream) = storage.prepareDownloadTargetUriAndStream(node.name, folder)
                        targetUri = uri
                        outputStream = stream
                    } else {
                        application.contentResolver.openOutputStream(targetUri)?.let {
                            outputStream = BufferedOutputStream(it, DOWNLOAD_WRITE_BUFFER_BYTES)
                        }
                    }
                }

                if (targetUri == null || (outputStream == null && resumeFrom == null)) {
                    throw IOException(application.getString(R.string.files_failed_to_prepare_or_re))
                }

                updateDownload(key) { it.copy(status = DownloadStatus.DOWNLOADING, targetUri = targetUri) }

                val speedTracker = TransferSpeedTracker()
                val job = coroutineContext[Job]
                val onProgress: (Long, Long?) -> Unit = { bytesRead, totalBytes ->
                    // Called from inside the host's copy loop, which keeps reading until the file ends unless it's
                    // stopped: a cancelled download stops here, whatever the host's own code does with cancelling
                    if (job?.isActive == false) throw CancellationException(application.getString(R.string.files_the_download_was_cancelled))
                    val progress = if (totalBytes != null && totalBytes > 0) {
                        (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    val speed = speedTracker.update(bytesRead)
                    val eta = estimateEtaSeconds(totalBytes ?: size.takeIf { it > 0 }, bytesRead, speed)
                    if (batchId == null) {
                        transfers.progress(transferId, bytesRead, totalBytes, speed, eta)
                    } else {
                        // Within a batch: the bytes of the finished files plus this one, against the whole batch
                        val batch = _downloads.value.batch
                        transfers.progress(transferId, (batch?.doneBytes ?: 0L) + bytesRead, batch?.totalBytes, speed, eta)
                    }
                    updateDownload(key) { currentDownload ->
                        val effectiveTotal = totalBytes ?: currentDownload.totalBytes
                        currentDownload.copy(
                            downloadedBytes = bytesRead,
                            progressFraction = progress,
                            totalBytes = effectiveTotal,
                            bytesPerSecond = speed,
                            etaSeconds = estimateEtaSeconds(effectiveTotal, bytesRead, speed)
                        )
                    }
                }

                val response = if (resumeFrom != null) {
                    val (resumed, offset) = resumeFrom
                    val client = HostRequestAuth.client ?: throw IOException(application.getString(R.string.files_the_download_can_t_go))
                    downloadRest(client, resumeTexts(), resumed.url, provider.requestHeaders(resumed.url), offset, { append ->
                        val stream = application.contentResolver.openOutputStream(resumed.uri, if (append) "wa" else "wt")
                            ?: throw IOException(application.getString(R.string.files_failed_to_re_open_the))
                        BufferedOutputStream(stream, DOWNLOAD_WRITE_BUFFER_BYTES)
                    }, onProgress)
                } else {
                    downloadNode(provider, node, outputStream!!, application.resources, onProgress)
                }
                // A host which turns the stopped copy into an error of its own: it was still a cancel
                ensureActive()
                when (response) {
                    is ApiResponse.Success -> {
                        downloadSuccessful = true
                        val bytesCopied = response.data
                        val message = application.getString(R.string.files_downloaded, node.name)
                        outcome = TransferOutcome.COMPLETED
                        outcomeMessage = message
                        updateDownload(key) {
                            it.copy(
                                status = DownloadStatus.COMPLETED,
                                message = message,
                                downloadedBytes = bytesCopied,
                                progressFraction = 1f,
                                bytesPerSecond = 0L,
                                etaSeconds = null
                            )
                        }
                    }
                    is ApiResponse.Error -> {
                        throw IOException(response.error.message.ifBlank { application.getString(R.string.files_download_failed) })
                    }
                }
            } catch (e: Exception) {
                downloadSuccessful = false
                outcome = if (e is CancellationException) TransferOutcome.CANCELLED else TransferOutcome.FAILED
                val errorMsg = if (e is CancellationException) {
                    Log.i(TAG, "Download for $key was cancelled by scope.")
                    application.getString(R.string.files_download_for_was_cancelled, node.name)
                } else {
                    Log.e(TAG, "Error during file download process for $key: ${e.message}", e)
                    application.getString(R.string.files_download_error_for, node.name, e.localizedMessage ?: application.getString(R.string.files_unexpected_error))
                }
                outcomeMessage = errorMsg
                if (e !is CancellationException && batchId == null) {
                    // What came is kept when the host can send the rest of the file (a plain file, at an address of its own)
                    val url = targetUri?.takeIf { node.richDetails !is ZipDownloadDetails && node.richDetails !is ArchiveEntryDetails }
                        ?.let { runCatching { provider.rawContentUrl(node) }.getOrNull() }
                    keepPartial = url != null
                    failed[key] = FailedDownload(node, folder, url?.let { PartialDownload(targetUri!!, it) })
                }
                val hadDownload = _downloads.value.active.containsKey(key)
                updateDownload(key) {
                    it.copy(
                        status = if (e is CancellationException) DownloadStatus.CANCELLED else DownloadStatus.FAILED,
                        message = errorMsg,
                        // The unfinished file is deleted (see DownloadStorage): another try starts a new one
                        targetUri = null,
                        bytesPerSecond = 0L,
                        etaSeconds = null,
                        progressFraction = if (e is CancellationException) 0f else it.progressFraction,
                        downloadedBytes = if (e is CancellationException) 0L else it.downloadedBytes
                    )
                }
                if (hadDownload && e !is CancellationException) {
                    messages.show(application.getString(R.string.files_download_failed_2, errorMsg), long = true, action = if (batchId == null) UiMessageAction.Retry { retry(key) } else null)
                }
            } finally {
                try {
                    outputStream?.close()
                } catch (e: IOException) {
                    Log.e(TAG, "Error closing output stream for ${node.name}: ${e.message}", e)
                }
                targetUri?.let {
                    if (keepPartial) {
                        storage.rememberPartial(it)
                    } else {
                        storage.forgetPartial(it, delete = false)
                        // NonCancellable: a cancelled coroutine could otherwise not clean up the partial file
                        withContext(NonCancellable) { storage.finalizeMediaStoreEntry(it, downloadSuccessful) }
                    }
                }
                // Reported after the file was finalized, so the notification (and the snackbar's Open) can open it
                val openMimeType = downloadedFileMimeType(node.name)
                if (batchId == null) transfers.finish(
                    transferId, outcome, outcomeMessage, if (downloadSuccessful) targetUri else null, openMimeType,
                    retry = if (outcome == TransferOutcome.FAILED) ({ retry(key) }) else null
                )
                if (downloadSuccessful) {
                    messages.show(
                        outcomeMessage.orEmpty(),
                        long = true,
                        action = targetUri?.let { UiMessageAction.OpenDownload(OpenableDownload(it, openMimeType)) }
                    )
                    // A file on its own, not one of several, opens when it's done (Files and transfers, Open when done)
                    val saved = targetUri
                    if (batchId == null && saved != null && appSettings.openAfterDownload.value) {
                        withContext(Dispatchers.Main + NonCancellable) {
                            openDownloadedFile(application, OpenableDownload(saved, openMimeType))
                        }
                    }
                }
            }
        }
        if (batchId == null) transfers.start(
            TransferInfo(transferId, TransferKind.DOWNLOAD, node.name, totalBytes = size.takeIf { it > 0 }),
            onCancel = {
                downloadJob.cancel()
                queue?.cancel()
            }
        )
        downloadJob.start()
        return downloadJob
    }

    /** Stops the download of [node] started on its own (not one of a batch); its unfinished file is deleted. */
    fun cancel(node: StorageNode) = transfers.cancel("download-${node.key}")

    /** Stops every download, single files and batches alike. */
    fun cancelAll() = transfers.cancelAll(TransferKind.DOWNLOAD)

    /**
     * Downloads the files one after another, several simultaneous downloads can run into the download limits. [folders]
     * says where in Download a file goes, by its key (the folders of a downloaded folder); [title] names the batch.
     */
    fun downloadSequentially(files: List<StorageNode>, folders: Map<String, String> = emptyMap(), title: String? = null) {
        if (files.isEmpty()) return
        if (files.size == 1) {
            download(files.first(), folder = folders[files.first().key])
            return
        }
        // The total is only known when every file has a size
        val totalBytes = files.map { it.size }.takeIf { sizes -> sizes.all { it != null } }?.sumOf { it ?: 0L }
        _downloads.update { it.copy(batch = DownloadBatch(totalFiles = files.size, totalBytes = totalBytes)) }
        val batchId = "download-batch-${System.nanoTime()}"
        // The whole batch is one transfer: one notification with its total, and one result when it ends
        val batchJob = scope.launch(start = CoroutineStart.LAZY) {
            val queue = coroutineContext[Job]
            var savedFiles = 0
            try {
                for (file in files) {
                    ensureActive()
                    // Its own job, not a child of the batch's: cancelling the batch has to stop it too
                    val download = download(file, queue, batchId, folders[file.key])
                    try {
                        download.join()
                    } catch (e: CancellationException) {
                        download.cancel()
                        throw e
                    }
                    if (_downloads.value.active[file.key]?.status == DownloadStatus.COMPLETED) savedFiles++
                    // Counted once the file is over, whether it was saved or failed
                    _downloads.update { state ->
                        val batch = state.batch ?: return@update state
                        val finishedBytes = state.active[file.key]?.downloadedBytes ?: file.size ?: 0L
                        state.copy(batch = batch.copy(doneFiles = batch.doneFiles + 1, doneBytes = batch.doneBytes + finishedBytes))
                    }
                }
            } finally {
                _downloads.update { it.copy(batch = null) }
                val outcome = when {
                    coroutineContext[Job]?.isCancelled == true -> TransferOutcome.CANCELLED
                    savedFiles == files.size -> TransferOutcome.COMPLETED
                    else -> TransferOutcome.FAILED
                }
                val message = when (outcome) {
                    TransferOutcome.COMPLETED -> application.resources.getQuantityString(R.plurals.files_files_downloaded, files.size, files.size)
                    TransferOutcome.FAILED -> application.getString(R.string.files_of_files_downloaded, savedFiles, files.size)
                    TransferOutcome.CANCELLED -> null
                }
                transfers.finish(batchId, outcome, message)
            }
        }
        transfers.start(
            TransferInfo(batchId, TransferKind.DOWNLOAD, title ?: application.resources.getQuantityString(R.plurals.common_files, files.size, files.size), totalBytes = totalBytes),
            onCancel = { batchJob.cancel() }
        )
        batchJob.start()
    }

    /**
     * Downloads the files as zip archive(s): made by the host where it serves several ids as one archive (Pixeldrain
     * does, with comma separated ids), otherwise made here as the files are downloaded (see zipOnDevice).
     */
    fun downloadAsZip(files: List<StorageNode>, archiveName: String) {
        if (files.isEmpty()) return
        if (files.size == 1) {
            download(files.first())
            return
        }
        if (files.any { it.ref.id == null || it.isDirectory } || ProviderCapability.ARCHIVE_DOWNLOAD !in provider().capabilities) {
            downloadZipMadeHere(files.map { ZipDownloadEntry(it.name, it) }, archiveName)
            return
        }
        val baseName = archiveName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "files" }
        val chunks = files.chunked(MAX_FILES_PER_ZIP)
        val archives = chunks.mapIndexed { index, chunk ->
            StorageNode(
                ref = StorageRef(id = chunk.joinToString(",") { it.ref.id.orEmpty() }),
                name = if (chunks.size == 1) "$baseName.zip" else "$baseName (part ${index + 1}).zip",
                isDirectory = false,
                size = chunk.sumOf { it.size ?: 0L },
                createdAt = chunk.first().createdAt,
                mimeType = "application/zip"
            )
        }
        downloadSequentially(archives)
    }

    /** Downloads [entries] as one zip made on the device as they're downloaded (see zipOnDevice), named [archiveName]. */
    private fun downloadZipMadeHere(entries: List<ZipDownloadEntry>, archiveName: String) {
        val files = entries.mapNotNull { it.node }
        download(
            StorageNode(
                // A key of its own, which no file of the host has
                ref = StorageRef(path = "zip-download:${System.nanoTime()}"),
                name = zipName(archiveName),
                isDirectory = false,
                size = files.takeIf { list -> list.all { it.size != null } }?.sumOf { it.size ?: 0L },
                mimeType = "application/zip",
                richDetails = ZipDownloadDetails(entries = withFreePaths(entries))
            )
        )
    }

    /** [name] as the name of a zip in Downloads: what it can't hold replaced, ".zip" at its end. */
    private fun zipName(name: String): String =
        validFileName(name).ifBlank { "files" }.let { if (it.endsWith(".zip", ignoreCase = true)) it else "$it.zip" }

    /**
     * Downloads [items] of a folder browser, files and folders alike, as [style] says: each file on its own, with the
     * folders made again in Download around theirs, or all of it in one zip named [archiveName]. A single folder is zipped
     * by the host where it can (FOLDER_ARCHIVE_DOWNLOAD); otherwise the zip is made here, as the files are downloaded.
     *
     * The folders are looked through first, for their files. When that finds more than [LARGE_DOWNLOAD_FILES] files or
     * [LARGE_DOWNLOAD_BYTES], the download waits in [confirmation] to be confirmed: a folder can hold far more than it looks.
     */
    fun downloadItems(items: List<StorageNode>, style: DownloadStyle, archiveName: String) {
        if (items.isEmpty()) return
        val folders = items.filter { it.isDirectory }
        if (folders.isEmpty()) {
            when (style) {
                DownloadStyle.SEPARATELY -> downloadSequentially(items)
                DownloadStyle.ZIP -> downloadAsZip(items, archiveName)
            }
            return
        }
        val provider = provider()
        // Also the folders inside an archive, which only the app takes for folders: the host can't zip one
        val browse = browseOf(provider, application.resources)
        if (browse == null) {
            messages.show(application.getString(R.string.files_this_host_can_t_download))
            return
        }
        if (style == DownloadStyle.ZIP && items.size == 1 && ProviderCapability.FOLDER_ARCHIVE_DOWNLOAD in provider.capabilities &&
            ArchivePath.parse(items.single().ref.path) == null
        ) {
            // Its size isn't known before the host has made it, so there's nothing to look through or ask about
            val folder = items.single()
            download(
                StorageNode(
                    ref = StorageRef(path = "zip-download:${folder.ref.path}"),
                    name = zipName(folder.name),
                    isDirectory = false,
                    mimeType = "application/zip",
                    richDetails = ZipDownloadDetails(folderPath = folder.ref.path, hostMade = true)
                )
            )
            return
        }
        scope.launch {
            messages.show(if (folders.size == 1) application.getString(R.string.files_looking_through, folders.single().name) else application.getString(R.string.files_looking_through_folders, folders.size))
            val tree = withContext(Dispatchers.IO) { walkFolders(browse, items) }
            if (tree.failedFolders > 0) {
                messages.show(
                    if (tree.failedFolders == 1) application.getString(R.string.files_a_folder_couldn_t_be) else application.getString(R.string.files_folders_couldn_t_be_opened, tree.failedFolders),
                    long = true
                )
            }
            if (tree.files.isEmpty() && (style == DownloadStyle.SEPARATELY || tree.emptyFolders.isEmpty())) {
                messages.show(application.getString(R.string.files_there_are_no_files_in))
                return@launch
            }
            val start = {
                when (style) {
                    DownloadStyle.SEPARATELY -> downloadSequentially(
                        tree.files.map { it.node },
                        folders = tree.files.associate { it.node.key to it.folder },
                        title = archiveName
                    )
                    DownloadStyle.ZIP -> downloadZipMadeHere(
                        tree.files.map { ZipDownloadEntry(it.path, it.node) } + tree.emptyFolders.map { ZipDownloadEntry(it) },
                        archiveName
                    )
                }
            }
            val bytes = tree.files.takeIf { files -> files.all { it.node.size != null } }?.sumOf { it.node.size ?: 0L }
            if (tree.files.size > LARGE_DOWNLOAD_FILES || (bytes ?: 0L) > LARGE_DOWNLOAD_BYTES) {
                _confirmation.value = DownloadConfirmation(archiveName, tree.files.size, bytes, style, start)
            } else {
                start()
            }
        }
    }

    /**
     * Shares [node] itself with another app, for a host whose files have no link to share: it's downloaded into the app's
     * cache (a transfer as any download, which can be cancelled), then handed to the share sheet. The files shared before
     * are cleared once they're a day old, so the app they went to has had the time to read them.
     */
    fun shareFile(node: StorageNode) {
        val transferId = "share-${node.key}"
        val provider = provider()
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            val folder = File(application.cacheDir, SHARED_FOLDER).apply { mkdirs() }
            val now = System.currentTimeMillis()
            folder.listFiles()?.forEach { if (now - it.lastModified() > SHARED_KEEP_MS) it.deleteRecursively() }
            // A folder of its own, so the file keeps its name even when another of that name is still kept
            val target = File(File(folder, now.toString()).apply { mkdirs() }, validFileName(node.name))
            var outcome = TransferOutcome.FAILED
            var message: String? = null
            try {
                val speedTracker = TransferSpeedTracker()
                val self = coroutineContext[Job]
                val response = BufferedOutputStream(target.outputStream(), DOWNLOAD_WRITE_BUFFER_BYTES).use { out ->
                    downloadNode(provider, node, out, application.resources) { read, total ->
                        if (self?.isActive == false) throw CancellationException(application.getString(R.string.files_the_share_was_cancelled))
                        val speed = speedTracker.update(read)
                        transfers.progress(transferId, read, total, speed, estimateEtaSeconds(total ?: node.size, read, speed))
                    }
                }
                ensureActive()
                when (response) {
                    is ApiResponse.Success -> {
                        outcome = TransferOutcome.COMPLETED
                        message = application.getString(R.string.files_is_ready_to_share, node.name)
                        val uri = FileProvider.getUriForFile(application, application.packageName + FILE_PROVIDER_SUFFIX, target)
                        val send = Intent(Intent.ACTION_SEND)
                            .setType(downloadedFileMimeType(node.name).takeIf { it != "*/*" } ?: "application/octet-stream")
                            .putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        // The share sheet's preview, and the app picked, read it through the grant on the clip
                        send.clipData = ClipData.newRawUri(node.name, uri)
                        withContext(Dispatchers.Main) {
                            application.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }
                    is ApiResponse.Error -> throw IOException(response.error.message.ifBlank { application.getString(R.string.files_the_file_couldn_t_be) })
                }
            } catch (e: Exception) {
                target.parentFile?.deleteRecursively()
                if (e is CancellationException) {
                    outcome = TransferOutcome.CANCELLED
                } else {
                    Log.e(TAG, "Sharing ${node.name} failed: ${e.message}", e)
                    val failure = application.getString(R.string.files_couldn_t_share, node.name, e.localizedMessage ?: application.getString(R.string.files_unexpected_error))
                    message = failure
                    messages.show(failure, long = true)
                }
            } finally {
                transfers.finish(transferId, outcome, message)
            }
        }
        transfers.start(TransferInfo(transferId, TransferKind.DOWNLOAD, node.name, totalBytes = node.size), onCancel = { job.cancel() })
        job.start()
    }
}
