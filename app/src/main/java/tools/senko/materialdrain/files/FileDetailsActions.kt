package tools.senko.materialdrain.files

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import tools.senko.materialdrain.ui.icons.filled.FolderZip
import androidx.compose.animation.Crossfade
import tools.senko.materialdrain.ui.theme.AppShapes
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.automirrored.filled.OpenInNew
import tools.senko.materialdrain.ui.icons.filled.Delete
import tools.senko.materialdrain.ui.icons.filled.Download
import tools.senko.materialdrain.ui.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.StateFlow
import tools.senko.materialdrain.ui.LocalReduceMotion
import tools.senko.materialdrain.util.formatSize
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ThemePreviews
import tools.senko.materialdrain.ui.preview.PreviewSamples
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import tools.senko.materialdrain.download.DownloadStatus
import tools.senko.materialdrain.download.DownloadsState
import tools.senko.materialdrain.download.FileDownloadState

/** What a file's details do, handed to [FileDetailsScreen]: FilesViewModel's in the app, nothing in a preview. */
class FileDetailsActions(
    val loadPreview: () -> Unit = {},
    /** Copies the file into the app for its preview (a PDF, a file inside an archive), see FilesViewModel.loadCopy */
    val loadCopy: () -> Unit = {},
    /** Loads a text that's too big for the preview anyway (see FilesViewModel.loadWholeText) */
    val loadWholeText: () -> Unit = {},
    /** Opens the archive as a folder; null for a file that isn't one, or can't be looked inside */
    val browseArchive: (() -> Unit)? = null,
    /** Looks inside the archive again, after it couldn't be */
    val retryArchive: () -> Unit = {},
    val download: () -> Unit = {},
    val cancelDownload: () -> Unit = {},
    val delete: () -> Unit = {},
    /** Shares the file itself with another app, for a host whose files have no link (see DownloadManager.shareFile) */
    val shareFile: (() -> Unit)? = null,
    /**
     * Goes to the file beside this one of the same kind (see FileGroup) from the fullscreen view, false when there's
     * none; null for no swiping there
     */
    val openNeighbour: ((toNext: Boolean) -> Boolean)? = null
)

// ---- Actions ----

/** How long the Download button waits for the second tap that starts the download. */
private const val CONFIRM_WINDOW_MS = 3_000L

private val ActionHeight = 48.dp
private val ActionShape = AppShapes.Large

/**
 * The download of [key], read in a scope of its own: its progress ticks then redraw only [content], not the whole page
 * (with its preview) around it.
 */
@Composable
internal fun WithDownload(downloads: StateFlow<DownloadsState>, key: String, content: @Composable (FileDownloadState?) -> Unit) {
    val state by downloads.collectAsState()
    content(state.active[key])
}

/**
 * Opens an archive as a folder, over [ActionRow] and as wide: under its name, what's inside once that's known
 * ([archive]; null while the data saver keeps the app from looking). When it couldn't be looked inside, it says why, and
 * tries again when it's tapped.
 */
@Composable
internal fun BrowseButton(archive: ArchiveSummary?, onBrowse: () -> Unit, onRetry: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val error = archive?.error
    val files = archive?.fileCount
    val inside = when {
        archive == null -> null
        error != null -> error
        files == null -> stringResource(R.string.files_looking_inside)
        else -> stringResource(R.string.files_unpacked, pluralStringResource(R.plurals.common_files, files, files), formatSize(archive.unpackedBytes))
    }
    Surface(
        onClick = if (error != null) onRetry else onBrowse,
        shape = ActionShape,
        color = if (error != null) colors.surfaceContainerHigh else colors.secondaryContainer,
        contentColor = if (error != null) colors.onSurface else colors.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.heightIn(min = ActionHeight).padding(horizontal = 16.dp, vertical = 6.dp)
        ) {
            Icon(Icons.Filled.FolderZip, contentDescription = null, modifier = Modifier.size(20.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (error != null) stringResource(R.string.files_can_t_browse_this_archive) else stringResource(R.string.browser_browse),
                    style = MaterialTheme.typography.labelLarge
                )
                if (inside != null) {
                    // Fades from what it's doing to what it found, in the same line
                    Crossfade(inside, animationSpec = tween(if (LocalReduceMotion.current) 0 else 200), label = "insideTheArchive") {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalContentColor.current.copy(alpha = 0.8f),
                            maxLines = if (error != null) 3 else 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Icon(
                if (error != null) Icons.Filled.Refresh else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = if (error != null) stringResource(R.string.browser_retry) else null,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * The file's actions in one row: the download button, which takes the room there is, then Share and Delete as buttons
 * of their own icon.
 *
 * The download button goes through the download (see [DownloadButton]): with [confirmDownload], tapped once it asks to be
 * tapped again (a slip of the finger doesn't start a download of what may be gigabytes), while it runs it shows the
 * progress and stops the download when tapped, and once the file is saved it opens it.
 */
@Composable
internal fun ActionRow(
    download: FileDownloadState?,
    confirmDownload: Boolean,
    canDownload: Boolean,
    shareUrl: String?,
    canDelete: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onOpen: (Uri) -> Unit,
    onShare: (String) -> Unit,
    onDelete: () -> Unit,
    onShareFile: (() -> Unit)? = null
) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            kotlinx.coroutines.delay(CONFIRM_WINDOW_MS)
            armed = false
        }
    }
    val running = download != null && (download.status == DownloadStatus.PENDING || download.status == DownloadStatus.DOWNLOADING)
    val saved = download?.takeIf { it.status == DownloadStatus.COMPLETED }?.targetUri
    LaunchedEffect(running) { if (running) armed = false }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        DownloadButton(
            download = download,
            running = running,
            saved = saved,
            armed = armed,
            enabled = canDownload || running || saved != null,
            onClick = when {
                running -> onCancel
                saved != null -> { { onOpen(saved) } }
                armed || !confirmDownload -> { { armed = false; onDownload() } }
                else -> { { armed = true } }
            },
            modifier = Modifier.weight(1f)
        )
        if (shareUrl != null) {
            IconAction(Icons.Filled.Share, stringResource(R.string.files_share_the_link), onClick = { onShare(shareUrl) })
        } else if (onShareFile != null) {
            // No link to share: the file itself
            IconAction(Icons.Filled.Share, stringResource(R.string.files_share_the_file), onClick = onShareFile)
        }
        if (canDelete) IconAction(Icons.Filled.Delete, stringResource(R.string.browser_delete), onClick = onDelete, destructive = true)
    }
}

/** What the download button shows, each with its own label and icon (see [DownloadButton]). */
private enum class DownloadButtonState { IDLE, FAILED, ARMED, RUNNING, SAVED }

/**
 * The download button of [ActionRow]. Its colour fades between states, and its label and icon slide from one state to the
 * next; asked for the second tap, a bar along its bottom runs down the time left for it. A label that doesn't fit the
 * room the row leaves gets a smaller font rather than being cut off.
 */
@Composable
private fun DownloadButton(
    download: FileDownloadState?,
    running: Boolean,
    saved: Uri?,
    armed: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val state = when {
        running -> DownloadButtonState.RUNNING
        saved != null -> DownloadButtonState.SAVED
        armed -> DownloadButtonState.ARMED
        download?.status == DownloadStatus.FAILED -> DownloadButtonState.FAILED
        else -> DownloadButtonState.IDLE
    }
    // Asking for the second tap, it stands out in the stronger colour
    val container by animateColorAsState(if (armed) colors.primary else colors.primaryContainer, label = "downloadButtonColor")
    val content by animateColorAsState(if (armed) colors.onPrimary else colors.onPrimaryContainer, label = "downloadButtonContent")
    // The time left for the second tap, from full to empty
    val countdown = remember { Animatable(0f) }
    LaunchedEffect(armed) {
        if (armed) {
            countdown.snapTo(1f)
            countdown.animateTo(0f, tween(CONFIRM_WINDOW_MS.toInt(), easing = LinearEasing))
        } else {
            countdown.snapTo(0f)
        }
    }
    val reduceMotion = LocalReduceMotion.current

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = ActionShape,
        color = container,
        contentColor = content,
        modifier = modifier.height(ActionHeight)
    ) {
        Box {
            AnimatedContent(
                targetState = state,
                transitionSpec = {
                    if (reduceMotion) {
                        fadeIn(tween(100)) togetherWith fadeOut(tween(100))
                    } else {
                        (slideInVertically(tween(220)) { it / 2 } + fadeIn(tween(220))) togetherWith
                            (slideOutVertically(tween(180)) { -it / 2 } + fadeOut(tween(140)))
                    }
                },
                contentAlignment = Alignment.Center,
                label = "downloadButtonState",
                modifier = Modifier.fillMaxSize()
            ) { shown ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp)
                        .graphicsLayer { alpha = if (enabled) 1f else 0.38f }
                ) {
                    Box(modifier = Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                        when (shown) {
                            DownloadButtonState.RUNNING -> {
                                val progress = download?.progressFraction ?: 0f
                                if (progress > 0f) {
                                    CircularProgressIndicator(progress = { progress }, modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
                                } else {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
                                }
                            }
                            DownloadButtonState.SAVED -> Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(20.dp))
                            else -> Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    val label = when (shown) {
                        DownloadButtonState.RUNNING -> {
                            val percent = download?.progressFraction?.takeIf { it > 0f }?.let { " · ${(it * 100).toInt()}%" }.orEmpty()
                            stringResource(R.string.files_cancel, percent)
                        }
                        DownloadButtonState.SAVED -> stringResource(R.string.browser_open)
                        DownloadButtonState.ARMED -> stringResource(R.string.files_tap_again)
                        DownloadButtonState.FAILED -> stringResource(R.string.files_retry_download)
                        DownloadButtonState.IDLE -> stringResource(R.string.browser_download)
                    }
                    val style = MaterialTheme.typography.labelLarge
                    BasicText(
                        text = label,
                        style = style.copy(color = LocalContentColor.current),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp)
                    )
                }
            }
            // The countdown of the second tap, along the bottom edge
            if (countdown.value > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(countdown.value)
                        .height(3.dp)
                        .background(LocalContentColor.current.copy(alpha = 0.45f))
                )
            }
        }
    }
}

@Composable
private fun IconAction(icon: ImageVector, description: String, onClick: () -> Unit, destructive: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = ActionShape,
        color = if (destructive) colors.errorContainer.copy(alpha = 0.6f) else colors.surfaceContainerHigh,
        contentColor = if (destructive) colors.onErrorContainer else colors.onSurface,
        modifier = Modifier.size(ActionHeight)
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = description, modifier = Modifier.size(20.dp)) }
    }
}

// ---- Previews ----

/** The Browse button in each of its looks: not looked inside, looking, known, failed. */
@ThemePreviews
@Composable
private fun BrowseButtonPreview() {
    val ref = PreviewSamples.archive.ref
    PreviewTheme(padding = 16.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(
                null,
                ArchiveSummary(ref),
                ArchiveSummary(ref, fileCount = 214, unpackedBytes = 1_288_490_188),
                ArchiveSummary(ref, error = "This archive is protected with a password.")
            ).forEach { BrowseButton(it, onBrowse = {}, onRetry = {}) }
        }
    }
}

/** The action row in each of its download button's looks: ready, asking for a second tap, saved, failed. */
@ThemePreviews
@Composable
private fun ActionRowPreview() {
    PreviewTheme(padding = 16.dp) {
        val file = PreviewSamples.image
        fun download(status: DownloadStatus) = FileDownloadState(
            fileId = file.key, fileName = file.name, totalBytes = file.size, status = status,
            targetUri = if (status == DownloadStatus.COMPLETED) Uri.EMPTY else null
        )
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(null, null, download(DownloadStatus.COMPLETED), download(DownloadStatus.FAILED)).forEachIndexed { index, download ->
                DownloadButton(
                    download = download,
                    running = false,
                    saved = download?.targetUri,
                    armed = index == 1,
                    enabled = true,
                    onClick = {}
                )
            }
        }
    }
}
