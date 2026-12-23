package tools.senko.materialdrain.browser

import tools.senko.materialdrain.filesystem.FilesystemUiState
import androidx.compose.ui.res.pluralStringResource
import android.net.Uri
import tools.senko.materialdrain.ui.icons.filled.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope
import tools.senko.materialdrain.defaultTextUploadName
import tools.senko.materialdrain.textUploadFile
import tools.senko.materialdrain.ui.components.TextUploadEditor
import tools.senko.materialdrain.files.FileActionDialogs
import tools.senko.materialdrain.files.FileActionRequest
import tools.senko.materialdrain.files.FilesViewModel
import tools.senko.materialdrain.filesystem.FilesystemViewModel
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.settings.SEARCH_INDEX_DELETE_WARNING
import tools.senko.materialdrain.settings.isSearchIndex
import tools.senko.materialdrain.ui.components.ConfirmDialog
import tools.senko.materialdrain.ui.components.TextInputDialog
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R

/** Which of the browser's dialogs is open, and what it's about: opened by the actions of the screen and of its entries. */
internal class BrowserDialogState {
    // Of the open folder, from the ⋮ menu
    var newFolder by mutableStateOf(false)
    var importFiles by mutableStateOf(false)
    /** "Upload text" (Files and Filesystem): the text goes up as a .txt file, the way picked files do. */
    var textUpload by mutableStateOf(false)

    // Of entries of the filesystem
    var toRename by mutableStateOf<StorageNode?>(null)
    var toDelete by mutableStateOf<StorageNode?>(null)
    var deleteSelected by mutableStateOf(false)

    /** Files and list actions (delete, add to filesystem or to a list, remove from a list). */
    var fileAction by mutableStateOf<FileActionRequest?>(null)
}

/**
 * The open one of the browser's [dialogs], and the question about files whose names the folder has already.
 * [onStarted] is called once something was started with the [selectedEntries].
 */
@Composable
internal fun BrowserDialogs(
    dialogs: BrowserDialogState,
    mode: BrowserMode,
    filesystemViewModel: FilesystemViewModel,
    filesViewModel: FilesViewModel,
    fsState: FilesystemUiState,
    selectedEntries: List<StorageNode>,
    onUploadFiles: ((List<Uri>) -> Unit)?,
    onStarted: () -> Unit,
    onListDeleted: () -> Unit
) {
    val res = LocalResources.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    if (dialogs.textUpload) {
        TextUploadEditor(
            defaultName = remember { defaultTextUploadName().removeSuffix(".txt") },
            onConfirm = { name, text ->
                dialogs.textUpload = false
                val uploadMode = mode
                scope.launch {
                    val uri = withContext(Dispatchers.IO) { textUploadFile(context, text, name) }
                    when (uploadMode) {
                        BrowserMode.FILESYSTEM -> filesystemViewModel.onFilesPickedForUpload(listOf(uri), context)
                        BrowserMode.FILES -> onUploadFiles?.invoke(listOf(uri))
                        else -> {}
                    }
                }
            },
            onDismiss = { dialogs.textUpload = false }
        )
    }
    if (dialogs.newFolder) {
        TextInputDialog(
            title = stringResource(R.string.browser_new_folder),
            label = stringResource(R.string.browser_folder_name),
            confirmLabel = stringResource(R.string.browser_create),
            onConfirm = {
                filesystemViewModel.createFolder(it)
                dialogs.newFolder = false
            },
            onDismiss = { dialogs.newFolder = false }
        )
    }
    if (dialogs.importFiles) {
        TextInputDialog(
            title = stringResource(R.string.browser_import_files_by_id),
            label = stringResource(R.string.browser_file_ids),
            confirmLabel = stringResource(R.string.browser_import),
            singleLine = false,
            supportingText = stringResource(R.string.browser_separate_ids_with_spaces_or),
            onConfirm = {
                filesystemViewModel.importFilesById(it.split(',', ' ', '\n', '\t'))
                dialogs.importFiles = false
            },
            onDismiss = { dialogs.importFiles = false }
        )
    }
    dialogs.toRename?.let { entry ->
        TextInputDialog(
            title = if (entry.isDirectory) stringResource(R.string.browser_rename_folder) else stringResource(R.string.browser_rename_file),
            label = stringResource(R.string.browser_new_name),
            confirmLabel = stringResource(R.string.browser_rename),
            initialValue = entry.name,
            onConfirm = {
                filesystemViewModel.renameEntry(entry, it)
                dialogs.toRename = null
            },
            onDismiss = { dialogs.toRename = null }
        )
    }
    if (dialogs.deleteSelected) {
        val folderCount = selectedEntries.count { it.isDirectory }
        ConfirmDialog(
            title = pluralStringResource(R.plurals.browser_delete_items, selectedEntries.size, selectedEntries.size),
            text = (if (folderCount > 0) stringResource(R.string.browser_folders_are_deleted_with_everything) else "") +
                stringResource(R.string.browser_this_can_t_be_undone) +
                (if (selectedEntries.any { it.isSearchIndex() }) "\n\n" + res.getString(SEARCH_INDEX_DELETE_WARNING) else ""),
            confirmLabel = stringResource(R.string.browser_delete),
            isDestructive = true,
            onConfirm = {
                filesystemViewModel.deleteEntries(selectedEntries)
                onStarted()
                dialogs.deleteSelected = false
            },
            onDismiss = { dialogs.deleteSelected = false }
        )
    }
    dialogs.toDelete?.let { entry ->
        ConfirmDialog(
            title = if (entry.isSearchIndex()) stringResource(R.string.browser_delete_the_search_index) else if (entry.isDirectory) stringResource(R.string.browser_delete_folder) else stringResource(R.string.browser_delete_file),
            text = if (entry.isSearchIndex()) {
                res.getString(SEARCH_INDEX_DELETE_WARNING)
            } else if (entry.isDirectory) {
                stringResource(R.string.browser_and_everything_inside_it_will, entry.name)
            } else {
                stringResource(R.string.browser_will_be_deleted_this_cannot, entry.name)
            },
            confirmLabel = if (entry.isSearchIndex()) stringResource(R.string.browser_delete_anyway) else stringResource(R.string.browser_delete),
            isDestructive = true,
            onConfirm = {
                filesystemViewModel.deleteEntry(entry)
                dialogs.toDelete = null
            },
            onDismiss = { dialogs.toDelete = null }
        )
    }
    fsState.pendingUpload?.let { pending ->
        val names = pending.conflictingNames
        ConfirmDialog(
            title = stringResource(R.string.browser_replace_existing_files),
            text = pluralStringResource(
                R.plurals.browser_files_already_exist_here_and,
                names.size,
                names.size,
                names.take(5).joinToString(", ") + if (names.size > 5) ", …" else ""
            ),
            confirmLabel = stringResource(R.string.browser_overwrite),
            isDestructive = true,
            otherLabel = stringResource(R.string.browser_keep_both),
            onOther = { filesystemViewModel.confirmPendingUpload(keepBoth = true) },
            onConfirm = { filesystemViewModel.confirmPendingUpload(keepBoth = false) },
            onDismiss = { filesystemViewModel.cancelPendingUpload() }
        )
    }
    FileActionDialogs(
        request = dialogs.fileAction,
        filesViewModel = filesViewModel,
        filesystemViewModel = filesystemViewModel,
        onDismiss = { dialogs.fileAction = null },
        onStarted = onStarted,
        onListDeleted = onListDeleted
    )
}
