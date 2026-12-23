package tools.senko.materialdrain.provider.pixeldrain.internal

import tools.senko.materialdrain.provider.api.send
import tools.senko.materialdrain.provider.api.hostHttpClient
import tools.senko.materialdrain.provider.api.execute
import tools.senko.materialdrain.provider.api.copyTo
import tools.senko.materialdrain.provider.api.HttpResult
import android.util.Base64
import android.util.Log
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.IOException
import java.io.OutputStream

internal const val PIXELDRAIN_HOST = "pixeldrain.com"
private const val TAG_HTTP = "PIXEL_HTTP"

/**
 * Shared networking used by the core, filesystem and user API implementations: one OkHttp
 * connection pool, one Ktor client for JSON calls, and the streaming/error helpers. With [logRequests] the JSON calls'
 * headers are written to the log (without the login), for a debug build; otherwise nothing is made of them.
 */
class PixeldrainHttpClient(private val logRequests: Boolean = false) {

    internal val okHttpClient: OkHttpClient = hostHttpClient { protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1)) }

    internal val json = Json {
        isLenient = true
        ignoreUnknownKeys = true
    }

    internal val ktor = HttpClient(OkHttp) {
        engine {
            preconfigured = okHttpClient
        }
        install(ContentNegotiation) {
            val jsonFormatter = Json {
                prettyPrint = true
                isLenient = true
                ignoreUnknownKeys = true
            }
            json(jsonFormatter, contentType = ContentType.Application.Json)
            json(jsonFormatter, contentType = ContentType.Text.Plain) // Added for flexibility with text/plain responses
        }
        install(HttpTimeout) {
            requestTimeoutMillis = null
            connectTimeoutMillis = 30000L
            socketTimeoutMillis = 900000L
        }
        if (logRequests) install(Logging) {
            logger = object : Logger {
                override fun log(message: String) {
                    Log.d("KTOR_HTTP_CLIENT", message)
                }
            }
            level = LogLevel.HEADERS
            sanitizeHeader { header -> header == HttpHeaders.Authorization || header == HttpHeaders.Cookie }
        }
        install(HttpRequestRetry) {
            retryOnServerErrors(maxRetries = 2)
            retryOnExceptionIf { _, cause ->
                cause is IOException && cause !is java.net.SocketTimeoutException
            }
        }
    }

    internal fun basicAuth(apiKey: String): String =
        "Basic " + Base64.encodeToString(":$apiKey".toByteArray(), Base64.NO_WRAP)

    /** https://pixeldrain.com/api/{segments...}; every segment is percent-encoded individually. */
    internal fun apiUrl(vararg segments: String): HttpUrl.Builder {
        val builder = HttpUrl.Builder().scheme("https").host(PIXELDRAIN_HOST).addPathSegment("api")
        segments.forEach { builder.addPathSegment(it) }
        return builder
    }

    /** Filesystem paths such as "me/photos/a.png" or "/me/photos/a.png" become individual path segments. */
    internal fun filesystemUrl(path: String): HttpUrl.Builder {
        val builder = apiUrl("filesystem")
        path.split('/').filter { it.isNotEmpty() }.forEach { builder.addPathSegment(it) }
        return builder
    }

    /** Sends a request and buffers the whole (small) response body. Throws IOException on network errors. */
    internal suspend fun send(request: Request): HttpResult = okHttpClient.send(request)

    /** Streams the response body of [request] into [outputStream]. */
    internal suspend fun downloadToStream(
        request: Request,
        outputStream: OutputStream,
        onProgress: (bytesRead: Long, totalBytes: Long?) -> Unit
    ): PixeldrainResult<Long> {
        return try {
            okHttpClient.execute(request) { response ->
                if (response.code == 200) {
                    try {
                        PixeldrainResult.Success(response.body.copyTo(outputStream, onProgress))
                    } catch (e: IOException) {
                        Log.e(TAG_HTTP, "IOException during stream copy: ${e.message}", e)
                        PixeldrainResult.Error(FileUploadResponse(success = false, value = "download_stream_copy_error", message = e.message ?: "Error copying download stream"))
                    }
                } else {
                    PixeldrainResult.Error(parseError(response.code, response.body.string(), "download_failed_status"))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG_HTTP, "Exception during download to stream: ${e.message}", e)
            PixeldrainResult.Error(FileUploadResponse(success = false, value = "network_exception_file_download_stream", message = e.message ?: "Couldn't reach Pixeldrain."))
        }
    }

    internal fun parseError(code: Int, body: String, fallbackValue: String): FileUploadResponse =
        try {
            json.decodeFromString<FileUploadResponse>(body)
        } catch (_: Exception) {
            FileUploadResponse(success = false, value = "${fallbackValue}_$code", message = "Request failed: HTTP $code")
        }

    /** Ktor variant of [parseError] for the JSON calls which use the Ktor client. */
    internal suspend fun parseError(response: HttpResponse, fallbackValue: String): FileUploadResponse =
        try {
            response.body<FileUploadResponse>()
        } catch (_: Exception) {
            FileUploadResponse(success = false, value = "${fallbackValue}_${response.status.value}", message = "Request failed: HTTP ${response.status.value} ${response.status.description}")
        }

    /** Maps a buffered response of a modifying call to the common result type. */
    internal fun mutationResult(raw: HttpResult, successMessage: String, errorFallback: String): PixeldrainResult<FileUploadResponse> =
        if (raw.isSuccessful) {
            // Success bodies are either the {success, value, message} object or a node object
            val parsed = try { json.decodeFromString<FileUploadResponse>(raw.bodyText) } catch (_: Exception) { null }
            PixeldrainResult.Success(parsed ?: FileUploadResponse(success = true, value = "ok", message = successMessage))
        } else {
            PixeldrainResult.Error(parseError(raw.code, raw.bodyText, errorFallback))
        }
}
