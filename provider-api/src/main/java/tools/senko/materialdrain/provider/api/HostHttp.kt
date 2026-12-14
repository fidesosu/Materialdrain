package tools.senko.materialdrain.provider.api

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okio.BufferedSink
import okio.Source
import okio.buffer
import okio.sink
import okio.source
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

// What every host spoken to over HTTP has in common: the client, sending a request, and files going up and down

private const val TRANSFER_CHUNK_BYTES = 64L * 1024

/**
 * The HTTP client of a host. Nothing but connecting has a time limit, as a transfer takes as long as it takes.
 * [configure] adds what only that host needs.
 */
fun hostHttpClient(configure: OkHttpClient.Builder.() -> Unit = {}): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(30, TimeUnit.SECONDS)
    .writeTimeout(0, TimeUnit.SECONDS)
    .readTimeout(0, TimeUnit.SECONDS)
    .apply(configure)
    .addHttpInterceptors()
    .build()

/** A host's answer, its whole (small) body read. */
class HttpResult(val code: Int, val bodyText: String) {
    val isSuccessful: Boolean get() = code in 200..299
}

/** How a download went: [bytes] is what was written, nothing when the host refused it with [code]. */
class HttpDownload(val code: Int, val bytes: Long) {
    fun toApiResponse(): ApiResponse<Long> =
        if (code in 200..299) ApiResponse.Success(bytes)
        else ApiResponse.Error(ProviderError("download_failed_status_$code", "Download failed: HTTP $code"))
}

/** Sends [request] and hands the answer to [read] on an IO thread. Cancelling the coroutine drops the connection at once. */
suspend fun <T> OkHttpClient.execute(request: Request, read: (Response) -> T): T = coroutineScope {
    val call = newCall(request)
    val worker = async(Dispatchers.IO) { call.execute().use(read) }
    try {
        worker.await()
    } catch (e: CancellationException) {
        call.cancel()
        throw e
    }
}

/** Sends [request] and reads the whole answer. Throws an IOException when the host can't be reached. */
suspend fun OkHttpClient.send(request: Request): HttpResult = execute(request) { HttpResult(it.code, it.body.string()) }

/** Streams the answer to [request] into [outputStream], if it's a successful one. */
suspend fun OkHttpClient.download(
    request: Request,
    outputStream: OutputStream,
    onProgress: (read: Long, total: Long?) -> Unit
): HttpDownload = execute(request) { response ->
    HttpDownload(response.code, if (response.isSuccessful) response.body.copyTo(outputStream, onProgress) else 0L)
}

/** Streams the body into [outputStream]; returns how many bytes it was. */
fun ResponseBody.copyTo(outputStream: OutputStream, onProgress: (read: Long, total: Long?) -> Unit): Long {
    val total = contentLength().takeIf { it >= 0 }
    val sink = outputStream.sink().buffer()
    val copied = sink.copyFrom(source()) { onProgress(it, total) }
    sink.flush()
    return copied
}

/** Copies all of [source]. Progress is passed on a few times a second (the last one always), see [ProgressThrottle]. */
private fun BufferedSink.copyFrom(source: Source, onProgress: (Long) -> Unit): Long {
    val progress = ProgressThrottle(onProgress)
    var copied = 0L
    while (true) {
        val read = source.read(buffer, TRANSFER_CHUNK_BYTES)
        if (read == -1L) break
        emitCompleteSegments()
        copied += read
        progress.update(copied)
    }
    progress.finish(copied)
    return copied
}

/** Streams what [openStream] opens straight to the host, without holding it in memory. [length] is -1 when it isn't known. */
class StreamingBody(
    private val mediaType: String?,
    private val length: Long,
    private val openStream: () -> InputStream?,
    private val onProgress: (sent: Long) -> Unit
) : RequestBody() {
    override fun contentType() = mediaType?.toMediaTypeOrNull()
    override fun contentLength() = length

    override fun writeTo(sink: BufferedSink) {
        val input = openStream() ?: throw IOException("Failed to open input stream for upload.")
        input.source().use { sink.copyFrom(it, onProgress) }
    }
}

/** The file at [uri] as the body of an upload. */
fun contentUriBody(context: Context, uri: Uri, onProgress: (sent: Long, total: Long?) -> Unit): RequestBody {
    val contentResolver = context.contentResolver
    val size = queryContentSize(context, uri)
    return StreamingBody(
        mediaType = contentResolver.getType(uri) ?: "application/octet-stream",
        length = size ?: -1L,
        openStream = { contentResolver.openInputStream(uri) },
        onProgress = { onProgress(it, size) }
    )
}

/**
 * What [request] gives, as a result: an error when the host can't be reached, or when it gives null, which means that the
 * address couldn't be made out of the host's settings ([badAddress] says so). Only a cancel is still thrown.
 */
inline fun <T : Any> reachingHost(badAddress: String, request: () -> T?): ApiResponse<T> = try {
    request()?.let { ApiResponse.Success(it) } ?: ApiResponse.Error(ProviderError("bad_endpoint", badAddress))
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    ApiResponse.Error(ProviderError(ErrorCodes.NETWORK_ERROR, e.message ?: "Couldn't reach the server."))
}
