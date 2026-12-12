package tools.senko.materialdrain.provider.s3

import tools.senko.materialdrain.provider.api.ErrorCodes
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import tools.senko.materialdrain.provider.api.AccountOps
import tools.senko.materialdrain.provider.api.ApiResponse
import tools.senko.materialdrain.provider.api.BrowseOps
import tools.senko.materialdrain.provider.api.Credentials
import tools.senko.materialdrain.provider.api.FieldValidation
import tools.senko.materialdrain.provider.api.FileListOps
import tools.senko.materialdrain.provider.api.FileStoreOps
import tools.senko.materialdrain.provider.api.ProviderCapability
import tools.senko.materialdrain.provider.api.ProviderError
import tools.senko.materialdrain.provider.api.ProviderKind
import tools.senko.materialdrain.provider.api.ProviderValidationResult
import tools.senko.materialdrain.provider.api.S3Config
import tools.senko.materialdrain.provider.api.StorageListing
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageProvider
import tools.senko.materialdrain.provider.api.StorageRef
import java.io.OutputStream

private const val MAX_LIST_PAGES = 10
private const val MAX_RENAME_DELETE_PAGES = 50
private const val SHARE_LINK_EXPIRY_SECONDS = 3600L

/**
 * MinIO / TrueNAS-S3 / Backblaze B2 / R2 / Wasabi, browsed hierarchically via the standard
 * "`delimiter=/`, common-prefixes-as-folders" convention every S3 console/browser uses: a "folder" is a
 * key prefix ending in `/`, `createDirectory` writes a zero-byte marker object at it, `rename` copies
 * every object under the old prefix to the new one (S3 has no native rename). [S3Config.prefix] scopes
 * every request under a fixed subtree of the bucket, same role [tools.senko.materialdrain.provider.api.WebDavConfig.rootPath] plays for WebDAV.
 *
 * Credentials: [Credentials.username] is the Access Key ID, [Credentials.password] the Secret Access Key.
 *
 * @param credentials what the user entered for this host; read on every request so changes apply at once
 */
class S3StorageProvider(
    override val id: String,
    private val config: S3Config,
    private val credentials: () -> Credentials = { Credentials() }
) : StorageProvider {

    private val client = S3Client(config.endpoint, config.bucket, config.pathStyle)

    override val displayName: String = config.name
    override val kind: ProviderKind = ProviderKind.S3
    override val capabilities: Set<ProviderCapability> = setOf(
        ProviderCapability.BROWSE, ProviderCapability.MKDIR, ProviderCapability.RENAME,
        ProviderCapability.UPLOAD, ProviderCapability.DOWNLOAD, ProviderCapability.DELETE, ProviderCapability.SHARE_LINK
    )

    override val fileStore: FileStoreOps? = null
    override val fileList: FileListOps? = null
    override val account: AccountOps? = null

    // --- Credentials / keys ---

    private fun credentialsOrError(): Pair<String, String>? {
        val creds = credentials()
        val accessKeyId = creds.username.trim()
        val secretAccessKey = creds.password
        return if (accessKeyId.isNotBlank() && secretAccessKey.isNotBlank()) accessKeyId to secretAccessKey else null
    }

    /** The full object key for a path relative to [S3Config.prefix]. */
    private fun fullKey(path: String): String {
        val root = config.prefix.trim('/')
        return listOf(root, path).filter { it.isNotEmpty() }.joinToString("/")
    }

    // --- Browsing ---

    override val browse: BrowseOps = object : BrowseOps {
        override suspend fun list(path: String): ApiResponse<StorageListing> {
            val normalizedPath = path.trim('/')
            val (accessKeyId, secretAccessKey) = credentialsOrError() ?: return ApiResponse.Error(missingCredentials())
            val queryPrefix = fullKey(normalizedPath).let { if (it.isEmpty()) "" else "$it/" }

            val objects = mutableListOf<S3Object>()
            val prefixes = mutableListOf<String>()
            var token: String? = null
            var pages = 0
            do {
                val result = try {
                    client.listObjects(queryPrefix, "/", token, 1000, accessKeyId, secretAccessKey, config.region)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return ApiResponse.Error(networkError(e))
                } ?: return ApiResponse.Error(badEndpoint())
                if (!result.isSuccessful) return ApiResponse.Error(statusError(result))
                val parsed = S3Xml.parseListResult(result.bodyText) ?: return ApiResponse.Error(ProviderError("bad_response", "The server's response couldn't be parsed."))
                objects += parsed.objects
                prefixes += parsed.commonPrefixes
                token = parsed.nextContinuationToken
                pages++
            } while (token != null && pages < MAX_LIST_PAGES)

            val folderNodes = prefixes.mapNotNull { commonPrefix ->
                val name = commonPrefix.removeSuffix("/").substringAfterLast('/')
                name.takeIf { it.isNotEmpty() }?.let {
                    val childPath = if (normalizedPath.isEmpty()) it else "$normalizedPath/$it"
                    StorageNode(ref = StorageRef(path = childPath), name = it, isDirectory = true)
                }
            }
            val fileNodes = objects.mapNotNull { obj ->
                if (obj.key == queryPrefix) return@mapNotNull null // the folder marker for this level, not a file
                val name = obj.key.removePrefix(queryPrefix)
                name.takeIf { it.isNotEmpty() }?.let {
                    val childPath = if (normalizedPath.isEmpty()) it else "$normalizedPath/$it"
                    StorageNode(ref = StorageRef(path = childPath), name = it, isDirectory = false, size = obj.size, modifiedAt = obj.lastModified)
                }
            }
            val children = (folderNodes + fileNodes).sortedWith(compareBy<StorageNode> { !it.isDirectory }.thenBy { it.name.lowercase() })
            return ApiResponse.Success(
                StorageListing(
                    breadcrumb = breadcrumbFor(normalizedPath),
                    children = children,
                    canWrite = ProviderCapability.UPLOAD in capabilities,
                    canDelete = ProviderCapability.DELETE in capabilities
                )
            )
        }

        override suspend fun upload(
            path: String, fileUri: Uri, context: Context, makeParents: Boolean, onProgress: (sent: Long, total: Long?) -> Unit
        ): ApiResponse<StorageNode> {
            val normalizedPath = path.trim('/')
            val (accessKeyId, secretAccessKey) = credentialsOrError() ?: return ApiResponse.Error(missingCredentials())
            val result = try {
                client.putObject(fullKey(normalizedPath), fileUri, context, accessKeyId, secretAccessKey, config.region, onProgress)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return ApiResponse.Error(networkError(e))
            } ?: return ApiResponse.Error(badEndpoint())
            if (!result.isSuccessful) return ApiResponse.Error(statusError(result))
            return ApiResponse.Success(StorageNode(ref = StorageRef(path = normalizedPath), name = normalizedPath.substringAfterLast('/'), isDirectory = false))
        }

        override suspend fun download(path: String, outputStream: OutputStream, onProgress: (read: Long, total: Long?) -> Unit): ApiResponse<Long> {
            val normalizedPath = path.trim('/')
            val (accessKeyId, secretAccessKey) = credentialsOrError() ?: return ApiResponse.Error(missingCredentials())
            var totalCopied = 0L
            val code = try {
                client.getObject(fullKey(normalizedPath), accessKeyId, secretAccessKey, config.region, outputStream) { read, total ->
                    totalCopied = read; onProgress(read, total)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return ApiResponse.Error(networkError(e))
            } ?: return ApiResponse.Error(badEndpoint())
            return if (code in 200..299) ApiResponse.Success(totalCopied)
            else ApiResponse.Error(ProviderError("download_failed_status_$code", "Download failed: HTTP $code"))
        }

        override suspend fun createDirectory(path: String, makeParents: Boolean): ApiResponse<Unit> {
            // S3 prefixes need no ancestor creation (a nested prefix "shows up" once anything exists under it),
            // so makeParents is a no-op here - unlike WebDAV, there's nothing to create.
            val normalizedPath = path.trim('/')
            if (normalizedPath.isEmpty()) return ApiResponse.Error(ProviderError("invalid_path", "A folder needs a name."))
            val (accessKeyId, secretAccessKey) = credentialsOrError() ?: return ApiResponse.Error(missingCredentials())
            val result = try {
                client.putEmptyObject("${fullKey(normalizedPath)}/", accessKeyId, secretAccessKey, config.region)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return ApiResponse.Error(networkError(e))
            } ?: return ApiResponse.Error(badEndpoint())
            return if (result.isSuccessful) ApiResponse.Success(Unit) else ApiResponse.Error(statusError(result))
        }

        override suspend fun rename(path: String, targetPath: String, makeParents: Boolean): ApiResponse<StorageNode> {
            val normalizedPath = path.trim('/')
            val normalizedTarget = targetPath.trim('/')
            val (accessKeyId, secretAccessKey) = credentialsOrError() ?: return ApiResponse.Error(missingCredentials())
            val oldKey = fullKey(normalizedPath)
            val newKey = fullKey(normalizedTarget)

            val isFolder = when (val probe = firstUnder("$oldKey/", accessKeyId, secretAccessKey)) {
                is ApiResponse.Success -> !probe.data.isEmpty
                is ApiResponse.Error -> return probe
            }
            // A copy replaces whatever has its name, without a word from the host: a taken name is refused here instead.
            // Keys come sorted, so a file of exactly this name is the first of all which start with it
            when (val file = firstUnder(newKey, accessKeyId, secretAccessKey)) {
                is ApiResponse.Success -> if (file.data.objects.any { it.key == newKey }) return ApiResponse.Error(alreadyExists())
                is ApiResponse.Error -> return file
            }
            when (val folder = firstUnder("$newKey/", accessKeyId, secretAccessKey)) {
                is ApiResponse.Success -> if (!folder.data.isEmpty) return ApiResponse.Error(alreadyExists())
                is ApiResponse.Error -> return folder
            }

            val keys = if (!isFolder) listOf(oldKey) else {
                when (val found = collectKeysUnder("$oldKey/", accessKeyId, secretAccessKey)) {
                    is ApiResponse.Success -> found.data
                    is ApiResponse.Error -> return found
                }
            }
            // All of them are copied before any original goes, so a folder is never left split over two places
            val copied = mutableListOf<String>()
            for (key in keys) {
                val newChildKey = newKey + key.removePrefix(oldKey)
                val copy = sending { client.copyObject(key, newChildKey, accessKeyId, secretAccessKey, config.region) }
                if (copy is ApiResponse.Error) {
                    // The copies made so far go again: they'd take the name when it's tried once more
                    copied.forEach { made -> sending { client.deleteObject(made, accessKeyId, secretAccessKey, config.region) } }
                    return if (!isFolder) copy
                    else ApiResponse.Error(ProviderError("rename_failed", "Nothing was moved: ${key.substringAfterLast('/').ifEmpty { "the folder" }} couldn't be copied. ${copy.error.message}"))
                }
                copied += newChildKey
            }
            val left = keys.count { sending { client.deleteObject(it, accessKeyId, secretAccessKey, config.region) } is ApiResponse.Error }
            if (left > 0) {
                val message = if (isFolder) "Copied, but $left of ${keys.size} originals couldn't be deleted." else "Copied, but the original couldn't be deleted."
                return ApiResponse.Error(ProviderError("rename_partial_failure", message))
            }
            // The listing is fetched again for display afterward; this result only says that it worked
            return ApiResponse.Success(StorageNode(ref = StorageRef(path = normalizedTarget), name = normalizedTarget.substringAfterLast('/'), isDirectory = isFolder))
        }

        override suspend fun delete(path: String, recursive: Boolean): ApiResponse<Unit> {
            val normalizedPath = path.trim('/')
            val (accessKeyId, secretAccessKey) = credentialsOrError() ?: return ApiResponse.Error(missingCredentials())
            val key = fullKey(normalizedPath)

            val probe = when (val response = firstUnder("$key/", accessKeyId, secretAccessKey, maxKeys = 2)) {
                is ApiResponse.Success -> response.data
                is ApiResponse.Error -> return response
            }
            if (!probe.isEmpty) {
                val realChildren = probe.objects.any { it.key != "$key/" } || probe.commonPrefixes.isNotEmpty()
                if (!recursive && realChildren) return ApiResponse.Error(ProviderError(ErrorCodes.DIRECTORY_NOT_EMPTY, "The folder is not empty."))
                val keys = when (val found = collectKeysUnder("$key/", accessKeyId, secretAccessKey)) {
                    is ApiResponse.Success -> found.data
                    is ApiResponse.Error -> return found
                }
                val failed = keys.count { sending { client.deleteObject(it, accessKeyId, secretAccessKey, config.region) } is ApiResponse.Error }
                return if (failed == 0) ApiResponse.Success(Unit) else ApiResponse.Error(ProviderError("delete_partial_failure", "$failed of ${keys.size} items couldn't be deleted."))
            }
            return when (val result = sending { client.deleteObject(key, accessKeyId, secretAccessKey, config.region) }) {
                is ApiResponse.Success -> ApiResponse.Success(Unit)
                is ApiResponse.Error -> result
            }
        }
    }

    /**
     * Sends one request: an error for a host which can't be reached or refuses it, also when it does so inside a "200 OK",
     * as S3 may for a copy which fails after it has started to answer.
     */
    private suspend fun sending(request: suspend () -> S3Result?): ApiResponse<S3Result> {
        val result = try {
            request()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ApiResponse.Error(networkError(e))
        } ?: return ApiResponse.Error(badEndpoint())
        return if (result.isSuccessful && !S3Xml.isError(result.bodyText)) ApiResponse.Success(result) else ApiResponse.Error(statusError(result))
    }

    /** One page of what's listed under [prefix]; [delimiter] null for the whole subtree. */
    private suspend fun listPage(prefix: String, delimiter: String?, token: String?, maxKeys: Int, accessKeyId: String, secretAccessKey: String): ApiResponse<S3ListResult> =
        when (val page = sending { client.listObjects(prefix, delimiter, token, maxKeys, accessKeyId, secretAccessKey, config.region) }) {
            is ApiResponse.Success -> S3Xml.parseListResult(page.data.bodyText)?.let { ApiResponse.Success(it) }
                ?: ApiResponse.Error(ProviderError("bad_response", "The server's response couldn't be parsed."))
            is ApiResponse.Error -> page
        }

    /** The first keys (and folders) which start with [prefix]: whether there are any at all. */
    private suspend fun firstUnder(prefix: String, accessKeyId: String, secretAccessKey: String, maxKeys: Int = 1): ApiResponse<S3ListResult> =
        listPage(prefix, "/", null, maxKeys, accessKeyId, secretAccessKey)

    /**
     * Every key under [prefix] (no delimiter: recurses through the whole subtree), paginated. All of them or an error: a
     * folder isn't moved or deleted by a list with some of its files missing.
     */
    private suspend fun collectKeysUnder(prefix: String, accessKeyId: String, secretAccessKey: String): ApiResponse<List<String>> {
        val keys = mutableListOf<String>()
        var token: String? = null
        var pages = 0
        do {
            if (pages == MAX_RENAME_DELETE_PAGES) return ApiResponse.Error(ProviderError("too_many_items", "This folder holds too many files to change at once (over ${keys.size})."))
            when (val page = listPage(prefix, null, token, 1000, accessKeyId, secretAccessKey)) {
                is ApiResponse.Success -> {
                    keys += page.data.objects.map { it.key }
                    token = page.data.nextContinuationToken
                }
                is ApiResponse.Error -> return page
            }
            pages++
        } while (token != null)
        return ApiResponse.Success(keys)
    }

    // --- Links ---

    override fun shareUrl(node: StorageNode): String? = presignedUrl(node)
    override fun rawContentUrl(node: StorageNode, attachment: Boolean): String? = presignedUrl(node)
    override fun thumbnailUrl(node: StorageNode): String? = null

    private fun presignedUrl(node: StorageNode): String? {
        if (node.isDirectory) return null
        val path = node.ref.path.trim('/').takeIf { it.isNotEmpty() } ?: return null
        val (accessKeyId, secretAccessKey) = credentialsOrError() ?: return null
        return client.presignedGetUrl(fullKey(path), accessKeyId, secretAccessKey, config.region, SHARE_LINK_EXPIRY_SECONDS)?.toString()
    }

    // --- Validation ---

    override suspend fun validate(): ProviderValidationResult {
        val creds = credentialsOrError()
        if (creds == null) {
            return ProviderValidationResult(
                listOf(
                    FieldValidation("endpoint", "Endpoint", ok = true, inconclusive = true, message = "Not checked: enter the Access Key ID and Secret Access Key first"),
                    FieldValidation("credentials", "Credentials", ok = false, message = "Nothing entered: add the Access Key ID and Secret Access Key")
                )
            )
        }
        val (accessKeyId, secretAccessKey) = creds
        val result = try {
            client.listObjects(config.prefix.trim('/'), "/", null, 1, accessKeyId, secretAccessKey, config.region)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ProviderValidationResult(
                listOf(
                    FieldValidation("endpoint", "Endpoint", ok = false, message = e.message ?: "Couldn't reach it"),
                    FieldValidation("credentials", "Credentials", ok = false, inconclusive = true, message = "Not checked: the endpoint couldn't be reached")
                )
            )
        } ?: return ProviderValidationResult(listOf(FieldValidation("endpoint", "Endpoint", ok = false, message = "The endpoint/bucket address couldn't be resolved.")))

        return when {
            result.isSuccessful -> ProviderValidationResult(
                listOf(
                    FieldValidation("endpoint", "Endpoint", ok = true, message = "Reachable"),
                    FieldValidation("credentials", "Credentials", ok = true, message = "Accepted")
                )
            )
            result.code == 401 || result.code == 403 -> ProviderValidationResult(
                listOf(
                    FieldValidation("endpoint", "Endpoint", ok = true, message = "Reachable"),
                    FieldValidation("credentials", "Credentials", ok = false, message = "Rejected: ${S3Xml.parseErrorMessage(result.bodyText) ?: "HTTP ${result.code}"}")
                )
            )
            else -> ProviderValidationResult(
                listOf(FieldValidation("endpoint", "Endpoint", ok = false, message = S3Xml.parseErrorMessage(result.bodyText) ?: "HTTP ${result.code}"))
            )
        }
    }

    // --- Helpers ---

    private fun breadcrumbFor(path: String): List<StorageNode> {
        if (path.isEmpty()) return emptyList()
        var built = ""
        return path.split('/').map { segment ->
            built = if (built.isEmpty()) segment else "$built/$segment"
            StorageNode(ref = StorageRef(path = built), name = segment, isDirectory = true)
        }
    }

    private fun statusError(result: S3Result): ProviderError =
        ProviderError(code = "http_${result.code}", message = "Request failed: ${S3Xml.parseErrorMessage(result.bodyText) ?: "HTTP ${result.code}"}", httpStatus = result.code)

    private fun networkError(e: Exception): ProviderError = ProviderError(ErrorCodes.NETWORK_ERROR, e.message ?: "Couldn't reach the server.")

    private fun alreadyExists(): ProviderError = ProviderError(ErrorCodes.ALREADY_EXISTS, "An item with this name already exists.")

    private fun badEndpoint(): ProviderError = ProviderError("bad_endpoint", "The endpoint/bucket address couldn't be resolved.")

    private fun missingCredentials(): ProviderError = ProviderError("credentials_missing", "Enter the Access Key ID and Secret Access Key for this host.")
}
