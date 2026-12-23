package tools.senko.materialdrain.provider.webdav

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
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.OutputStream

/** Requests every property this app understands; some servers (notably older Apache mod_dav) don't default to it on an empty body. */
private val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8" ?>
<D:propfind xmlns:D="DAV:">
  <D:prop>
    <D:resourcetype/>
    <D:getcontentlength/>
    <D:getlastmodified/>
    <D:getcontenttype/>
    <D:getetag/>
  </D:prop>
</D:propfind>"""

/**
 * Builds and executes WebDAV requests. [rootPath] scopes every request under a fixed subtree of the
 * share, the same role [tools.senko.materialdrain.provider.api.WebDavConfig.rootPath] plays in the
 * config; it's fixed per provider instance, unlike [baseUrl] which is passed per call since it may embed
 * a `{username}` placeholder resolved from credentials that can change at runtime.
 */
internal class WebDavClient(private val rootPath: String) {

    val okHttpClient: OkHttpClient = hostHttpClient()

    /** Resolves [path] (relative to [rootPath]) against [baseUrl], percent-encoding each segment. */
    fun resolveUrl(baseUrl: String, path: String): HttpUrl? {
        val base = baseUrl.toHttpUrlOrNull() ?: return null
        val builder = base.newBuilder()
        (rootPath.trim('/') + "/" + path.trim('/')).split('/').filter { it.isNotEmpty() }.forEach { builder.addPathSegment(it) }
        return builder.build()
    }

    private fun Request.Builder.applyAuth(auth: AuthHeader): Request.Builder = if (auth == null) this else header(auth.first, auth.second)

    suspend fun propfind(baseUrl: String, path: String, depth: Int, auth: AuthHeader): HttpResult? {
        val url = resolveUrl(baseUrl, path) ?: return null
        val body = PROPFIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaTypeOrNull())
        val request = Request.Builder().url(url).method("PROPFIND", body).header("Depth", depth.toString()).applyAuth(auth).build()
        return okHttpClient.send(request)
    }

    suspend fun mkcol(baseUrl: String, path: String, auth: AuthHeader): HttpResult? {
        val url = resolveUrl(baseUrl, path) ?: return null
        return okHttpClient.send(Request.Builder().url(url).method("MKCOL", null).applyAuth(auth).build())
    }

    /** [destinationPath] is relative, like [path]; resolved against the same [baseUrl]/[rootPath]. */
    suspend fun move(baseUrl: String, path: String, destinationPath: String, auth: AuthHeader): HttpResult? {
        val url = resolveUrl(baseUrl, path) ?: return null
        val destination = resolveUrl(baseUrl, destinationPath) ?: return null
        val request = Request.Builder().url(url).method("MOVE", null)
            .header("Destination", destination.toString())
            .header("Overwrite", "F")
            .applyAuth(auth).build()
        return okHttpClient.send(request)
    }

    suspend fun delete(baseUrl: String, path: String, auth: AuthHeader): HttpResult? {
        val url = resolveUrl(baseUrl, path) ?: return null
        return okHttpClient.send(Request.Builder().url(url).delete().applyAuth(auth).build())
    }

    suspend fun put(
        baseUrl: String,
        path: String,
        fileUri: Uri,
        context: Context,
        auth: AuthHeader,
        onProgress: (sent: Long, total: Long?) -> Unit
    ): HttpResult? {
        val url = resolveUrl(baseUrl, path) ?: return null
        return okHttpClient.send(Request.Builder().url(url).put(contentUriBody(context, fileUri, onProgress)).applyAuth(auth).build())
    }

    suspend fun get(
        baseUrl: String,
        path: String,
        auth: AuthHeader,
        outputStream: OutputStream,
        onProgress: (read: Long, total: Long?) -> Unit
    ): HttpDownload? {
        val url = resolveUrl(baseUrl, path) ?: return null
        val request = Request.Builder().url(url).get().applyAuth(auth).build()
        return okHttpClient.download(request, outputStream, onProgress)
    }
}
