package tools.senko.materialdrain.provider.genericrest

import tools.senko.materialdrain.provider.api.HttpResult
import tools.senko.materialdrain.provider.api.ErrorCodes
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import tools.senko.materialdrain.provider.api.AccountInfo
import tools.senko.materialdrain.provider.api.AccountOps
import tools.senko.materialdrain.provider.api.ApiResponse
import tools.senko.materialdrain.provider.api.AuthType
import tools.senko.materialdrain.provider.api.ZipInfo
import tools.senko.materialdrain.provider.api.ArchiveOps
import tools.senko.materialdrain.provider.api.ArchiveEntry
import tools.senko.materialdrain.provider.api.BrowseOps
import tools.senko.materialdrain.provider.api.Credentials
import tools.senko.materialdrain.provider.api.EndpointConfig
import tools.senko.materialdrain.provider.api.FieldValidation
import tools.senko.materialdrain.provider.api.FileList
import tools.senko.materialdrain.provider.api.FileListDetail
import tools.senko.materialdrain.provider.api.ListOps
import tools.senko.materialdrain.provider.api.FileListOps
import tools.senko.materialdrain.provider.api.FileStoreOps
import tools.senko.materialdrain.provider.api.GenericRestConfig
import tools.senko.materialdrain.provider.api.PasswordAuthMode
import tools.senko.materialdrain.provider.api.PasswordSignIn
import tools.senko.materialdrain.provider.api.ProviderCapability
import tools.senko.materialdrain.provider.api.ProviderError
import tools.senko.materialdrain.provider.api.ProviderKind
import tools.senko.materialdrain.provider.api.ProviderLog
import tools.senko.materialdrain.provider.api.ProviderValidationResult
import tools.senko.materialdrain.provider.api.SignInResult
import tools.senko.materialdrain.provider.api.StorageListing
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageProvider
import tools.senko.materialdrain.provider.api.StorageRef
import java.io.OutputStream

private const val ENDPOINT_UPLOAD = "upload"
private const val ENDPOINT_DOWNLOAD = "download"
private const val ENDPOINT_DOWNLOAD_ARCHIVE = "download_archive"
private const val ENDPOINT_ARCHIVE_INFO = "archive_info"
private const val ENDPOINT_ARCHIVE_FILE = "archive_file"
private const val ENDPOINT_DELETE = "delete"
private const val ENDPOINT_FILE_INFO = "file_info"
private const val ENDPOINT_USER_INFO = "user_info"
private const val ENDPOINT_LIST = "list"
private const val ENDPOINT_BROWSE_LIST = "browse_list"
private const val ENDPOINT_BROWSE_UPLOAD = "browse_upload"
private const val ENDPOINT_BROWSE_DOWNLOAD = "browse_download"
private const val ENDPOINT_BROWSE_DOWNLOAD_ARCHIVE = "browse_download_archive"
private const val ENDPOINT_BROWSE_MKDIR = "browse_mkdir"
private const val ENDPOINT_BROWSE_RENAME = "browse_rename"
private const val ENDPOINT_BROWSE_DELETE = "browse_delete"
private const val ENDPOINT_BROWSE_THUMBNAIL = "browse_thumbnail"
private const val ENDPOINT_BROWSE_IMPORT = "browse_import"
private const val ENDPOINT_THUMBNAIL_ID = "thumbnail_id"
private const val ENDPOINT_RAW_ID = "raw_id"
private const val ENDPOINT_SHARE_ID = "share_id"
private const val ENDPOINT_SHARE_PATH = "share_path"
private const val ENDPOINT_SHARE_LIST = "share_list"
private const val ENDPOINT_USER_LISTS = "user_lists"
private const val ENDPOINT_LIST_INFO = "list_info"
private const val ENDPOINT_LIST_CREATE = "list_create"
private const val ENDPOINT_LIST_UPDATE = "list_update"
private const val ENDPOINT_LIST_DELETE = "list_delete"

/** Whether [endpoint] asks for the {[placeholder]} anywhere: its path, query, form or JSON body. */
internal fun usesPlaceholder(endpoint: EndpointConfig, placeholder: String): Boolean {
    val token = "{$placeholder}"
    return token in endpoint.path || endpoint.query.values.any { token in it } || endpoint.form.values.any { token in it } ||
        endpoint.json?.contains(token) == true
}

/**
 * Whether [endpoint] can reach [archive]: by its {path} (an archive in the folders) or its {id} (a file of the account),
 * whichever the config wrote into it. One that asks for neither reaches every archive the same way.
 */
internal fun reachesArchive(endpoint: EndpointConfig, archive: StorageRef): Boolean {
    val byPath = usesPlaceholder(endpoint, "path")
    val byId = usesPlaceholder(endpoint, "id")
    return (byPath && archive.path.isNotBlank()) || (byId && !archive.id.isNullOrBlank()) || (!byPath && !byId)
}

/** The placeholders an archive endpoint is filled with: both ways of reaching it, whichever it asks for. */
private fun archivePlaceholders(archive: StorageRef): Map<String, String> =
    mapOf("path" to archive.path.trim('/'), "id" to archive.id.orEmpty())

/** Values of a node's "is_directory" mapping that mean it's a folder: the config maps whatever its API calls it. */
private val DIRECTORY_VALUES = setOf("dir", "directory", "folder", "true")

/**
 * The long-tail case: a host described entirely by [config], no Kotlin written for it. Only supports
 * upload/download/delete/file_info/user_info/list — whichever of those the config actually declares an
 * endpoint for. There is no hierarchical browse support: a directory listing needs the app to know the
 * *shape* of a listing response (which arbitrary hosts describe too differently to map with plain field
 * paths), not just where to fetch it from. "list" is the flat exception: one endpoint, one array of items,
 * the same per-item field mapping [ENDPOINT_FILE_INFO] already uses - see [fileList].
 *
 * @param credentials what the user entered for this host; read on every request so changes apply at once
 * @param onLoginToken called with a new token after signing in, or null when a saved token stopped working
 */
class GenericRestStorageProvider(
    override val id: String,
    private val config: GenericRestConfig,
    private val credentials: () -> Credentials,
    private val onLoginToken: (String?) -> Unit = {}
) : StorageProvider, PasswordSignIn {

    private val client = GenericRestClient(config.baseUrl)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override val displayName: String = config.name
    override val kind: ProviderKind = ProviderKind.GENERIC_REST

    override val capabilities: Set<ProviderCapability> = buildSet {
        if (config.endpoints.containsKey(ENDPOINT_UPLOAD) || config.endpoints.containsKey(ENDPOINT_BROWSE_UPLOAD)) add(ProviderCapability.UPLOAD)
        if (config.endpoints.containsKey(ENDPOINT_DOWNLOAD) || config.endpoints.containsKey(ENDPOINT_BROWSE_DOWNLOAD)) add(ProviderCapability.DOWNLOAD)
        if (config.endpoints.containsKey(ENDPOINT_DELETE) || config.endpoints.containsKey(ENDPOINT_BROWSE_DELETE)) add(ProviderCapability.DELETE)
        if (config.endpoints.containsKey(ENDPOINT_FILE_INFO)) add(ProviderCapability.FILE_INFO)
        if (config.endpoints.containsKey(ENDPOINT_DOWNLOAD_ARCHIVE)) add(ProviderCapability.ARCHIVE_DOWNLOAD)
        if (config.endpoints.containsKey(ENDPOINT_ARCHIVE_INFO)) add(ProviderCapability.ARCHIVE_BROWSE)
        if (config.endpoints.containsKey(ENDPOINT_BROWSE_DOWNLOAD_ARCHIVE)) add(ProviderCapability.FOLDER_ARCHIVE_DOWNLOAD)
        if (config.endpoints.containsKey(ENDPOINT_USER_INFO)) add(ProviderCapability.USER_QUOTA)
        if (config.endpoints.containsKey(ENDPOINT_LIST)) add(ProviderCapability.ENUMERATE)
        if (config.endpoints.containsKey(ENDPOINT_BROWSE_LIST)) add(ProviderCapability.BROWSE)
        if (config.endpoints.containsKey(ENDPOINT_BROWSE_MKDIR)) add(ProviderCapability.MKDIR)
        if (config.endpoints.containsKey(ENDPOINT_BROWSE_RENAME)) add(ProviderCapability.RENAME)
        if (config.endpoints.containsKey(ENDPOINT_USER_LISTS)) add(ProviderCapability.LISTS)
        if (config.endpoints.containsKey(ENDPOINT_RAW_ID) || config.endpoints.containsKey(ENDPOINT_BROWSE_DOWNLOAD)) add(ProviderCapability.SHARE_LINK)
    }

    /** Lists of files, when the config declares the user_lists endpoint. */
    override val lists: ListOps? = config.endpoints[ENDPOINT_USER_LISTS]?.let { listsOps(it) }

    /**
     * Looking inside archives, when the config declares archive_info (the listing) and archive_file (one file). The
     * endpoint says which archives it reaches: with {path} those in the folders, with {id} the files of the account (see
     * [reachesArchive]).
     */
    override val archives: ArchiveOps? = config.endpoints[ENDPOINT_ARCHIVE_INFO]?.let { infoEndpoint ->
        object : ArchiveOps {
            override fun canOpen(archive: StorageRef): Boolean = reachesArchive(infoEndpoint, archive)

            override suspend fun entries(archive: StorageRef): ApiResponse<List<ArchiveEntry>> {
                if (!canOpen(archive)) return ApiResponse.Error(ProviderError(ErrorCodes.NOT_SUPPORTED, "This host can't look inside this archive."))
                return reaching {
                    val result = buffered(infoEndpoint, archivePlaceholders(archive)) ?: return unresolved("archive_info")
                    return ZipInfo.entries(result.bodyText)
                }
            }

            override suspend fun read(
                archive: StorageRef,
                entryPath: String,
                outputStream: java.io.OutputStream,
                onProgress: (read: Long, total: Long?) -> Unit
            ): ApiResponse<Long> {
                return downloading(
                    ENDPOINT_ARCHIVE_FILE, "archive_file", outputStream, onProgress,
                    missing = { ProviderError(ErrorCodes.NOT_SUPPORTED, "This host has no archive_file endpoint configured.") }
                ) { archivePlaceholders(archive) + ("entry" to "/" + entryPath.trim('/')) }
            }
        }
    }

    override val rootPath: String = config.browseRoot

    /**
     * Headers for media loaded straight from the host (thumbnails, previews): the same login as the requests, but only
     * for URLs under the host's base address, so nothing is sent to other sites.
     */
    override fun requestHeaders(url: String): Map<String, String> {
        if (!url.startsWith(config.baseUrl)) return emptyMap()
        val header = resolveAuthPlan().header ?: return emptyMap()
        return mapOf(header.first to header.second)
    }

    /** Folder browsing, only when the config declares a browse_list endpoint (see [browseOps]). */
    override val browse: BrowseOps? = config.endpoints[ENDPOINT_BROWSE_LIST]?.let { browseOps(it) }

    // --- Credentials ---

    /** The header to send, and whether it's the session from signing in (which can expire). */
    private data class ResolvedAuth(val header: AuthHeader, val fromSession: Boolean)

    private fun badResponse(category: String, message: String, body: String): ApiResponse.Error {
        ProviderLog.e(category, "$message Body: ${ProviderLog.snippet(body)}")
        return ApiResponse.Error(ProviderError("bad_response", message))
    }

    private fun resolveAuth(): ResolvedAuth = resolveAuthPlan().also { auth ->
        ProviderLog.d("Auth", "${config.name}: ${auth.header?.first ?: "no header"}, ${if (auth.fromSession) "session token" else "credentials"}")
    }

    /** Which credentials the requests send: none when the config says the host must not get them. */
    private fun credentialsPlan(creds: Credentials): AuthPlan =
        if (config.sendCredentials) AuthHeaders.plan(config.auth, creds) else AuthPlan.None

    private fun resolveAuthPlan(): ResolvedAuth = when (val plan = credentialsPlan(credentials())) {
        is AuthPlan.PasswordBasic -> ResolvedAuth("Authorization" to AuthHeaders.basic(plan.username, plan.password), fromSession = false)
        is AuthPlan.SignedIn -> ResolvedAuth(AuthHeaders.forKey(config.auth, plan.token), fromSession = true)
        is AuthPlan.ApiKey -> ResolvedAuth(AuthHeaders.forKey(config.auth, plan.key), fromSession = false)
        AuthPlan.None -> ResolvedAuth(null, fromSession = false)
    }

    /**
     * Runs [call] with credentials. A session the host no longer accepts (401) is dropped, so the host shows as
     * signed out, and the call is retried once with whatever is left (the API key, if there is one).
     */
    private suspend fun <R> authorized(call: suspend (AuthHeader) -> R, status: (R) -> Int?): R {
        val auth = resolveAuth()
        val result = call(auth.header)
        if (auth.fromSession && status(result) == 401) {
            onLoginToken(null)
            return call(resolveAuth().header)
        }
        return result
    }

    /**
     * Runs one operation, turning a request that fails on the way (the network gone, a connection or stream reset) into
     * an error to show. Every operation goes through this: the client throws for those, and an exception escaping an
     * operation would crash the app (as a delete sometimes did), since its callers only expect errors as results.
     */
    private inline fun <T> reaching(operation: () -> ApiResponse<T>): ApiResponse<T> = try {
        operation()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ProviderLog.e("Http", "a request to '${config.name}' failed: ${e.message}", e)
        ApiResponse.Error(ProviderError(ErrorCodes.NETWORK_ERROR, e.message ?: "The host couldn't be reached."))
    }

    /**
     * An upload's request failing (the network gone, the file unreadable), as an error to show rather than an exception:
     * like every other host's upload, this one only ever throws for a cancel.
     */
    private fun uploadFailure(e: Exception): ApiResponse.Error {
        ProviderLog.e("Upload", "the upload failed: ${e.message}", e)
        return ApiResponse.Error(ProviderError(ErrorCodes.NETWORK_ERROR, e.message ?: "The host couldn't be reached."))
    }

    // --- Sign-in ---

    override suspend fun signIn(username: String, password: String, otp: String?): SignInResult {
        val passwordAuth = config.auth.passwordAuth
        val endpoint = passwordAuth?.login
        if (passwordAuth?.mode != PasswordAuthMode.LOGIN || endpoint == null) {
            return SignInResult.Failed("This host doesn't sign in with a username and password.")
        }
        val result = try {
            client.login(endpoint, username.trim(), password, otp?.filter(Char::isDigit))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return SignInResult.Failed(e.message ?: "The sign-in address couldn't be reached.")
        } ?: return SignInResult.Failed("The sign-in address couldn't be resolved.")
        return AuthHeaders.signInResult(endpoint, result.code, parseJson(result.bodyText), otpSent = !otp.isNullOrBlank())
    }

    override suspend fun signOut() {
        val logout = config.auth.passwordAuth?.logout
        val token = credentials().loginToken
        if (logout != null && token != null) {
            // Best effort: signing out locally must work even when the host can't be reached
            try {
                client.executeBuffered(logout, emptyMap(), AuthHeaders.forKey(config.auth, token))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
        onLoginToken(null)
    }

    private suspend fun buffered(endpoint: EndpointConfig, placeholders: Map<String, String>): HttpResult? =
        authorized({ client.executeBuffered(endpoint, placeholders, it) }, { it?.code })

    // What the operations below have in common. An endpoint's name is what it's called in their errors

    private fun notConfigured(name: String) = ProviderError("not_configured", "This host has no $name endpoint configured.")

    private fun unresolved(name: String) = ApiResponse.Error(ProviderError("bad_endpoint", "$name endpoint could not be resolved."))

    private fun idMissing(what: String = "") = ApiResponse.Error(ProviderError("file_id_missing", "File ID is required $what".trim() + "."))

    /** Sends the request of the endpoint [key], filled in with [placeholders]; [answer] makes the result of a successful one. */
    private suspend inline fun <T> calling(
        key: String,
        name: String,
        placeholders: () -> Map<String, String> = { emptyMap() },
        missing: () -> ProviderError = { notConfigured(name) },
        answer: (EndpointConfig, HttpResult) -> ApiResponse<T>
    ): ApiResponse<T> = reaching {
        val endpoint = config.endpoints[key] ?: return ApiResponse.Error(missing())
        val result = buffered(endpoint, placeholders()) ?: return unresolved(name)
        if (result.isSuccessful) answer(endpoint, result) else ApiResponse.Error(statusError(result))
    }

    /** The whole answer and the items at the endpoint's list path in it, for a [result] which lists something. */
    private inline fun <T> withItems(
        category: String,
        name: String,
        endpoint: EndpointConfig,
        result: HttpResult,
        use: (JsonElement, List<JsonElement>) -> ApiResponse<T>
    ): ApiResponse<T> {
        val body = parseJson(result.bodyText) ?: return badResponse(category, "$name response was not valid JSON.", result.bodyText)
        val items = DotPath.resolveArray(body, endpoint.listPath)
            ?: return badResponse(category, "$name response has no array at ${endpoint.listPath ?: "its root"}.", result.bodyText)
        return use(body, items)
    }

    /** Streams what the endpoint [key] answers into [outputStream]. */
    private suspend inline fun downloading(
        key: String,
        name: String,
        outputStream: OutputStream,
        noinline onProgress: (read: Long, total: Long?) -> Unit,
        missing: () -> ProviderError = { notConfigured(name) },
        placeholders: () -> Map<String, String>
    ): ApiResponse<Long> = reaching {
        val endpoint = config.endpoints[key] ?: return ApiResponse.Error(missing())
        val filledIn = placeholders()
        val download = authorized({ client.executeDownload(endpoint, filledIn, it, outputStream, onProgress) }, { it?.code })
        download?.toApiResponse() ?: unresolved(name)
    }

    /** Sends a file to the endpoint [key]; [uploaded] makes its node out of the answer, which is null when it isn't JSON. */
    private suspend inline fun uploading(
        key: String,
        name: String,
        placeholders: Map<String, String>,
        fileName: String,
        fileUri: Uri,
        context: Context,
        noinline onProgress: (sent: Long, total: Long?) -> Unit,
        uploaded: (EndpointConfig, JsonElement?) -> StorageNode
    ): ApiResponse<StorageNode> = reaching {
        val endpoint = config.endpoints[key] ?: return ApiResponse.Error(notConfigured(name))
        val result = try {
            authorized({ client.executeUpload(endpoint, placeholders, it, fileName, fileUri, context, onProgress) }, { it?.code })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return uploadFailure(e)
        } ?: return unresolved(name)
        if (!result.isSuccessful) return ApiResponse.Error(statusError(result))
        ApiResponse.Success(uploaded(endpoint, parseJson(result.bodyText)))
    }

    // --- Operations ---

    override val account: AccountOps? = config.endpoints[ENDPOINT_USER_INFO]?.let { endpoint ->
        object : AccountOps {
            override suspend fun accountInfo(): ApiResponse<AccountInfo> {
                return calling(ENDPOINT_USER_INFO, "user_info") { _, result ->
                    val body = parseJson(result.bodyText) ?: return ApiResponse.Error(ProviderError("bad_response", "user_info response was not valid JSON."))
                    ApiResponse.Success(
                        AccountInfo(
                            username = mapField(endpoint, body, "username"),
                            quotaUsedBytes = mapField(endpoint, body, "quota_used")?.toLongOrNull(),
                            quotaTotalBytes = mapField(endpoint, body, "quota_total")?.toLongOrNull()
                        )
                    )
                }
            }
        }
    }

    override val fileList: FileListOps? = config.endpoints[ENDPOINT_LIST]?.let { endpoint ->
        object : FileListOps {
            override suspend fun list(): ApiResponse<StorageListing> {
                return calling(ENDPOINT_LIST, "list") { _, result ->
                    withItems("Files", "list", endpoint, result) { _, items ->
                        ApiResponse.Success(
                            StorageListing(
                                breadcrumb = emptyList(),
                                children = items.map { item ->
                                    StorageNode(
                                        ref = StorageRef(id = mapField(endpoint, item, "id")),
                                        name = mapField(endpoint, item, "name") ?: "",
                                        isDirectory = false,
                                        size = mapField(endpoint, item, "size")?.toLongOrNull(),
                                        createdAt = mapField(endpoint, item, "created"),
                                        modifiedAt = mapField(endpoint, item, "modified"),
                                        mimeType = mapField(endpoint, item, "mime_type")
                                    )
                                },
                                canWrite = ProviderCapability.UPLOAD in capabilities,
                                canDelete = ProviderCapability.DELETE in capabilities
                            )
                        )
                    }
                }
            }
        }
    }

    override val fileStore = object : FileStoreOps {
        override suspend fun upload(
            fileName: String,
            fileUri: Uri,
            context: Context,
            onProgress: (sent: Long, total: Long?) -> Unit
        ): ApiResponse<StorageNode> {
            return uploading(ENDPOINT_UPLOAD, "upload", mapOf("filename" to fileName), fileName, fileUri, context, onProgress) { endpoint, body ->
                StorageNode(
                    ref = StorageRef(id = body?.let { mapField(endpoint, it, "id") }),
                    name = body?.let { mapField(endpoint, it, "name") } ?: fileName,
                    isDirectory = false,
                    size = body?.let { mapField(endpoint, it, "size") }?.toLongOrNull(),
                    mimeType = body?.let { mapField(endpoint, it, "mime_type") }
                )
            }
        }

        override suspend fun download(
            ref: StorageRef,
            outputStream: OutputStream,
            onProgress: (read: Long, total: Long?) -> Unit
        ): ApiResponse<Long> {
            return downloading(ENDPOINT_DOWNLOAD, "download", outputStream, onProgress) { mapOf("id" to (ref.id ?: return idMissing("to download a file"))) }
        }

        // The download_archive endpoint takes the ids joined by commas as {ids}, e.g. "/file/{ids}"
        override suspend fun downloadArchive(
            refs: List<StorageRef>,
            outputStream: java.io.OutputStream,
            onProgress: (read: Long, total: Long?) -> Unit
        ): ApiResponse<Long> {
            return downloading(
                ENDPOINT_DOWNLOAD_ARCHIVE, "download_archive", outputStream, onProgress,
                missing = { ProviderError(ErrorCodes.NOT_SUPPORTED, "This host can't download several files as one archive.") }
            ) { mapOf("ids" to refs.map { it.id ?: return idMissing("to download a file") }.joinToString(",")) }
        }

        override suspend fun fileInfo(ref: StorageRef): ApiResponse<StorageNode> {
            return calling(ENDPOINT_FILE_INFO, "file_info", { mapOf("id" to (ref.id ?: return idMissing())) }) { endpoint, result ->
                val body = parseJson(result.bodyText) ?: return ApiResponse.Error(ProviderError("bad_response", "file_info response was not valid JSON."))
                ApiResponse.Success(
                    StorageNode(
                        ref = StorageRef(id = ref.id),
                        name = mapField(endpoint, body, "name") ?: ref.id.orEmpty(),
                        isDirectory = false,
                        size = mapField(endpoint, body, "size")?.toLongOrNull(),
                        mimeType = mapField(endpoint, body, "mime_type")
                    )
                )
            }
        }

        override suspend fun delete(ref: StorageRef): ApiResponse<Unit> {
            return calling(ENDPOINT_DELETE, "delete", { mapOf("id" to (ref.id ?: return idMissing())) }) { _, _ -> ApiResponse.Success(Unit) }
        }
    }

    /**
     * The link to share a node: the config's share page when it has one, otherwise the node's own content URL, which
     * is the link a download uses without the download flag.
     */
    override fun shareUrl(node: StorageNode): String? {
        if (!node.isDirectory) {
            node.ref.id?.let { id ->
                config.endpoints[ENDPOINT_SHARE_ID]?.let { return client.resolveUrl(it, mapOf("id" to id))?.toString() }
            }
            if (node.ref.path.isNotBlank()) {
                config.endpoints[ENDPOINT_SHARE_PATH]?.let { return client.resolveUrl(it, mapOf("path" to node.ref.path.trim('/')))?.toString() }
            }
        }
        return rawContentUrl(node, attachment = false)
    }

    /** The config's page of a list, when it has one. */
    override fun listShareUrl(listId: String): String? =
        config.endpoints[ENDPOINT_SHARE_LIST]?.let { client.resolveUrl(it, mapOf("list_id" to listId))?.toString() }

    override fun thumbnailUrl(node: StorageNode): String? {
        if (node.isDirectory) return null
        node.ref.id?.let { id ->
            config.endpoints[ENDPOINT_THUMBNAIL_ID]?.let { return client.resolveUrl(it, mapOf("id" to id))?.toString() }
        }
        val endpoint = config.endpoints[ENDPOINT_BROWSE_THUMBNAIL] ?: return null
        if (node.ref.path.isBlank()) return null
        return client.resolveUrl(endpoint, mapOf("path" to node.ref.path.trim('/')))?.toString()
    }

    override fun rawContentUrl(node: StorageNode, attachment: Boolean): String? {
        if (node.isDirectory) return null
        node.ref.id?.let { id ->
            val endpoint = config.endpoints[ENDPOINT_RAW_ID] ?: return@let
            val text = client.resolveUrl(endpoint, mapOf("id" to id))?.toString() ?: return null
            return if (!attachment) text else text + (if ('?' in text) "&download" else "?download")
        }
        val endpoint = config.endpoints[ENDPOINT_BROWSE_DOWNLOAD] ?: return null
        if (node.ref.path.isBlank()) return null
        val url = client.resolveUrl(endpoint, mapOf("path" to node.ref.path.trim('/'))) ?: return null
        val text = url.toString()
        return if (!attachment) text else text + (if ('?' in text) "&attach" else "?attach")
    }

    // --- Test connection ---

    /**
     * Reachability of the base URL and each endpoint (HEAD only, no credentials), plus a real check of the saved
     * credentials (the session, a directly-sent password, or the API key) against the read-only user_info endpoint.
     * It never signs in: that's the explicit [signIn], which may need a two-factor code.
     */
    override suspend fun validate(): ProviderValidationResult {
        val fields = buildList {
            val baseCode = client.probe("", emptyMap())
            add(FieldValidation("base_url", "Base URL", baseCode != null, if (baseCode != null) "Reachable" else "Couldn't reach it"))
            add(checkCredentials())
            val placeholders = mapOf(
                "filename" to "test.txt", "id" to "test", "path" to "test", "target" to "test",
                "action" to "mkdir", "make_parents" to "", "recursive" to ""
            )
            config.endpoints.forEach { (key, endpoint) ->
                val code = client.probe(endpoint.path, placeholders)
                add(FieldValidation(key, key, code != null, if (code != null) "Reachable" else "Couldn't reach it"))
            }
        }
        return ProviderValidationResult(fields)
    }

    private suspend fun checkCredentials(): FieldValidation {
        val creds = credentials()
        val plan = credentialsPlan(creds)
        val label = when (plan) {
            is AuthPlan.SignedIn -> "Sign-in"
            is AuthPlan.PasswordBasic -> "Username & password"
            is AuthPlan.ApiKey -> "API key"
            AuthPlan.None -> "Credentials"
        }
        if (plan == AuthPlan.None) {
            return when {
                config.auth.type == AuthType.NONE && config.auth.passwordAuth == null ->
                    FieldValidation("credentials", label, ok = true, message = "This host doesn't use any")
                config.auth.passwordAuth?.mode == PasswordAuthMode.LOGIN ->
                    FieldValidation("credentials", label, ok = false, message = "Not signed in: sign in, or add an API key")
                else -> FieldValidation("credentials", label, ok = false, message = "Nothing entered: add an API key" +
                    if (config.auth.passwordAuth != null) " or a username and password" else "")
            }
        }

        return try {
            val auth = resolveAuth()
            val userInfo = config.endpoints[ENDPOINT_USER_INFO]
                ?: return FieldValidation(
                    "credentials", label, ok = true, inconclusive = true,
                    message = "Not checked: no user_info endpoint"
                )
            val result = client.executeBuffered(userInfo, emptyMap(), auth.header)
                ?: return FieldValidation("credentials", label, ok = false, message = "The user_info endpoint couldn't be resolved")
            when {
                result.isSuccessful -> {
                    val username = parseJson(result.bodyText)?.let { mapField(userInfo, it, "username") }
                    FieldValidation("credentials", label, ok = true, message = username?.let { "Accepted, signed in as $it" } ?: "Accepted")
                }
                // An expired session: drop it so the host shows as signed out (the password isn't kept to renew it)
                auth.fromSession && result.code == 401 -> {
                    onLoginToken(null)
                    FieldValidation("credentials", label, ok = false, message = "Your session has expired, sign in again")
                }
                result.code == 401 || result.code == 403 -> FieldValidation("credentials", label, ok = false, message = "Rejected (HTTP ${result.code}): ${serverMessage(result)}")
                else -> FieldValidation("credentials", label, ok = false, message = "Unexpected answer: ${serverMessage(result)}")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FieldValidation("credentials", label, ok = false, message = "Couldn't check: ${e.message ?: "the host couldn't be reached"}")
        }
    }

    // --- Folder browsing ---

    private fun browseOps(listEndpoint: EndpointConfig): BrowseOps = object : BrowseOps {
        override suspend fun list(path: String): ApiResponse<StorageListing> {
            return calling(ENDPOINT_BROWSE_LIST, "browse_list", { mapOf("path" to path.trim('/')) }) { _, result ->
                withItems("Filesystem", "browse_list", listEndpoint, result) { body, items ->
                    ApiResponse.Success(
                        StorageListing(
                            breadcrumb = DotPath.resolveArray(body, listEndpoint.breadcrumbPath).orEmpty().map { nodeFrom(listEndpoint, it) },
                            children = items.map { nodeFrom(listEndpoint, it) },
                            canWrite = listingFlag(listEndpoint, body, "can_write") ?: (ProviderCapability.UPLOAD in capabilities),
                            canDelete = listingFlag(listEndpoint, body, "can_delete") ?: (ProviderCapability.DELETE in capabilities)
                        )
                    )
                }
            }
        }

        override suspend fun upload(
            path: String,
            fileUri: Uri,
            context: Context,
            makeParents: Boolean,
            onProgress: (sent: Long, total: Long?) -> Unit
        ): ApiResponse<StorageNode> {
            val target = path.trim('/')
            val name = target.substringAfterLast('/')
            val placeholders = mapOf("path" to target, "make_parents" to makeParentsValue(makeParents))
            return uploading(ENDPOINT_BROWSE_UPLOAD, "browse upload", placeholders, name, fileUri, context, onProgress) { endpoint, body ->
                body?.let { nodeFrom(endpoint, it) } ?: StorageNode(ref = StorageRef(path = target), name = name, isDirectory = false)
            }
        }

        override suspend fun download(
            path: String,
            outputStream: OutputStream,
            onProgress: (read: Long, total: Long?) -> Unit
        ): ApiResponse<Long> {
            return downloading(ENDPOINT_BROWSE_DOWNLOAD, "browse download", outputStream, onProgress) { mapOf("path" to path.trim('/')) }
        }

        // The browse_download_archive endpoint takes the folder as {path}, e.g. "/filesystem/{path}?bulk_download"
        override suspend fun downloadFolderArchive(
            path: String,
            outputStream: OutputStream,
            onProgress: (read: Long, total: Long?) -> Unit
        ): ApiResponse<Long> {
            return downloading(
                ENDPOINT_BROWSE_DOWNLOAD_ARCHIVE, "browse_download_archive", outputStream, onProgress,
                missing = { ProviderError(ErrorCodes.NOT_SUPPORTED, "This host can't download a folder as one archive.") }
            ) { mapOf("path" to path.trim('/')) }
        }

        override suspend fun createDirectory(path: String, makeParents: Boolean): ApiResponse<Unit> {
            val placeholders = mapOf("path" to path.trim('/'), "action" to if (makeParents) "mkdirall" else "mkdir")
            return calling(ENDPOINT_BROWSE_MKDIR, "mkdir", { placeholders }) { _, _ -> ApiResponse.Success(Unit) }
        }

        override suspend fun rename(path: String, targetPath: String, makeParents: Boolean): ApiResponse<StorageNode> {
            val target = targetPath.trim('/')
            val placeholders = mapOf("path" to path.trim('/'), "target" to target, "make_parents" to makeParentsValue(makeParents))
            return calling(ENDPOINT_BROWSE_RENAME, "rename", { placeholders }) { endpoint, result ->
                ApiResponse.Success(
                    parseJson(result.bodyText)?.let { nodeFrom(endpoint, it) }
                        ?: StorageNode(ref = StorageRef(path = target), name = target.substringAfterLast('/'), isDirectory = false)
                )
            }
        }

        override suspend fun importFiles(path: String, fileIds: List<String>): ApiResponse<Unit> {
            val placeholders = mapOf("path" to path.trim('/'), "files_json" to JsonArray(fileIds.map { JsonPrimitive(it) }).toString())
            return calling(
                ENDPOINT_BROWSE_IMPORT, "import", { placeholders },
                missing = { ProviderError(ErrorCodes.NOT_SUPPORTED, "This host can't import files into a folder.") }
            ) { _, _ -> ApiResponse.Success(Unit) }
        }

        override suspend fun delete(path: String, recursive: Boolean): ApiResponse<Unit> {
            val placeholders = mapOf("path" to path.trim('/'), "recursive" to makeParentsValue(recursive))
            return calling(ENDPOINT_BROWSE_DELETE, "browse delete", { placeholders }) { _, _ -> ApiResponse.Success(Unit) }
        }
    }

    // --- Lists of files ---

    /** The JSON values a list request sends: the title as a string, the files as [{"id": ...}]. */
    private fun listJsonPlaceholders(title: String, fileIds: List<String>): Map<String, String> = mapOf(
        "title_json" to JsonPrimitive(title.trim().ifEmpty { "Pixeldrain List" }).toString(),
        "files_json" to JsonArray(fileIds.map { JsonObject(mapOf("id" to JsonPrimitive(it))) }).toString()
    )

    private fun listsOps(overview: EndpointConfig): ListOps = object : ListOps {
        override suspend fun lists(): ApiResponse<List<FileList>> {
            return calling(ENDPOINT_USER_LISTS, "user_lists") { _, result ->
                withItems("Lists", "user_lists", overview, result) { _, items ->
                    ApiResponse.Success(
                        items.map { item ->
                            FileList(
                                id = mapField(overview, item, "id").orEmpty(),
                                title = mapField(overview, item, "title").orEmpty(),
                                fileCount = mapField(overview, item, "file_count")?.toIntOrNull() ?: 0,
                                canEdit = mapField(overview, item, "can_edit")?.lowercase() == "true"
                            )
                        }
                    )
                }
            }
        }

        override suspend fun listContents(id: String): ApiResponse<FileListDetail> {
            return calling(ENDPOINT_LIST_INFO, "list_info", { mapOf("list_id" to id) }) { endpoint, result ->
                withItems("Lists", "list_info", endpoint, result) { body, files ->
                    ApiResponse.Success(
                        FileListDetail(
                            id = id,
                            title = endpoint.listingMap["title"]?.let { DotPath.resolveString(body, it) }.orEmpty(),
                            canEdit = listingFlag(endpoint, body, "can_edit") ?: false,
                            files = files.map { nodeFrom(endpoint, it) }
                        )
                    )
                }
            }
        }

        override suspend fun create(title: String, fileIds: List<String>): ApiResponse<String> {
            return calling(ENDPOINT_LIST_CREATE, "list_create", { listJsonPlaceholders(title, fileIds) }) { endpoint, result ->
                parseJson(result.bodyText)?.let { mapField(endpoint, it, "id") }?.let { ApiResponse.Success(it) }
                    ?: ApiResponse.Error(ProviderError("bad_response", "The new list has no id in the response."))
            }
        }

        override suspend fun update(id: String, title: String, fileIds: List<String>): ApiResponse<Unit> {
            return calling(ENDPOINT_LIST_UPDATE, "list_update", { listJsonPlaceholders(title, fileIds) + ("list_id" to id) }) { _, _ -> ApiResponse.Success(Unit) }
        }

        override suspend fun delete(id: String): ApiResponse<Unit> {
            return calling(ENDPOINT_LIST_DELETE, "list_delete", { mapOf("list_id" to id) }) { _, _ -> ApiResponse.Success(Unit) }
        }
    }

    /** A node from one item of a browse response, mapped by the endpoint's response_map. */
    private fun nodeFrom(endpoint: EndpointConfig, item: JsonElement): StorageNode {
        val path = mapField(endpoint, item, "path").orEmpty()
        return StorageNode(
            ref = StorageRef(path = path, id = mapField(endpoint, item, "id")),
            name = mapField(endpoint, item, "name") ?: path.substringAfterLast('/'),
            isDirectory = mapField(endpoint, item, "is_directory")?.lowercase()?.let { it in DIRECTORY_VALUES } ?: false,
            size = mapField(endpoint, item, "size")?.toLongOrNull(),
            createdAt = mapField(endpoint, item, "created"),
            modifiedAt = mapField(endpoint, item, "modified"),
            mimeType = mapField(endpoint, item, "mime_type")
        )
    }

    /** A boolean of the listing as a whole (listing_map), or null when the config doesn't map it. */
    private fun listingFlag(endpoint: EndpointConfig, body: JsonElement, key: String): Boolean? =
        endpoint.listingMap[key]?.let { DotPath.resolveString(body, it)?.lowercase() == "true" }

    /** "true" for a flag that is set, "" otherwise, so an optional query or form field is left out. */
    private fun makeParentsValue(flag: Boolean): String = if (flag) "true" else ""

    // --- Helpers ---

    /** The server's own error message when it sent one ({"message": ...}), otherwise the status code. */
    private fun serverMessage(result: HttpResult): String =
        DotPath.errorMessage(parseJson(result.bodyText)) ?: "HTTP ${result.code}"

    private fun statusError(result: HttpResult): ProviderError =
        ProviderError(code = "http_${result.code}", message = "Request failed: ${serverMessage(result)}", httpStatus = result.code)

    private fun parseJson(text: String): JsonElement? = try {
        json.parseToJsonElement(text)
    } catch (_: Exception) {
        null
    }

    private fun mapField(endpoint: EndpointConfig, body: JsonElement, field: String): String? =
        endpoint.responseMap[field]?.let { path -> DotPath.resolveString(body, path) }
}
