package tools.senko.materialdrain.browser

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tools.senko.materialdrain.files.FloatingBottomBar
import tools.senko.materialdrain.ui.icons.filled.Close
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import androidx.compose.foundation.lazy.items
import tools.senko.materialdrain.ui.icons.filled.Upload
import androidx.compose.ui.platform.LocalContext
import tools.senko.materialdrain.filesystem.FilesystemViewModel
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.filesystem.FilesystemUiState

/**
 * Files shared from another app (or picked with the Upload shortcut), waiting for the screen they go into, whichever
 * the user goes to (see App.kt): the browser that takes them sends them there, then calls [onSent]; [onCancel] drops them.
 */
class SharedUpload(val uris: List<Uri>, val onSent: () -> Unit, val onCancel: () -> Unit) {
    val count: Int get() = uris.size
}

/**
 * Something waiting at the bottom of a browser for the place it goes, which the user browses to (see [DestinationBar]):
 * shared files on their way to a screen, entries being moved to another folder. [title] says what waits; [destination]
 * where it would go from here, or null where it can't, which [unavailable] says why; [confirmLabel] is the button which
 * sends it there ([onConfirm]), [onCancel] drops it, which the ✕ says with [cancelDescription].
 */
class DestinationRequest(
    val title: String,
    val destination: String?,
    val unavailable: String,
    val confirmLabel: String,
    val cancelDescription: String,
    val onConfirm: () -> Unit,
    val onCancel: () -> Unit
)

/**
 * The bar at the bottom of a browser while [request] waits for its place, in the selection bar's place and look (see
 * FloatingBottomBar): what waits, where it would go, and the button which sends it there.
 */
@Composable
fun DestinationBar(request: DestinationRequest?) {
    // Kept while it slides out, when what waited is already gone
    var last by remember { mutableStateOf(request) }
    if (request != null && request !== last) SideEffect { last = request }
    FloatingBottomBar(visible = request != null) {
        val shown = request ?: last ?: return@FloatingBottomBar
        IconButton(onClick = shown.onCancel) { Icon(Icons.Filled.Close, contentDescription = shown.cancelDescription) }
        Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Text(
                text = shown.title,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = shown.destination?.let { stringResource(R.string.browser_into, it) } ?: shown.unavailable,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Button(onClick = shown.onConfirm, enabled = shown.destination != null, modifier = Modifier.padding(end = 4.dp)) {
            Text(shown.confirmLabel)
        }
    }
}

/**
 * The bar of what waits at the bottom of a browser for its place (see DestinationBar), as [BrowserScreen] works it out:
 * the entries being moved ([pendingMove], into the folder that's open), else the files shared to the app
 * ([sharedUpload]), into this screen where it takes them; nothing while items are selected, whose bar has the place.
 */
@Composable
internal fun rememberDestinationBar(
    mode: BrowserMode,
    selectionMode: Boolean,
    pendingMove: List<StorageNode>,
    movedFolders: List<String>,
    sharedUpload: SharedUpload?,
    fsState: FilesystemUiState,
    canUploadFs: Boolean,
    fsUploadBusy: Boolean,
    filesystemViewModel: FilesystemViewModel,
    onUploadFiles: ((List<Uri>) -> Unit)?
): DestinationRequest? {
    if (selectionMode) return null
    val context = LocalContext.current
    val folderName = fsState.pathSegments.lastOrNull()?.name ?: fsState.hostName
    if (mode == BrowserMode.FILESYSTEM && pendingMove.isNotEmpty()) {
        val here = fsState.currentPath.trim('/')
        val insideMoved = movedFolders.any { here == it || here.startsWith("$it/") }
        val alreadyHere = pendingMove.all { it.ref.path.trim('/').substringBeforeLast('/', "") == here }
        val canMoveHere = fsState.canWrite && !fsState.isModifying && !insideMoved && !alreadyHere
        return DestinationRequest(
            title = if (pendingMove.size == 1) stringResource(R.string.browser_moving, pendingMove.first().name) else stringResource(R.string.browser_moving_items, pendingMove.size),
            destination = folderName.takeIf { canMoveHere },
            unavailable = when {
                insideMoved -> stringResource(R.string.browser_not_into_a_folder_that)
                alreadyHere -> stringResource(R.string.browser_already_in_this_folder_open)
                else -> stringResource(R.string.browser_open_a_folder_that_can)
            },
            confirmLabel = stringResource(R.string.browser_move_here),
            cancelDescription = stringResource(R.string.browser_leave_them_where_they_are),
            onConfirm = { filesystemViewModel.moveHere() },
            onCancel = { filesystemViewModel.cancelMove() }
        )
    }
    val shared = sharedUpload ?: return null
    // Where this screen puts them: the folder that's open, the host's own files; a list takes no files of its own
    val destination = when (mode) {
        BrowserMode.FILESYSTEM -> folderName.takeIf { fsState.canWrite && canUploadFs && !fsState.isModifying && !fsUploadBusy }
        BrowserMode.FILES -> stringResource(R.string.browser_your_files).takeIf { onUploadFiles != null }
        BrowserMode.LISTS -> null
    }
    return DestinationRequest(
        title = if (shared.count == 1) stringResource(R.string.browser_1_shared_file) else stringResource(R.string.browser_shared_files, shared.count),
        destination = destination,
        unavailable = when (mode) {
            BrowserMode.FILESYSTEM -> stringResource(R.string.browser_open_a_folder_that_can)
            BrowserMode.FILES -> stringResource(R.string.browser_this_host_takes_no_uploads)
            BrowserMode.LISTS -> stringResource(R.string.browser_go_to_files_or_a)
        },
        confirmLabel = stringResource(R.string.browser_upload_here),
        cancelDescription = stringResource(R.string.browser_don_t_upload_the_shared),
        // Only where there's a destination: the button is off elsewhere
        onConfirm = {
            when (mode) {
                BrowserMode.FILESYSTEM -> filesystemViewModel.onFilesPickedForUpload(shared.uris, context)
                BrowserMode.FILES -> onUploadFiles?.invoke(shared.uris)
                BrowserMode.LISTS -> Unit
            }
            if (destination != null) shared.onSent()
        },
        onCancel = shared.onCancel
    )
}

// ---- Previews ----

/** Three shared files on their way into a folder; and items being moved, over a folder they can't go into. */
@ThemePreviews
@Composable
private fun DestinationBarPreview() {
    PreviewTheme {
        Column {
            DestinationBar(DestinationRequest("3 shared files", "Holiday photos", "", "Upload here", "", {}, {}))
            DestinationBar(DestinationRequest("Moving 2 items", null, "Already in this folder", "Move here", "", {}, {}))
        }
    }
}
