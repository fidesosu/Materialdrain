package tools.senko.materialdrain.search

import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tools.senko.materialdrain.Screen
import tools.senko.materialdrain.Tab
import tools.senko.materialdrain.provider.api.AccountOps
import tools.senko.materialdrain.provider.api.ApiResponse
import tools.senko.materialdrain.provider.api.BrowseOps
import tools.senko.materialdrain.provider.api.ErrorCodes
import tools.senko.materialdrain.provider.api.FileList
import tools.senko.materialdrain.provider.api.FileListDetail
import tools.senko.materialdrain.provider.api.FileListOps
import tools.senko.materialdrain.provider.api.FileStoreOps
import tools.senko.materialdrain.provider.api.HostScreen
import tools.senko.materialdrain.provider.api.ListOps
import tools.senko.materialdrain.provider.api.ProviderCapability
import tools.senko.materialdrain.provider.api.ProviderError
import tools.senko.materialdrain.provider.api.ProviderKind
import tools.senko.materialdrain.provider.api.ProviderValidationResult
import tools.senko.materialdrain.provider.api.ScreenConfig
import tools.senko.materialdrain.provider.api.StorageListing
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageProvider
import tools.senko.materialdrain.provider.api.StorageRef

/** What a search everywhere finds, and that it stays within its limits, see GlobalSearch. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class GlobalSearchTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() = scope.cancel()

    private fun error(code: String) = ApiResponse.Error(ProviderError(code, code))

    /** [folders] by path; [files] by id; [lists] with the ids of their files. */
    private inner class FakeHost(
        override val id: String,
        private val folders: Map<String, List<StorageNode>>? = null,
        private val files: List<String>? = null,
        private val listed: Map<String, List<String>>? = null,
        private val brokenWith: String? = null,
        private val hangs: Boolean = false
    ) : StorageProvider {
        val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
        private val running = AtomicInteger()
        val mostAtOnce = AtomicInteger()
        /** Requests wait for it, when there's one. */
        @Volatile var gate: CompletableDeferred<Unit>? = null

        private suspend fun <T> answer(request: String, data: () -> T?): ApiResponse<T> {
            asked += request
            mostAtOnce.accumulateAndGet(running.incrementAndGet(), ::maxOf)
            try {
                delay(2)
                gate?.await()
                if (hangs) delay(60_000)
                if (brokenWith != null) return error(brokenWith)
                return data()?.let { ApiResponse.Success(it) } ?: error(ErrorCodes.FORBIDDEN)
            } finally {
                running.decrementAndGet()
            }
        }

        private fun fileOf(id: String) = StorageNode(StorageRef(id = id), "$id.txt", isDirectory = false)

        override val displayName = id
        override val kind = ProviderKind.entries.first()
        override val capabilities = emptySet<ProviderCapability>()
        override val fileStore: FileStoreOps? = null
        override val account: AccountOps? = null
        override val fileList: FileListOps? = files?.let { ids ->
            object : FileListOps {
                override suspend fun list() = answer("files") { StorageListing(emptyList(), ids.map(::fileOf)) }
            }
        }
        override val lists: ListOps? = listed?.let { all ->
            object : ListOps {
                override suspend fun lists() = answer("lists") { all.map { (id, files) -> FileList(id, id, files.size, true) } }
                override suspend fun listContents(id: String) =
                    answer("list $id") { FileListDetail(id, id, true, all.getValue(id).map(::fileOf)) }
                override suspend fun create(title: String, fileIds: List<String>) = throw UnsupportedOperationException()
                override suspend fun update(id: String, title: String, fileIds: List<String>) = throw UnsupportedOperationException()
                override suspend fun delete(id: String) = throw UnsupportedOperationException()
            }
        }
        override val browse: BrowseOps? = folders?.let { all ->
            object : BrowseOps {
                override suspend fun list(path: String) = answer("folder $path") { all[path]?.let { StorageListing(emptyList(), it) } }
                override suspend fun upload(
                    path: String, fileUri: android.net.Uri, context: android.content.Context, makeParents: Boolean,
                    onProgress: (Long, Long?) -> Unit
                ) = throw UnsupportedOperationException()
                override suspend fun download(path: String, outputStream: java.io.OutputStream, onProgress: (Long, Long?) -> Unit) =
                    throw UnsupportedOperationException()
                override suspend fun createDirectory(path: String, makeParents: Boolean) = throw UnsupportedOperationException()
                override suspend fun rename(path: String, targetPath: String, makeParents: Boolean) = throw UnsupportedOperationException()
                override suspend fun delete(path: String, recursive: Boolean) = throw UnsupportedOperationException()
            }
        }

        override fun shareUrl(node: StorageNode): String? = null
        override fun thumbnailUrl(node: StorageNode): String? = null
        override fun rawContentUrl(node: StorageNode, attachment: Boolean): String? = null
        override suspend fun validate(): ProviderValidationResult = throw UnsupportedOperationException()

        val usualTabs = listOfNotNull(
            files?.let { Tab(Screen.Files) }, listed?.let { Tab(Screen.Lists) }, folders?.let { Tab(Screen.Filesystem) }
        )
    }

    private fun folder(path: String) = StorageNode(StorageRef(path), path.substringAfterLast('/'), isDirectory = true)
    private fun file(path: String) = StorageNode(StorageRef(path), path.substringAfterLast('/'), isDirectory = false)

    private class FakeHosts(
        val all: List<FakeHost>,
        val tabs: Map<String, List<Tab>> = emptyMap(),
        val unreachable: Set<String> = emptySet()
    ) : SearchHosts {
        override var activeId = all.first().id
        override fun ids() = all.map { it.id }
        override fun source(id: String) = all.first { it.id == id }.let { SearchSource(id, id, it, tabs[id] ?: it.usualTabs) }
        override fun answers(id: String) = id !in unreachable
        override fun isHidden(node: StorageNode) = node.name == "hidden"
    }

    private val quick = SearchLimits(publishMillis = 5, requestTimeoutMillis = 5_000)

    private fun search(hosts: SearchHosts, limits: SearchLimits = quick) = GlobalSearch(scope, hosts, limits)

    /** Waits until everything there's to look through has been. */
    private suspend fun GlobalSearch.finished(until: (GlobalSearchState) -> Boolean = { true }): GlobalSearchState =
        withTimeout(20_000) { state.first { !it.searching && (it.hits.isNotEmpty() || it.hostsFailed > 0) && until(it) } }

    private fun GlobalSearchState.names() = hits.map { it.node.name }.sorted()

    private val small = mapOf(
        "" to listOf(folder("a"), file("top.txt"), file("hidden")),
        "a" to listOf(folder("a/b"), file("a/one.txt")),
        "a/b" to listOf(file("a/b/two.txt"))
    )

    @Test
    fun findsEveryPageAndAFileOnce() = runBlocking {
        val host = FakeHost("h", small, files = listOf("f1", "f2"), listed = mapOf("l1" to listOf("f1", "x"), "l2" to listOf("x", "y")))
        val state = search(FakeHosts(listOf(host))).also { it.start(allHosts = false, typed = false) }.finished()
        assertEquals(listOf("a", "b", "f1.txt", "f2.txt", "l1", "l2", "one.txt", "top.txt", "two.txt", "x.txt", "y.txt"), state.names())
        assertEquals(state.hits.size, state.hits.map { it.key }.toSet().size)
        assertEquals(3, state.foldersScanned)
        assertFalse(state.limited)
    }

    @Test
    fun overlappingTabsAreLookedThroughOnce() = runBlocking {
        val host = FakeHost("h", small)
        val tabs = listOf(
            Tab(Screen.Filesystem, ScreenConfig(HostScreen.FILESYSTEM, id = "inner", root = "a")),
            Tab(Screen.Filesystem, ScreenConfig(HostScreen.FILESYSTEM, id = "whole"))
        )
        val state = search(FakeHosts(listOf(host), mapOf("h" to tabs))).also { it.start(false, false) }.finished()
        assertEquals(listOf("a", "b", "one.txt", "top.txt", "two.txt"), state.names())
        assertEquals(3, host.asked.size)
        assertTrue(state.hits.all { it.place!!.tab.id == "whole" })
    }

    @Test
    fun aLinkBackUpIsNotFollowedForever() = runBlocking {
        val host = FakeHost("h", mapOf("" to listOf(folder("a")), "a" to listOf(folder("a"), folder(""))))
        search(FakeHosts(listOf(host))).also { it.start(false, false) }.finished()
        assertEquals(2, host.asked.size)
    }

    /** One wide level: its folders all wait their turn at once, and must still not go past the limit. */
    @Test
    fun stopsAtTheLimitOfFolders() = runBlocking {
        val wide = (1..500).map { folder("d$it") }
        val host = FakeHost("h", mapOf("" to wide) + wide.associate { it.ref.path to listOf(file("${it.ref.path}/f")) })
        val state = search(FakeHosts(listOf(host)), quick.copy(foldersPerHost = 20)).also { it.start(false, false) }.finished()
        assertTrue(state.limited)
        assertTrue("${host.asked.size} folders asked for", host.asked.size in 20..24)
        assertEquals(0, state.foldersFailed)
        assertTrue(host.mostAtOnce.get() <= 4)
    }

    @Test
    fun stopsAtTheLimitOfEntries() = runBlocking {
        val host = FakeHost("h", mapOf("" to (1..100).map { file("f$it") }))
        val other = FakeHost("o", mapOf("" to (1..100).map { file("f$it") }))
        val limits = quick.copy(entriesPerHost = 80, entriesInAll = 120)
        val state = search(FakeHosts(listOf(host, other)), limits).also { it.start(allHosts = true, typed = true) }.finished { it.hits.size > 80 }
        assertTrue(state.limited)
        assertEquals(120, state.hits.size)
    }

    @Test
    fun otherHostsWaitForSomethingTyped() = runBlocking {
        val host = FakeHost("h", small)
        val other = FakeHost("o", small)
        val search = search(FakeHosts(listOf(host, other)))
        search.start(allHosts = true, typed = false)
        search.finished()
        assertEquals(0, other.asked.size)
        search.start(allHosts = true, typed = true)
        val state = search.finished { it.hits.size > 5 }
        assertEquals(10, state.hits.size)
        // The same paths on both
        assertEquals(10, state.hits.map { it.key }.toSet().size)
        assertEquals("the active host isn't asked again", 3, host.asked.size)
        assertTrue(other.mostAtOnce.get() <= 2)
    }

    @Test
    fun aHostThatDoesNotAnswerIsGivenUpOn() = runBlocking {
        val host = FakeHost("h", small)
        val wide = (1..50).map { folder("d$it") }
        val dead = FakeHost("dead", mapOf("" to wide), brokenWith = ErrorCodes.NETWORK_ERROR)
        val hanging = FakeHost("hanging", mapOf("" to wide), hangs = true)
        val known = FakeHost("known", small)
        val search = search(FakeHosts(listOf(host, dead, hanging, known), unreachable = setOf("known")), quick.copy(requestTimeoutMillis = 50))
        search.start(allHosts = true, typed = true)
        val state = search.finished { it.hostsFailed == 3 }
        assertEquals(5, state.hits.size)
        assertEquals("known not to answer", 0, known.asked.size)
    }

    @Test
    fun refusedFoldersAreNoReasonToGiveUp() = runBlocking {
        // Its top can be listed, nothing in it can
        val wide = (1..50).map { folder("d$it") }
        val refusing = FakeHost("h", mapOf("" to wide))
        val state = search(FakeHosts(listOf(refusing))).also { it.start(false, false) }.finished()
        assertEquals(0, state.hostsFailed)
        assertEquals(50, state.foldersFailed)
        assertEquals(51, refusing.asked.size)
    }

    @Test
    fun stopsWhenClosedAndGoesOnAfter() = runBlocking {
        val wide = (1..200).map { folder("d$it") }
        val host = FakeHost("h", mapOf("" to wide) + wide.associate { it.ref.path to listOf(file("${it.ref.path}/f")) })
        val search = search(FakeHosts(listOf(host)))
        search.start(false, false)
        withTimeout(20_000) { search.state.first { it.foldersScanned in 10..150 } }
        search.stop()
        withTimeout(20_000) { search.state.first { !it.searching } }
        delay(50)
        val askedWhenClosed = host.asked.size
        delay(150)
        assertEquals("nothing is asked for once it's closed", askedWhenClosed, host.asked.size)
        assertTrue(askedWhenClosed < 201)
        search.start(false, false)
        val state = search.finished { it.foldersScanned == 201 }
        assertEquals(400, state.hits.size)
        // At most the ones which were cut off are asked for twice
        assertTrue("${host.asked.size} asked for", host.asked.size <= 201 + 4)
    }

    @Test
    fun keptUntilSomethingChanges() = runBlocking {
        val host = FakeHost("h", small)
        val search = search(FakeHosts(listOf(host)))
        search.start(false, false)
        search.finished()
        search.stop()
        search.start(false, false)
        search.finished()
        assertEquals("kept", 3, host.asked.size)
        // While it's open, what's there stays; the next time it's looked up again
        search.forget("h")
        search.stop()
        search.start(false, false)
        withTimeout(20_000) { while (host.asked.size < 6) delay(5) }
        assertEquals(5, search.finished { it.foldersScanned == 3 }.hits.size)
    }

    @Test
    fun letGoOfAfterAWhile() = runBlocking {
        val search = search(FakeHosts(listOf(FakeHost("h", small))), quick.copy(keptMillis = 50))
        search.start(false, false)
        search.finished()
        search.stop()
        withTimeout(20_000) { search.state.first { it.hits.isEmpty() } }
        Unit
    }
}
