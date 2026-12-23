package tools.senko.materialdrain.filesystem

import tools.senko.materialdrain.provider.api.StorageRef
import android.net.Uri
import tools.senko.materialdrain.UiMessages
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.settings.isSearchIndex

data class FilesystemUiState(
    val hostName: String = "",
    // Loading from the start: until the tab is first shown and lists its folder, it has nothing to show, which isn't empty
    val isLoading: Boolean = true,
    val currentPath: String = "",
    /** Whether [currentPath] was opened by the user (a folder, a crumb, up): only those slide in, see BrowserContent */
    val openedByUser: Boolean = false,
    val pathSegments: List<PathSegment> = emptyList(), // Name and full path for breadcrumbs
    val children: List<StorageNode> = emptyList(),
    val canWrite: Boolean = false,
    val canDelete: Boolean = false,
    val canImport: Boolean = false,
    val errorMessage: String? = null,
    val apiKeyMissingError: Boolean = false,
    val apiKey: String = "", // Exposed API Key, only the built-in Pixeldrain needs it

    // Modifications (create folder, rename, move, delete, import); their outcome goes to the snackbar (see UiMessages)
    val isModifying: Boolean = false,

    // Uploads into the current directory (their progress is FilesystemViewModel.uploadProgress)
    val pendingUpload: PendingFilesystemUpload? = null, // Waiting for the user to confirm overwriting existing files

    // The pixeldrain search index is useless to nearly everyone, hidden unless the user turns that off in the settings
    val hideSearchIndex: Boolean = true
) {
    /**
     * [children] without the entries which are hidden by the settings. Computed once per state, so the screen gets the same
     * list between recompositions (a new list each time would restart everything which depends on it).
     */
    val visibleChildren: List<StorageNode> by lazy {
        if (hideSearchIndex) children.filterNot { it.isSearchIndex() } else children
    }
}

/**
 * Everything found so far under [root] (the folder the search was opened in) and all its subfolders, for the search to
 * match against. Filled in level by level while [done] is false: the folders closest to [root] come first.
 */
data class FolderTreeIndex(
    val root: String,
    val nodes: List<StorageNode> = emptyList(),
    val foldersScanned: Int = 0,
    val foldersFailed: Int = 0,
    val done: Boolean = false
)

data class PathSegment(
    val name: String,
    val fullPath: String
)

/** @param lastModifiedMillis when the file was last changed on the device, for uploading in that order */
data class FilesystemUploadItem(val uri: Uri, val name: String, val sizeBytes: Long?, val lastModifiedMillis: Long? = null)

/**
 * An archive to open as a folder, by its [ref] on the host. Opened again later ([openedAt]) it's another one, so it starts
 * at its top.
 */
data class OpenArchive(val ref: StorageRef, val name: String, val openedAt: Long = System.currentTimeMillis())

/**
 * Files picked to go into the folder [dir], waiting for what to do with the ones whose name it already has
 * ([conflictingNames], of all its [existingNames]).
 */
data class PendingFilesystemUpload(
    val dir: String,
    val items: List<FilesystemUploadItem>,
    val conflictingNames: List<String>,
    val existingNames: List<String>
)

data class FilesystemUploadProgress(
    val currentFileName: String,
    val currentIndex: Int,
    val totalFiles: Int,
    val uploadedBytes: Long,
    val totalBytes: Long?,
    val bytesPerSecond: Long = 0L,
    val etaSeconds: Long? = null
)
