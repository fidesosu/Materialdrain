package tools.senko.materialdrain.files

import tools.senko.materialdrain.util.copyToClipboard
import tools.senko.materialdrain.ui.media.InlineFileCopy
import androidx.compose.runtime.rememberUpdatedState
import tools.senko.materialdrain.filesystem.OpenArchive
import tools.senko.materialdrain.ui.media.MediaScrim
import tools.senko.materialdrain.ui.theme.AppShapes
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.filled.AutoDelete
import tools.senko.materialdrain.ui.icons.filled.CalendarToday
import tools.senko.materialdrain.ui.icons.filled.Category
import tools.senko.materialdrain.ui.icons.filled.DataSaverOn
import tools.senko.materialdrain.ui.icons.filled.Edit
import tools.senko.materialdrain.ui.icons.filled.Fingerprint
import tools.senko.materialdrain.ui.icons.filled.Folder
import tools.senko.materialdrain.ui.icons.filled.ImageNotSupported
import tools.senko.materialdrain.ui.icons.filled.Link
import tools.senko.materialdrain.ui.icons.filled.Numbers
import tools.senko.materialdrain.ui.icons.filled.Straighten
import tools.senko.materialdrain.ui.icons.filled.Visibility
import tools.senko.materialdrain.ui.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import coil3.compose.AsyncImage
import coil3.imageLoader
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import tools.senko.materialdrain.provider.api.PixeldrainRichDetails
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.settings.LocalDataSaver
import tools.senko.materialdrain.ui.LocalBlurredBackdrop
import tools.senko.materialdrain.ui.LocalBottomInset
import tools.senko.materialdrain.text.CodePreview
import tools.senko.materialdrain.text.CodePreviewLoading
import tools.senko.materialdrain.text.MarkdownPreview
import tools.senko.materialdrain.text.isMarkdown
import tools.senko.materialdrain.ui.components.DotScrollbar
import tools.senko.materialdrain.ui.components.ExpandableText
import tools.senko.materialdrain.ui.components.FileIcon
import tools.senko.materialdrain.ui.components.fileKindLabel
import tools.senko.materialdrain.ui.media.SongDetailsPlayer
import tools.senko.materialdrain.ui.media.BlurredBackdrop
import tools.senko.materialdrain.ui.media.FullScreenContent
import tools.senko.materialdrain.ui.media.FullScreenFile
import tools.senko.materialdrain.ui.media.FullScreenFileDialog
import tools.senko.materialdrain.ui.media.InlineImagePreview
import tools.senko.materialdrain.ui.media.InlinePdfPreview
import tools.senko.materialdrain.ui.media.InlineVideoPreview
import tools.senko.materialdrain.ui.media.MediaCardShape
import tools.senko.materialdrain.ui.media.SongQueue
import androidx.compose.ui.graphics.Shape
import tools.senko.materialdrain.ui.media.imageRequest
import tools.senko.materialdrain.util.formatApiDateTimeString
import tools.senko.materialdrain.util.formatSize
import java.text.NumberFormat
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ScreenPreviews
import tools.senko.materialdrain.ui.preview.PreviewSamples
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.ui.platform.LocalInspectionMode
import tools.senko.materialdrain.ui.preview.LongScreenPreviews
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import coil3.request.crossfade
import tools.senko.materialdrain.archive.archiveRefOf
import tools.senko.materialdrain.archive.isInArchive
import tools.senko.materialdrain.download.DownloadStatus
import tools.senko.materialdrain.download.DownloadsState
import tools.senko.materialdrain.download.FileDownloadState
import tools.senko.materialdrain.download.OpenableDownload
import tools.senko.materialdrain.download.openDownloadedFile
import tools.senko.materialdrain.text.isTextFile
import tools.senko.materialdrain.text.languageFor

@Composable
@androidx.media3.common.util.UnstableApi
fun FileDetailsScreen(
    fileInfo: StorageNode,
    filesViewModel: FilesViewModel,
    context: Context,
    snackbarHostState: SnackbarHostState,
    /** Look and feel, Swipe between files: also in the fullscreen preview */
    swipeBetweenFiles: Boolean = false,
    /** Opens an archive as a folder, in the tab the details were opened from; null where there's no such tab */
    onBrowseArchive: ((OpenArchive) -> Unit)? = null
) {
    val uiState by filesViewModel.uiState.collectAsState()
    val confirmDownload by filesViewModel.confirmDownloadTap.collectAsState()
    val openArchive by rememberUpdatedState(onBrowseArchive)
    FileDetailsScreen(
        fileInfo = fileInfo,
        uiState = uiState,
        thumbnailUrl = filesViewModel.previewThumbnailFor(fileInfo),
        rawFileUrl = filesViewModel.rawUrlFor(fileInfo).orEmpty(),
        shareUrl = filesViewModel.shareUrlFor(fileInfo),
        canDelete = filesViewModel.canDelete(fileInfo),
        downloads = filesViewModel.downloads,
        confirmDownload = confirmDownload,
        songQueue = remember(filesViewModel, fileInfo, uiState.archiveMedia) { filesViewModel.songQueueFor(fileInfo) },
        actions = remember(filesViewModel, fileInfo, swipeBetweenFiles, onBrowseArchive != null) {
            FileDetailsActions(
                loadPreview = filesViewModel::loadPreview,
                loadCopy = filesViewModel::loadCopy,
                loadWholeText = filesViewModel::loadWholeText,
                browseArchive = if (onBrowseArchive == null) null else {
                    filesViewModel.archiveRefOf(fileInfo)?.let { ref -> { openArchive?.invoke(OpenArchive(ref, fileInfo.name)) } }
                },
                retryArchive = filesViewModel::retryArchive,
                download = { filesViewModel.initiateDownloadFile(fileInfo) },
                cancelDownload = { filesViewModel.cancelDownload(fileInfo) },
                delete = { filesViewModel.initiateDeleteFile(fileInfo) },
                shareFile = { filesViewModel.shareFile(fileInfo) },
                openNeighbour = if (swipeBetweenFiles) { toNext -> filesViewModel.openNeighbour(toNext, withinGroup = true) } else null
            )
        },
        context = context,
        snackbarHostState = snackbarHostState
    )
}

/**
 * The details of [fileInfo] drawn from [uiState] and what's known of the file at the host ([thumbnailUrl] to [canDelete]),
 * its download from [downloads]; what it does goes to [actions]. See the previews at the end of the file.
 */
@Composable
@androidx.media3.common.util.UnstableApi
fun FileDetailsScreen(
    fileInfo: StorageNode,
    uiState: FilesUiState,
    thumbnailUrl: String?,
    rawFileUrl: String,
    shareUrl: String?,
    canDelete: Boolean,
    downloads: StateFlow<DownloadsState>,
    confirmDownload: Boolean,
    actions: FileDetailsActions,
    context: Context,
    snackbarHostState: SnackbarHostState,
    /** A song's list, which the background player goes on with after it (see SongDetailsPlayer) */
    songQueue: SongQueue? = null
) {
    // The app's texts, for those its callbacks show
    val res = LocalResources.current
    val localContext = LocalContext.current
    val inPreview = LocalInspectionMode.current
    val coroutineScope = rememberCoroutineScope()

    // Whether the file is open fullscreen (a picture, a video, a text or a PDF). It shows the file the page shows, which a
    // swipe there changes
    var fullScreenOpen by remember { mutableStateOf(false) }
    // From the frame after the page opens; a preview (in Android Studio) shows one frame, so at once there
    var showPreviews by remember { mutableStateOf(inPreview) }

    // A file without an id is a path in the filesystem, which is private: only that needs the login for previews
    val isFilesystemFile = fileInfo.ref.id == null
    val rich = fileInfo.richDetails as? PixeldrainRichDetails
    val actualThumbnailUrl = thumbnailUrl
    val rawFileApiUrl = rawFileUrl

    LaunchedEffect(fileInfo.key) {
        showPreviews = true
    }

    val previewType = fileInfo.previewMimeType()

    // A picture, song or video inside an archive, until it's read out of it: there's nothing to show it from before
    val archiveMedia = uiState.archiveMedia?.takeIf { it !is FileCopyState.Ready }
    val mediaName = when {
        previewType?.startsWith("audio/") == true -> stringResource(R.string.files_held_song)
        previewType?.startsWith("video/") == true -> stringResource(R.string.files_held_video)
        else -> stringResource(R.string.files_held_picture)
    }
    val isMedia = listOf("image/", "audio/", "video/").any { previewType?.startsWith(it) == true }

    /** Copies [text] and says so, naming [what] was copied. */
    fun copy(what: String, text: String) {
        copyToClipboard(localContext, what, text)
        coroutineScope.launch { snackbarHostState.showSnackbar(res.getString(R.string.files_what_copied, what)) }
    }

    if (fullScreenOpen) {
        // Only the private filesystem needs the login for previews
        val songApiKey = uiState.apiKey.takeIf { isFilesystemFile && it.isNotBlank() }
        val textFile = isTextFile(fileInfo.name, previewType)
        val wholeText = uiState.textPreviewFullContent ?: uiState.textPreviewContent
        val textLanguage = remember(fileInfo.name, wholeText != null) {
            languageFor(fileInfo.name, wholeText?.lineSequence()?.firstOrNull())
        }
        val content = when {
            archiveMedia != null -> FullScreenContent.Copying(mediaName, archiveMedia)
            uiState.previewHeld && isMedia && fileInfo.isInArchive -> FullScreenContent.Held(mediaName)
            previewType?.startsWith("image/") == true || previewType?.startsWith("video/") == true -> FullScreenContent.Media
            previewType?.startsWith("audio/") == true -> FullScreenContent.Song(songQueue, songApiKey)
            uiState.previewHeld && (textFile || isPdf(fileInfo.name, previewType)) ->
                FullScreenContent.Held(if (textFile) stringResource(R.string.files_the_text) else stringResource(R.string.files_the_pdf))
            isPdf(fileInfo.name, previewType) -> FullScreenContent.Pdf(uiState.pdfPreview)
            textFile -> FullScreenContent.Text(
                text = wholeText.takeIf { !uiState.isLoadingTextPreview },
                language = textLanguage,
                error = uiState.textPreviewErrorMessage,
                canLoadAnyway = uiState.textPreviewCanLoadAnyway
            )
            else -> FullScreenContent.None
        }
        FullScreenFileDialog(
            file = FullScreenFile(fileInfo.key, rawFileApiUrl.toUri(), previewType, actualThumbnailUrl, fileInfo.name, content),
            apiKey = uiState.apiKey,
            onDismissRequest = { fullScreenOpen = false },
            onSwipe = actions.openNeighbour,
            onLoad = {
                if (uiState.previewHeld) actions.loadPreview() else actions.loadCopy()
            },
            onLoadAnyway = actions.loadWholeText
        )
    }

    val scrollState = rememberScrollState()
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(start = 16.dp, end = 16.dp)
        ) {
            // Only the private filesystem needs the login for previews
            val previewApiKey = uiState.apiKey.takeIf { isFilesystemFile && it.isNotBlank() }
            // A picture, video, song, PDF or text preview starts just under the top bar, with a little room; anything else
            // keeps more. Held back by the data saver, a preview keeps its frame in the same place (see HeldPreview)
            val mediaPreviewFirst = showPreviews &&
                (previewType?.startsWith("image/") == true || previewType?.startsWith("video/") == true || previewType?.startsWith("audio/") == true ||
                    isPdf(fileInfo.name, previewType) || isTextFile(fileInfo.name, previewType))
            if (!mediaPreviewFirst) Spacer(Modifier.height(16.dp))
            val mediaPadding = PaddingValues(top = 8.dp, bottom = 8.dp)
            if (showPreviews && uiState.previewHeld) {
                // The data saver holds it back: its frame, to load it, for a file that has something to preview
                if (previewType?.startsWith("audio/") == true && !fileInfo.isInArchive) {
                    // A song only streams once it's played anyway: the player as always. Its cover is its thumbnail (read
                    // out of the song, see MediaCovers), which the file list has loaded already when the data saver lets
                    // thumbnails show, so it costs nothing; otherwise it waits to be tapped
                    val cover = actualThumbnailUrl?.takeIf { LocalDataSaver.current.showsThumbnail(it) }
                    SongDetailsPlayer(
                        audioUri = rawFileApiUrl.toUri(),
                        apiKey = previewApiKey,
                        title = fileInfo.name,
                        artist = null,
                        album = null,
                        albumArtSource = cover,
                        durationHintMillis = null,
                        outerPadding = mediaPadding,
                        onLoadArt = if (cover == null) actions.loadPreview else null,
                        queue = songQueue
                    )
                } else {
                    val canPreview = (isMedia && fileInfo.isInArchive) || isTextFile(fileInfo.name, previewType) || isPdf(fileInfo.name, previewType) ||
                        actualThumbnailUrl != null || listOf("image/", "video/").any { previewType?.startsWith(it) == true }
                    if (canPreview) {
                        HeldPreview(fileInfo, previewType, actualThumbnailUrl, previewApiKey, mediaPadding, onLoad = actions.loadPreview)
                    }
                }
            } else if (showPreviews) {
                val pdfPreview = uiState.pdfPreview
                if (archiveMedia != null) {
                    InlineFileCopy(archiveMedia, mediaName, previewType, outerPadding = mediaPadding, onLoad = actions.loadCopy)
                } else if (previewType?.startsWith("image/") == true) {
                    InlineImagePreview(
                        imageSource = rawFileApiUrl,
                        thumbnailSource = actualThumbnailUrl,
                        contentDescription = stringResource(R.string.files_image_preview_for, fileInfo.name),
                        apiKey = previewApiKey,
                        // This disables smooth filtering (nearest neighbor scaling), which removes the blur when scaling images.
                        filterQuality = FilterQuality.None,
                        outerPadding = mediaPadding,
                        onFullScreenClick = { fullScreenOpen = true }
                    )
                } else if (previewType?.startsWith("video/") == true) {
                    InlineVideoPreview(
                        thumbnailSource = actualThumbnailUrl,
                        contentDescription = stringResource(R.string.files_video_thumbnail_for, fileInfo.name),
                        apiKey = previewApiKey,
                        outerPadding = mediaPadding,
                        onFullScreenClick = { fullScreenOpen = true }
                    )
                } else if (previewType?.startsWith("audio/") == true) {
                    SongDetailsPlayer(
                        audioUri = rawFileApiUrl.toUri(),
                        apiKey = previewApiKey,
                        title = fileInfo.name,
                        artist = null,
                        album = null,
                        albumArtSource = actualThumbnailUrl,
                        durationHintMillis = null,
                        outerPadding = mediaPadding,
                        queue = songQueue
                    )
                } else if (pdfPreview != null) {
                    InlinePdfPreview(
                        pdfPreview,
                        outerPadding = mediaPadding,
                        onLoad = actions.loadCopy,
                        onFullScreen = { fullScreenOpen = true }
                    )
                } else if (uiState.isLoadingTextPreview) {
                    // The text's own card, so nothing below it moves once the text is in
                    CodePreviewLoading(outerPadding = mediaPadding)
                } else if (uiState.textPreviewContent != null) {
                    val content = uiState.textPreviewContent ?: ""
                    val language = remember(fileInfo.name, content) { languageFor(fileInfo.name, content.lineSequence().firstOrNull()) }
                    // Markdown as it's meant to look, any other text as its source
                    if (isMarkdown(language)) {
                        MarkdownPreview(
                            content = content,
                            language = language,
                            fullContent = uiState.textPreviewFullContent,
                            title = fileInfo.name,
                            outerPadding = mediaPadding,
                            onFullScreen = { fullScreenOpen = true }
                        )
                    } else {
                        CodePreview(
                            content = content,
                            language = language,
                            fullContent = uiState.textPreviewFullContent,
                            title = fileInfo.name,
                            outerPadding = mediaPadding,
                            onFullScreen = { fullScreenOpen = true }
                        )
                    }
                } else if (uiState.textPreviewErrorMessage != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                        Text(
                            uiState.textPreviewErrorMessage ?: stringResource(R.string.files_error_loading_text_preview),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        // Too big for the preview, but not for the fullscreen view
                        if (uiState.textPreviewCanLoadAnyway) {
                            TextButton(onClick = actions.loadWholeText) { Text(stringResource(R.string.files_load_anyway)) }
                        }
                    }
                } else if (actualThumbnailUrl != null) {
                    // The same cache entry as the list's thumbnail of the file (see FileIcon), so it's there already
                    val version = fileInfo.modifiedAt ?: fileInfo.createdAt
                    val request = imageRequest(localContext, actualThumbnailUrl) {
                        crossfade(true)
                        diskCacheKey(version?.let { "$actualThumbnailUrl#$it" })
                        memoryCacheKeyExtra("version", version)
                    }

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .padding(vertical = 8.dp),
                        shape = AppShapes.Medium
                    ) {
                        AsyncImage(
                            model = request,
                            contentDescription = stringResource(R.string.files_file_thumbnail_for, fileInfo.name),
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                            error = rememberVectorPainter(Icons.Filled.ImageNotSupported)
                        )
                    }
                }
                // Nothing to preview: the header's tile below shows the kind of file instead of an empty picture
            } else {
                Box(modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp).padding(vertical = 8.dp), contentAlignment = Alignment.Center) {}
            }

            Spacer(Modifier.height(12.dp))
            FileHeader(fileInfo)

            rich?.availabilityMessage?.takeIf { it.isNotBlank() }?.let { message ->
                Spacer(Modifier.height(12.dp))
                AvailabilityBanner(message)
            }

            actions.browseArchive?.let { browse ->
                Spacer(Modifier.height(12.dp))
                BrowseButton(uiState.archive, onBrowse = browse, onRetry = actions.retryArchive)
            }

            Spacer(Modifier.height(if (actions.browseArchive != null) 8.dp else 12.dp))
            WithDownload(downloads, fileInfo.key) { download ->
            ActionRow(
                download = download,
                confirmDownload = confirmDownload,
                canDownload = rich?.canDownload != false,
                shareUrl = shareUrl,
                canDelete = canDelete,
                onDownload = actions.download,
                onCancel = actions.cancelDownload,
                onOpen = { uri -> openDownloadedFile(context, OpenableDownload(uri, previewType ?: "*/*")) },
                onShare = { link ->
                    val send = Intent(Intent.ACTION_SEND).apply {
                        putExtra(Intent.EXTRA_TEXT, link)
                        type = "text/plain"
                    }
                    context.startActivity(Intent.createChooser(send, null))
                },
                onDelete = actions.delete,
                onShareFile = actions.shareFile
            )
            }

            if (rich != null && (rich.views != null || rich.downloads != null || rich.bandwidthUsed != null)) {
                Spacer(Modifier.height(16.dp))
                // Its own for each file, and again once the host's own counts replace the list's after a swipe (see
                // fileInfoCompleting): the numbers only roll when this file's change while it's shown, not from the last
                // file's to this one's, nor from the list's older ones
                key(fileInfo.key, uiState.fileInfoCompleting) { StatsRow(rich) }
            }

            Spacer(Modifier.height(16.dp))
            DetailsCard(title = stringResource(R.string.files_details)) {
                val rows = buildList<@Composable () -> Unit> {
                    add {
                        DetailRow(
                            icon = Icons.Filled.Category,
                            label = stringResource(R.string.files_type),
                            value = fileInfo.mimeType?.takeIf { it.isNotBlank() } ?: previewType ?: stringResource(R.string.files_unknown)
                        )
                    }
                    fileInfo.size?.let { size ->
                        add {
                            DetailRow(
                                icon = Icons.Filled.Straighten,
                                label = stringResource(R.string.files_size),
                                value = formatSize(size),
                                supporting = stringResource(R.string.files_bytes, NumberFormat.getIntegerInstance().format(size)).takeIf { size >= 1024 }
                            )
                        }
                    }
                    fileInfo.createdAt?.let { date ->
                        add { DetailRow(Icons.Filled.CalendarToday, if (isFilesystemFile) stringResource(R.string.files_created) else stringResource(R.string.files_uploaded), formatApiDateTimeString(date), relativeTime(date)) }
                    }
                    fileInfo.modifiedAt?.takeIf { it != fileInfo.createdAt }?.let { date ->
                        add { DetailRow(Icons.Filled.Edit, stringResource(R.string.files_modified), formatApiDateTimeString(date), relativeTime(date)) }
                    }
                    rich?.dateLastView?.let { date ->
                        add { DetailRow(Icons.Filled.Visibility, stringResource(R.string.files_last_viewed), formatApiDateTimeString(date), relativeTime(date)) }
                    }
                    folderOf(fileInfo)?.let { folder ->
                        add { DetailRow(Icons.Filled.Folder, res.getString(R.string.files_folder), folder, collapsedLines = 2, onCopy = { copy(res.getString(R.string.files_folder), folder) }) }
                    }
                    rich?.let { autoDeleteText(it, res) }?.let { text ->
                        add { DetailRow(Icons.Filled.AutoDelete, stringResource(R.string.files_deletes_itself), text) }
                    }
                }
                rows.forEachIndexed { index, row ->
                    if (index > 0) RowDivider()
                    row()
                }
            }

            val hasIdentifiers = shareUrl != null || fileInfo.ref.id != null || rich?.sha256 != null
            if (hasIdentifiers) {
                Spacer(Modifier.height(12.dp))
                DetailsCard(title = stringResource(R.string.files_links_and_identifiers)) {
                    val rows = buildList<@Composable () -> Unit> {
                        shareUrl?.let { link ->
                            add {
                                DetailRow(
                                    icon = Icons.Filled.Link,
                                    label = stringResource(R.string.files_link),
                                    value = link.removePrefix("https://"),
                                    collapsedLines = 1,
                                    cutInMiddle = false,
                                    onCopy = { copy(res.getString(R.string.files_link), link) },
                                    onOpen = {
                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, link.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                    }
                                )
                            }
                        }
                        fileInfo.ref.id?.let { id ->
                            add { DetailRow(Icons.Filled.Numbers, "ID", id, monospace = true, collapsedLines = 1, onCopy = { copy("ID", id) }) }
                        }
                        rich?.sha256?.let { hash ->
                            add { DetailRow(Icons.Filled.Fingerprint, "SHA-256", hash, monospace = true, collapsedLines = 1, onCopy = { copy("SHA-256", hash) }) }
                        }
                    }
                    rows.forEachIndexed { index, row ->
                        if (index > 0) RowDivider()
                        row()
                    }
                }
            }

            // The page goes on under the system's navigation bar: room for it, so the last card can be scrolled clear of it
            Spacer(modifier = Modifier.height(24.dp + LocalBottomInset.current))
        }
        DotScrollbar(state = scrollState)
    }
}

// ---- Header ----

/**
 * The file's whole name (selectable, to copy it), after the tile of its kind, with what it is in a line under it. The tile
 * stays when the preview above shows the file's own picture, so what kind of file it is reads the same on every file.
 */
@Composable
private fun FileHeader(file: StorageNode) {
    val summary = listOfNotNull(
        fileKindLabel(file.name, file.isDirectory, file.size),
        file.size?.let { formatSize(it) },
        file.createdAt?.let { relativeTime(it) }?.let { stringResource(R.string.files_uploaded_when, it) }
    ).joinToString(" · ")
    Row(verticalAlignment = Alignment.CenterVertically) {
        FileIcon(name = file.name, isDirectory = file.isDirectory, thumbnailUrl = null, size = 44.dp, fileSize = file.size)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            ExpandableText(file.name, style = MaterialTheme.typography.titleMedium, collapsedLines = 2)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * A preview the data saver holds back (see DataSaver): the frame the preview would have, the same size and shape, saying
 * what it would show and (where it's known) about how much that loads. A tap anywhere on it loads it.
 *
 * Its background is the file's thumbnail, blurred as behind a loading preview (see BlurredBackdrop), when the data saver
 * lets thumbnails show: the file list has loaded it already then, so it costs nothing. Otherwise a plain colour.
 */
@Composable
private fun HeldPreview(
    file: StorageNode,
    previewType: String?,
    thumbnailUrl: String?,
    apiKey: String?,
    mediaPadding: PaddingValues,
    onLoad: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val dataSaver = LocalDataSaver.current
    val backdrop = thumbnailUrl?.takeIf { LocalBlurredBackdrop.current && dataSaver.showsThumbnail(it) }
    val size = file.size
    val media = MediaCardShape
    // What it would show, what that loads, and the preview's own frame: its size, shape and colour
    class Held(val what: String, val cost: String?, val frame: Modifier, val shape: Shape, val color: Color)
    val held = when {
        isPdf(file.name, previewType) -> Held(
            stringResource(R.string.files_held_pdf),
            size?.let { if (it > MAX_PDF_PREVIEW_BYTES) stringResource(R.string.files_held_too_big) else stringResource(R.string.files_held_about, formatSize(it)) },
            Modifier.aspectRatio(16f / 9f).padding(mediaPadding),
            media,
            scheme.surfaceContainerHigh
        )
        isTextFile(file.name, previewType) && previewType?.startsWith("image/") != true -> Held(
            stringResource(R.string.files_held_text),
            size?.let { stringResource(R.string.files_held_up_to, formatSize(minOf(it, MAX_TEXT_PREVIEW_FETCH_SIZE_BYTES.toLong()))) },
            // The text's own card (see CodePreview)
            Modifier.aspectRatio(16f / 9f).padding(mediaPadding),
            media,
            scheme.surfaceContainerHighest
        )
        previewType?.startsWith("image/") == true ->
            Held(stringResource(R.string.files_held_picture), size?.let { stringResource(R.string.files_held_about, formatSize(it)) }, Modifier.aspectRatio(16f / 9f).padding(mediaPadding), media, scheme.surfaceContainerHigh)
        previewType?.startsWith("video/") == true ->
            // Inside an archive it's read out of it first, all of it
            Held(stringResource(R.string.files_held_video), if (file.isInArchive) size?.let { stringResource(R.string.files_held_about, formatSize(it)) } else stringResource(R.string.files_held_streams), Modifier.aspectRatio(16f / 9f).padding(mediaPadding), media, scheme.surfaceContainerHigh)
        previewType?.startsWith("audio/") == true ->
            Held(stringResource(R.string.files_held_song), size?.let { stringResource(R.string.files_held_about, formatSize(it)) }, Modifier.aspectRatio(16f / 9f).padding(mediaPadding), media, scheme.surfaceContainerHigh)
        else -> Held(stringResource(R.string.files_held_thumbnail), null, Modifier.aspectRatio(16f / 9f).padding(vertical = 8.dp), AppShapes.Medium, scheme.surfaceContainerHigh)
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .then(held.frame)
            .clip(held.shape)
            // Black under the thumbnail, as around a fullscreen picture: before Android 12 it's only made faint, not blurred
            .background(if (backdrop != null) Color.Black else held.color)
            .clickable(onClickLabel = stringResource(R.string.files_load_the_preview), onClick = onLoad)
    ) {
        if (backdrop != null) {
            BlurredBackdrop(backdrop, apiKey, LocalContext.current.imageLoader, Modifier.matchParentSize())
            // Darkened, so the white text reads on a light picture too
            Box(Modifier.matchParentSize().background(MediaScrim.Backdrop))
        }
        val text = if (backdrop != null) Color.White else scheme.onSurface
        val subtext = if (backdrop != null) Color.White.copy(alpha = 0.8f) else scheme.onSurfaceVariant
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(16.dp)) {
            Icon(Icons.Filled.DataSaverOn, contentDescription = null, tint = subtext, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.files_tap_to_load, held.what), style = MaterialTheme.typography.labelLarge, color = text)
            Text(
                listOfNotNull(stringResource(R.string.settings_data_saver), held.cost).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = subtext
            )
        }
    }
}

/** What the host says about the file being limited, e.g. rate limited or blocked. */
@Composable
private fun AvailabilityBanner(message: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(DetailCardShape)
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
        Spacer(Modifier.width(12.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
    }
}

// ---- Previews ----

/** The details of [file] with [uiState], in the previews' theme. */
@androidx.media3.common.util.UnstableApi
@Composable
private fun FileDetailsPreview(
    file: StorageNode,
    uiState: FilesUiState = FilesUiState(),
    downloads: DownloadsState = DownloadsState(),
    browsable: Boolean = false
) {
    PreviewTheme { SampleFileDetails(file, uiState, downloads, browsable) }
}

/**
 * The details of [file] with [uiState], as they look when the page has opened, for a preview (here and in App.kt's
 * previews of the whole screen); nothing happens when they're used. Not for the app itself.
 */
@androidx.media3.common.util.UnstableApi
@Composable
internal fun SampleFileDetails(
    file: StorageNode,
    uiState: FilesUiState = FilesUiState(),
    downloads: DownloadsState = DownloadsState(),
    browsable: Boolean = false
) {
    FileDetailsScreen(
        fileInfo = file,
        uiState = uiState.copy(fileInfo = file),
        thumbnailUrl = null,
        rawFileUrl = "https://example.com/${file.name}",
        shareUrl = "https://pixeldrain.com/u/${file.ref.id}",
        canDelete = true,
        downloads = remember(downloads) { MutableStateFlow(downloads) },
        confirmDownload = true,
        actions = FileDetailsActions(browseArchive = if (browsable) ({}) else null),
        context = LocalContext.current,
        snackbarHostState = remember { SnackbarHostState() }
    )
}

/** A picture on Pixeldrain, with what only Pixeldrain tells: views, downloads, the hash, when it deletes itself. */
@androidx.media3.common.util.UnstableApi
@LongScreenPreviews
@Composable
private fun FileDetailsPicturePreview() = FileDetailsPreview(PreviewSamples.pixeldrainFile)

/** A text file: its start, coloured. */
@androidx.media3.common.util.UnstableApi
@ScreenPreviews
@Composable
private fun FileDetailsTextPreview() = FileDetailsPreview(
    PreviewSamples.text,
    FilesUiState(textPreviewContent = PreviewSamples.CODE, textPreviewFullContent = PreviewSamples.CODE)
)

/** A PDF, with the previews' made-up pages (see PdfPreview.kt). */
@androidx.media3.common.util.UnstableApi
@ScreenPreviews
@Composable
private fun FileDetailsPdfPreview() = FileDetailsPreview(
    PreviewSamples.pdf,
    FilesUiState(pdfPreview = FileCopyState.Ready(java.io.File("sample.pdf")))
)

/** A song: its player, which streams only once it's played. */
@androidx.media3.common.util.UnstableApi
@ScreenPreviews
@Composable
private fun FileDetailsSongPreview() = FileDetailsPreview(PreviewSamples.song)

/** An archive: its Browse button, with what's inside. */
@androidx.media3.common.util.UnstableApi
@ScreenPreviews
@Composable
private fun FileDetailsArchivePreview() = FileDetailsPreview(
    PreviewSamples.archive,
    FilesUiState(archive = ArchiveSummary(PreviewSamples.archive.ref, fileCount = 214, unpackedBytes = 1_288_490_188)),
    browsable = true
)

/** The data saver holds the preview back: its frame, to tap. */
@androidx.media3.common.util.UnstableApi
@ScreenPreviews
@Composable
private fun FileDetailsHeldPreview() = FileDetailsPreview(PreviewSamples.video, FilesUiState(previewHeld = true))

/** Downloading: the download button shows how far along it is. */
@androidx.media3.common.util.UnstableApi
@ScreenPreviews
@Composable
private fun FileDetailsDownloadingPreview() {
    val file = PreviewSamples.app
    FileDetailsPreview(
        file,
        downloads = DownloadsState(
            active = mapOf(
                file.key to FileDownloadState(
                    fileId = file.key,
                    fileName = file.name,
                    totalBytes = file.size,
                    downloadedBytes = (file.size ?: 0L) * 2 / 5,
                    progressFraction = 0.4f,
                    bytesPerSecond = 2_621_440,
                    etaSeconds = 2,
                    status = DownloadStatus.DOWNLOADING
                )
            )
        )
    )
}
