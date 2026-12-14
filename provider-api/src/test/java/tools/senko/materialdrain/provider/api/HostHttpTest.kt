package tools.senko.materialdrain.provider.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

class HostHttpTest {

    private val server = MockWebServer()
    private val client = hostHttpClient()
    private val file = ByteArray(300_000) { (it % 251).toByte() }

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.shutdown()

    private fun request(): Request.Builder = Request.Builder().url(server.url("/file"))

    @Test
    fun `an upload sends the whole file and ends its progress at its size`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(201).setBody("made"))
        val progress = mutableListOf<Long>()
        val body = StreamingBody("text/plain", file.size.toLong(), { ByteArrayInputStream(file) }) { progress += it }

        val result = client.send(request().put(body).build())

        assertEquals(201, result.code)
        assertEquals("made", result.bodyText)
        val sent = server.takeRequest()
        assertArrayEquals(file, sent.body.readByteArray())
        assertEquals("text/plain", sent.getHeader("Content-Type"))
        assertEquals(file.size.toString(), sent.getHeader("Content-Length"))
        assertEquals(file.size.toLong(), progress.last())
        assertEquals(progress.sorted(), progress)
    }

    @Test
    fun `a file which can't be opened is an error`() = runBlocking {
        val body = StreamingBody(null, -1L, { null }) { }
        val response = reachingHost("no address") { client.send(request().put(body).build()) }
        assertEquals("Failed to open input stream for upload.", (response as ApiResponse.Error).error.message)
    }

    @Test
    fun `a download writes the whole file and tells its size`() = runBlocking {
        server.enqueue(MockResponse().setBody(Buffer().write(file)))
        val output = ByteArrayOutputStream()
        var last: Pair<Long, Long?>? = null

        val download = client.download(request().build(), output) { read, total -> last = read to total }

        assertArrayEquals(file, output.toByteArray())
        assertEquals(ApiResponse.Success(file.size.toLong()), download.toApiResponse())
        assertEquals(file.size.toLong() to file.size.toLong(), last)
    }

    @Test
    fun `a refused download writes nothing`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("not here"))
        val output = ByteArrayOutputStream()

        val download = client.download(request().build(), output) { _, _ -> }

        assertEquals(0, output.size())
        assertEquals("download_failed_status_404", (download.toApiResponse() as ApiResponse.Error).error.code)
    }

    @Test
    fun `cancelling drops a request which is waiting for its answer`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val job = launch(Dispatchers.Default) {
            try {
                client.execute(request().build()) { it.code }
            } catch (_: IOException) {
                // The dropped connection
            }
        }
        server.takeRequest(5, TimeUnit.SECONDS)
        job.cancel()
        // Without dropping the connection this would wait forever: reading has no time limit
        withTimeout(5_000) { job.join() }
        assertTrue(job.isCancelled)
    }

    @Test
    fun `a host out of reach and an address which can't be made are errors`() = runBlocking {
        val failed = reachingHost<HttpResult>("no address") { throw IOException("gone") }
        assertEquals(ApiResponse.Error(ProviderError(ErrorCodes.NETWORK_ERROR, "gone")), failed)
        val unresolved = reachingHost<HttpResult>("no address") { null }
        assertEquals(ApiResponse.Error(ProviderError("bad_endpoint", "no address")), unresolved)
    }

    @Test
    fun `a path gives every folder on the way to it`() {
        assertEquals(emptyList<StorageNode>(), pathBreadcrumb(""))
        assertEquals(listOf("a" to "a", "b" to "a/b", "c" to "a/b/c"), pathBreadcrumb("a/b/c").map { it.name to it.ref.path })
    }
}
