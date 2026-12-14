package tools.senko.materialdrain.provider.s3

import tools.senko.materialdrain.provider.api.send
import tools.senko.materialdrain.provider.api.hostHttpClient
import tools.senko.materialdrain.provider.api.download
import tools.senko.materialdrain.provider.api.contentUriBody
import tools.senko.materialdrain.provider.api.HttpResult
import tools.senko.materialdrain.provider.api.HttpDownload
import android.content.Context
import android.net.Uri
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.source
import java.io.OutputStream

/**
 * Builds and signs ([S3Signer]) requests against [endpoint]/[bucket]. [pathStyle] picks
 * `endpoint/bucket/key` vs. virtual-hosted `bucket.endpoint/key` addressing.
 */
internal class S3Client(private val endpoint: String, private val bucket: String, private val pathStyle: Boolean) {

    val okHttpClient: OkHttpClient = hostHttpClient()

    /** Resolves [key] (may be empty, for the bucket root) under [bucket]. A trailing slash in [key] (the folder-marker convention) is preserved. */
    fun objectUrl(key: String): HttpUrl? {
        val base = endpoint.toHttpUrlOrNull() ?: return null
        val builder = base.newBuilder()
        if (pathStyle) builder.addPathSegment(bucket) else builder.host("$bucket.${base.host}")
        key.split('/').filter { it.isNotEmpty() }.forEach { builder.addPathSegment(it) }
        if (key.isNotEmpty() && key.endsWith("/")) builder.addPathSegment("")
        return builder.build()
    }

    private fun Request.Builder.sign(
        method: String, url: HttpUrl, accessKeyId: String, secretAccessKey: String, region: String,
        payloadHash: String, extra: Map<String, String> = emptyMap()
    ): Request.Builder {
        S3Signer.sign(method, url, accessKeyId, secretAccessKey, region, payloadHash, extra).forEach { (k, v) -> header(k, v) }
        return this
    }

    /** `ListObjectsV2`. [delimiter] null lists every key under [prefix] recursively; `"/"` scopes it to one level. */
    suspend fun listObjects(
        prefix: String, delimiter: String?, continuationToken: String?, maxKeys: Int,
        accessKeyId: String, secretAccessKey: String, region: String
    ): HttpResult? {
        val base = objectUrl("") ?: return null
        val builder = base.newBuilder().addQueryParameter("list-type", "2").addQueryParameter("max-keys", maxKeys.toString())
        if (prefix.isNotEmpty()) builder.addQueryParameter("prefix", prefix)
        if (delimiter != null) builder.addQueryParameter("delimiter", delimiter)
        if (continuationToken != null) builder.addQueryParameter("continuation-token", continuationToken)
        val url = builder.build()
        val request = Request.Builder().url(url).get()
            .sign("GET", url, accessKeyId, secretAccessKey, region, S3Signer.sha256Hex(""))
            .build()
        return okHttpClient.send(request)
    }

    suspend fun putObject(
        key: String, fileUri: Uri, context: Context, accessKeyId: String, secretAccessKey: String, region: String,
        onProgress: (sent: Long, total: Long?) -> Unit
    ): HttpResult? {
        val url = objectUrl(key) ?: return null
        val request = Request.Builder().url(url).put(contentUriBody(context, fileUri, onProgress))
            .sign("PUT", url, accessKeyId, secretAccessKey, region, UNSIGNED_PAYLOAD)
            .build()
        return okHttpClient.send(request)
    }

    /** The zero-byte "folder marker" object convention every S3 console/browser uses. */
    suspend fun putEmptyObject(key: String, accessKeyId: String, secretAccessKey: String, region: String): HttpResult? {
        val url = objectUrl(key) ?: return null
        val payloadHash = S3Signer.sha256Hex(ByteArray(0))
        val request = Request.Builder().url(url).put(ByteArray(0).toRequestBody())
            .sign("PUT", url, accessKeyId, secretAccessKey, region, payloadHash)
            .build()
        return okHttpClient.send(request)
    }

    suspend fun deleteObject(key: String, accessKeyId: String, secretAccessKey: String, region: String): HttpResult? {
        val url = objectUrl(key) ?: return null
        val request = Request.Builder().url(url).delete()
            .sign("DELETE", url, accessKeyId, secretAccessKey, region, S3Signer.sha256Hex(""))
            .build()
        return okHttpClient.send(request)
    }

    /** Server-side copy ([sourceKey] to [destinationKey]), the building block [tools.senko.materialdrain.provider.s3.S3StorageProvider] uses for rename. */
    suspend fun copyObject(sourceKey: String, destinationKey: String, accessKeyId: String, secretAccessKey: String, region: String): HttpResult? {
        val url = objectUrl(destinationKey) ?: return null
        // A trailing slash (the folder-marker convention) must be preserved, same as objectUrl does.
        val encodedSourceKey = sourceKey.split('/').filter { it.isNotEmpty() }.joinToString("/") { S3Signer.awsUriEncode(it, encodeSlash = false) } +
            if (sourceKey.isNotEmpty() && sourceKey.endsWith("/")) "/" else ""
        val sourcePath = "/" + S3Signer.awsUriEncode(bucket, encodeSlash = false) + "/" + encodedSourceKey
        val extra = mapOf("x-amz-copy-source" to sourcePath)
        val request = Request.Builder().url(url).put(ByteArray(0).toRequestBody())
            .sign("PUT", url, accessKeyId, secretAccessKey, region, S3Signer.sha256Hex(""), extra)
            .build()
        return okHttpClient.send(request)
    }

    suspend fun getObject(
        key: String, accessKeyId: String, secretAccessKey: String, region: String,
        outputStream: OutputStream, onProgress: (read: Long, total: Long?) -> Unit
    ): HttpDownload? {
        val url = objectUrl(key) ?: return null
        val request = Request.Builder().url(url).get()
            .sign("GET", url, accessKeyId, secretAccessKey, region, S3Signer.sha256Hex(""))
            .build()
        return okHttpClient.download(request, outputStream, onProgress)
    }

    fun presignedGetUrl(key: String, accessKeyId: String, secretAccessKey: String, region: String, expirySeconds: Long): HttpUrl? {
        val url = objectUrl(key) ?: return null
        return S3Signer.presign(url, accessKeyId, secretAccessKey, region, expirySeconds)
    }
}
