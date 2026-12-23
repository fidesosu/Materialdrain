package tools.senko.materialdrain.filesystem

import android.app.Application
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tools.senko.materialdrain.UiMessages
import tools.senko.materialdrain.provider.api.ApiResponse
import tools.senko.materialdrain.provider.api.BrowseOps
import tools.senko.materialdrain.provider.api.ProviderError
import tools.senko.materialdrain.provider.api.ProviderKind
import tools.senko.materialdrain.provider.api.ProviderLog
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageProvider
import tools.senko.materialdrain.settings.AppSettings
import tools.senko.materialdrain.transfer.TransferInfo
import tools.senko.materialdrain.transfer.TransferKind
import tools.senko.materialdrain.transfer.TransferOutcome
import tools.senko.materialdrain.transfer.TransferRegistry
import tools.senko.materialdrain.transfer.TransferSpeedTracker
import tools.senko.materialdrain.transfer.estimateEtaSeconds
import tools.senko.materialdrain.util.readContentUriInfo
import tools.senko.materialdrain.R
import kotlinx.coroutines.CoroutineScope

/**
 * Uploads files into the folder of a Filesystem tab that's open, one after another. Files whose name the folder already
 * has wait in [state] (its pendingUpload) for what to do with them. [whenUploaded] is told the folder once it's over,
 * whether all, some or none of them got there.
 */
internal class FilesystemUploader(
    private val application: Application,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<FilesystemUiState>,
    private val transfers: TransferRegistry,
    private val appSettings: AppSettings,
    private val messages: UiMessages,
    private val provider: () -> StorageProvider,
    private val currentDir: () -> String,
    private val whenUploaded: (dir: String) -> Unit
) {
    private val _progress = MutableStateFlow<FilesystemUploadProgress?>(null)
    /**
     * The upload into the current folder, null when none runs. Kept out of [state]: it changes with every progress tick,
     * and the screens which only read the UI state shouldn't be redrawn for each of those.
     */
    val progress: StateFlow<FilesystemUploadProgress?> = _progress.asStateFlow()

    private var job: Job? = null
    private val speedTracker = TransferSpeedTracker()
    private var nextTransferNumber = 0

    /** Files picked to go into the folder that's open: uploaded at once, unless some have the name of one it has already. */
    fun onFilesPicked(uris: List<Uri>, context: Context) {
        if (uris.isEmpty() || _progress.value != null) return
        // Where they go is settled now: another folder may be opened before the upload starts
        val dir = currentDir()
        scope.launch {
            val items = withContext(Dispatchers.IO) {
                uris.map { uri ->
                    val info = readContentUriInfo(context, uri)
                    FilesystemUploadItem(
                        uri = uri,
                        name = (info.displayName ?: uri.lastPathSegment ?: "upload_${System.currentTimeMillis()}").replace('/', '_'),
                        sizeBytes = info.sizeBytes,
                        lastModifiedMillis = info.lastModifiedMillis
                    )
                }.let { picked ->
                    // They go one after another anyway: in the order they were last changed, oldest first, when that's
                    // set (files whose date Android doesn't know go last, as they were picked)
                    if (appSettings.uploadInModifiedOrder.value) picked.sortedBy { it.lastModifiedMillis ?: Long.MAX_VALUE } else picked
                }
            }
            val existing = namesIn(dir) ?: return@launch
            val conflicts = takenNames(items.map { it.name }, existing, ignoresCase())
            val pending = PendingFilesystemUpload(dir, items, conflicts, existing)
            if (conflicts.isEmpty()) startUpload(pending, keepBoth = false) else state.update { it.copy(pendingUpload = pending) }
        }
    }

    /** The names in the folder [dir], which the files to upload are checked against; null (and said so) when it can't be listed. */
    private suspend fun namesIn(dir: String): List<String>? {
        val shown = state.value
        if (currentDir() == dir && !shown.isLoading && shown.errorMessage == null) return shown.children.map { it.name }
        // Not listed yet, or not the folder that's open any more: what's shown would say that every name is free
        val browse = provider().browse ?: return null
        var names: List<String>? = null
        val response = changing(application.resources) {
            when (val listing = browse.list(dir)) {
                is ApiResponse.Success -> {
                    names = listing.data.children.map { it.name }
                    ApiResponse.Success(Unit)
                }
                is ApiResponse.Error -> listing
            }
        }
        if (response is ApiResponse.Error) messages.show(response.error.filesystemText(application.resources), long = true)
        return names
    }

    /** Whether the host takes "Photo.jpg" and "photo.jpg" for the same file, as SMB shares do. */
    private fun ignoresCase(): Boolean = provider().kind == ProviderKind.SMB

    /** Uploads the files which waited: over the ones already there, or with [keepBoth] beside them under a free name. */
    fun confirmPending(keepBoth: Boolean) {
        val pending = state.value.pendingUpload ?: return
        state.update { it.copy(pendingUpload = null) }
        startUpload(pending, keepBoth)
    }

    fun cancelPending() {
        state.update { it.copy(pendingUpload = null) }
    }

    fun cancel() {
        job?.cancel()
    }

    private fun startUpload(pending: PendingFilesystemUpload, keepBoth: Boolean) {
        // Another one may have started while this one's folder was listed
        if (_progress.value != null) return
        val browse = provider().browse ?: return
        val dir = pending.dir
        val names = uploadNames(pending.items.map { it.name }, pending.existingNames, keepBoth, ignoresCase())
        val items = pending.items.zip(names) { item, name -> item.copy(name = name) }
        val totalBytes = items.sumOf { it.sizeBytes ?: 0L }.takeIf { it > 0 && items.all { item -> item.sizeBytes != null } }
        speedTracker.reset()
        _progress.value = FilesystemUploadProgress(items.first().name, 1, items.size, 0L, totalBytes)

        val transferId = "filesystem-upload-${nextTransferNumber++}"
        transfers.start(
            TransferInfo(transferId, TransferKind.UPLOAD, if (items.size == 1) items.first().name else application.resources.getQuantityString(R.plurals.common_files, items.size, items.size), totalBytes = totalBytes),
            onCancel = { cancel() }
        )

        job = scope.launch {
            var completedBytes = 0L
            val failures = mutableListOf<String>()
            var uploaded = 0
            var outcome = TransferOutcome.FAILED
            var outcomeMessage: String? = null
            val running = coroutineContext[Job]
            try {
                items.forEachIndexed { index, item ->
                    val response = uploadOne(browse, joinPath(dir, item.name), item.uri) { sent ->
                        // Called from inside the host's sending loop: a cancelled upload stops there
                        if (running?.isActive == false) throw CancellationException(application.getString(R.string.filesystem_the_upload_was_cancelled))
                        val overall = completedBytes + sent
                        val speed = speedTracker.update(overall)
                        transfers.progress(transferId, overall, totalBytes, speed, estimateEtaSeconds(totalBytes, overall, speed))
                        _progress.value = FilesystemUploadProgress(
                            currentFileName = item.name,
                            currentIndex = index + 1,
                            totalFiles = items.size,
                            uploadedBytes = overall,
                            totalBytes = totalBytes,
                            bytesPerSecond = speed,
                            etaSeconds = estimateEtaSeconds(totalBytes, overall, speed)
                        )
                    }
                    completedBytes += item.sizeBytes ?: 0L
                    // A host which reports the connection cut under a cancelled upload as an error: that's the cancel
                    ensureActive()
                    when (response) {
                        is ApiResponse.Success -> uploaded++
                        is ApiResponse.Error -> failures.add("${item.name}: ${response.error.filesystemText(application.resources)}")
                    }
                }
                if (failures.isEmpty()) {
                    outcome = TransferOutcome.COMPLETED
                    outcomeMessage = if (uploaded == 1) application.getString(R.string.filesystem_1_file_was_uploaded_to, dir) else application.getString(R.string.filesystem_files_were_uploaded_to, uploaded, dir)
                } else {
                    outcomeMessage = application.getString(R.string.filesystem_of_uploads_failed, failures.size, items.size, failures.first())
                }
                _progress.value = null
                if (uploaded > 0) messages.show(if (uploaded == 1) application.getString(R.string.filesystem_1_file_uploaded) else application.getString(R.string.filesystem_files_uploaded, uploaded))
                if (failures.isNotEmpty()) messages.show(failures.joinToString("\n"), long = true)
            } catch (e: CancellationException) {
                outcome = TransferOutcome.CANCELLED
                _progress.value = null
                messages.show(if (uploaded > 0) application.getString(R.string.filesystem_cancelled_after_uploads, uploaded) else application.getString(R.string.filesystem_upload_cancelled))
                throw e
            } finally {
                transfers.finish(transferId, outcome, outcomeMessage)
                whenUploaded(dir)
            }
        }
    }

    /**
     * Uploads one file to [path]. Never throws but for a cancel: a failure of the host or the network is an error result,
     * like any the host reports itself, so it fails that file and the next ones still go.
     */
    private suspend fun uploadOne(browse: BrowseOps, path: String, uri: Uri, onProgress: (sent: Long) -> Unit): ApiResponse<StorageNode> =
        try {
            browse.upload(path, uri, application, makeParents = false) { sent, _ -> onProgress(sent) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            ProviderLog.e("Filesystem", "uploading to '$path' failed: ${e.message}", e)
            ApiResponse.Error(ProviderError("upload_failed", e.message ?: application.getString(R.string.filesystem_the_upload_failed)))
        }
}
