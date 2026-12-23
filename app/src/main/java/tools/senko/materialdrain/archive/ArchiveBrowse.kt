package tools.senko.materialdrain.archive

import android.content.Context
import android.content.res.Resources
import android.net.Uri
import tools.senko.materialdrain.R
import tools.senko.materialdrain.provider.api.ApiResponse
import tools.senko.materialdrain.provider.api.ArchiveEntryDetails
import tools.senko.materialdrain.provider.api.ArchiveOps
import tools.senko.materialdrain.provider.api.BrowseOps
import tools.senko.materialdrain.provider.api.ErrorCodes
import tools.senko.materialdrain.provider.api.ProviderError
import tools.senko.materialdrain.provider.api.StorageListing
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageProvider
import tools.senko.materialdrain.provider.api.StorageRef
import java.io.OutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import tools.senko.materialdrain.files.isArchiveName

// Archives as folders: what's inside one has a path like everything else on the host, so the file browser (its path, its
// search, the folders' own looks, the downloads of folders) goes through an archive as it goes through any folder.

/** What's between an archive and what's inside it in a path. No file or folder can be called this. */
private const val MARKER = "."

/** What the path of an archive with no path of its own (a file of the account) starts with, before its id. */
private const val BY_ID = ".id/"

/**
 * The folder [inside] ("" for the top) of [archive] as a path of the file browser: "Backups/photos.zip/./2026". Only the
 * app's: a host is never asked for one, see [ArchiveBrowse].
 */
internal data class ArchivePath(val archive: StorageRef, val inside: String) {

    /** The path of the archive itself, as a file. */
    val archivePath: String
        get() = archive.path.trim('/').ifEmpty { BY_ID + URLEncoder.encode(archive.id.orEmpty(), "UTF-8") }

    val path: String get() = "$archivePath/$MARKER" + if (inside.isEmpty()) "" else "/$inside"

    companion object {
        /** [path] as a folder inside an archive, or null when it's one of the host's own. */
        fun parse(path: String): ArchivePath? {
            val trimmed = path.trim('/')
            val marker = "/$MARKER"
            val at = trimmed.indexOf("$marker/").takeIf { it > 0 }
                ?: (trimmed.length - marker.length).takeIf { it > 0 && trimmed.endsWith(marker) }
                ?: return null
            val archive = trimmed.substring(0, at)
            return ArchivePath(
                archive = if (archive.startsWith(BY_ID)) StorageRef(id = URLDecoder.decode(archive.removePrefix(BY_ID), "UTF-8")) else StorageRef(path = archive),
                inside = trimmed.substring(at + marker.length).trim('/')
            )
        }
    }
}

/** Whether this is a file inside an archive, not one the host has by itself. */
val StorageNode.isInArchive: Boolean get() = richDetails is ArchiveEntryDetails

/**
 * How [provider] can look inside [node], by its path or (a file of the account) its id; null when it can't, or when it's
 * no archive. Not for an archive inside another one.
 */
fun archiveRefOf(provider: StorageProvider, node: StorageNode, resources: Resources): StorageRef? {
    if (node.isDirectory || node.isInArchive || !(isArchiveName(node.name) || isZipName(node.name))) return null
    val archives = archivesOf(provider, resources) ?: return null
    if (!isArchiveName(node.name) && !(archives is DeviceZipArchives && isZipName(node.name))) return null
    return listOfNotNull(
        node.ref.path.takeIf { it.isNotBlank() }?.let { StorageRef(path = it) },
        node.ref.id?.takeIf { it.isNotBlank() }?.let { StorageRef(id = it) }
    ).firstOrNull(archives::canOpen)
}

/** The folders of [provider] and, where the app can look inside its archives, those inside them; null where it has neither. */
fun browseOf(provider: StorageProvider, resources: Resources): BrowseOps? {
    val browse = provider.browse
    return if (archivesOf(provider, resources) == null) browse else ArchiveBrowse(provider, browse, resources)
}

/** The folders of [provider] ([host], null where it has only files), and those inside its archives, which can only be read. */
private class ArchiveBrowse(
    private val provider: StorageProvider,
    private val host: BrowseOps?,
    private val resources: Resources
) : BrowseOps {

    private fun <T> readOnly(): ApiResponse<T> =
        ApiResponse.Error(ProviderError(ErrorCodes.NOT_SUPPORTED, resources.getString(R.string.files_archives_are_read_only)))

    private fun <T> noFolders(): ApiResponse<T> =
        ApiResponse.Error(ProviderError(ErrorCodes.NOT_SUPPORTED, resources.getString(R.string.filesystem_this_host_can_t_browse)))

    /** [change] on the host, unless one of [paths] is inside an archive. */
    private inline fun <T> onHost(vararg paths: String, change: (BrowseOps) -> ApiResponse<T>): ApiResponse<T> = when {
        paths.any { ArchivePath.parse(it) != null } -> readOnly()
        host == null -> noFolders()
        else -> change(host)
    }

    override suspend fun list(path: String): ApiResponse<StorageListing> {
        val inArchive = ArchivePath.parse(path) ?: return host?.list(path) ?: noFolders()
        return when (val index = ArchiveIndexes.of(provider, inArchive.archive, resources)) {
            is ApiResponse.Success -> index.data.children(inArchive.inside)
                ?.let { ApiResponse.Success(StorageListing(breadcrumb = emptyList(), children = it)) }
                ?: ApiResponse.Error(ProviderError(ErrorCodes.NOT_FOUND, resources.getString(R.string.files_that_folder_isn_t_in)))
            is ApiResponse.Error -> ApiResponse.Error(index.error)
        }
    }

    override suspend fun upload(path: String, fileUri: Uri, context: Context, makeParents: Boolean, onProgress: (sent: Long, total: Long?) -> Unit) =
        onHost(path) { it.upload(path, fileUri, context, makeParents, onProgress) }

    override suspend fun download(path: String, outputStream: OutputStream, onProgress: (read: Long, total: Long?) -> Unit) =
        onHost(path) { it.download(path, outputStream, onProgress) }

    override suspend fun downloadFolderArchive(path: String, outputStream: OutputStream, onProgress: (read: Long, total: Long?) -> Unit) =
        onHost(path) { it.downloadFolderArchive(path, outputStream, onProgress) }

    override suspend fun createDirectory(path: String, makeParents: Boolean) = onHost(path) { it.createDirectory(path, makeParents) }

    override suspend fun rename(path: String, targetPath: String, makeParents: Boolean) =
        onHost(path, targetPath) { it.rename(path, targetPath, makeParents) }

    override suspend fun delete(path: String, recursive: Boolean) = onHost(path) { it.delete(path, recursive) }

    override suspend fun importFiles(path: String, fileIds: List<String>) = onHost(path) { it.importFiles(path, fileIds) }
}
