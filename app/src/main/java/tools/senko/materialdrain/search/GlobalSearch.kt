package tools.senko.materialdrain.search

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tools.senko.materialdrain.Screen
import tools.senko.materialdrain.Tab
import tools.senko.materialdrain.filesystem.crawlFolders
import tools.senko.materialdrain.filesystem.tabRootPath
import tools.senko.materialdrain.provider.api.ApiResponse
import tools.senko.materialdrain.provider.api.ErrorCodes
import tools.senko.materialdrain.provider.api.FileList
import tools.senko.materialdrain.provider.api.ProviderLog
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageProvider
import tools.senko.materialdrain.provider.api.StorageRef

/** A host to look through: its [tabs], which are all that's searched of it. */
class SearchSource(val hostId: String, val hostName: String, val provider: StorageProvider, val tabs: List<Tab>)

/** The hosts there are to look through, see AppSearchHosts. */
interface SearchHosts {
    /** The host the app is on, whose matches come first. */
    val activeId: String

    /** Every host, the active one first. One whose files another one of them has too (the same account) is left out. */
    fun ids(): List<String>

    /** Host [id], or null when there's nothing to look through: no tabs with files, or not signed in. */
    fun source(id: String): SearchSource?

    /** Whether [id] answers, as far as that's known: one that doesn't isn't waited for. */
    fun answers(id: String): Boolean

    /** Whether [node] is hidden in the app's lists, and so in the search. */
    fun isHidden(node: StorageNode): Boolean
}

/** How much a search everywhere does at most, so a huge host can't take up the device, the network or the host itself. */
data class SearchLimits(
    /** Requests at once to the active host, and to each of the others. */
    val activeRequests: Int = 4,
    val otherRequests: Int = 2,
    /** How many of the other hosts are looked through at once. */
    val otherHosts: Int = 3,
    /** Folders listed, and things kept, of one host; the ones closest to its top come first. */
    val foldersPerHost: Int = 5_000,
    val entriesPerHost: Int = 50_000,
    /** Things kept of all hosts together. */
    val entriesInAll: Int = 100_000,
    /** A request that takes longer counts as no answer. */
    val requestTimeoutMillis: Long = 20_000,
    /** This many requests without an answer in a row, and the host is given up on. */
    val failuresInRow: Int = 3,
    /** How long what was found is kept after the search was closed, for opening it again. */
    val keptMillis: Long = 5 * 60_000L,
    /** How often what's found is handed on while looking. */
    val publishMillis: Long = 400
)

/** What a search everywhere has come across so far. */
data class GlobalSearchState(
    val hits: List<SearchHit> = emptyList(),
    val searching: Boolean = false,
    val foldersScanned: Int = 0,
    val foldersFailed: Int = 0,
    /** Hosts that couldn't be looked through: they don't answer, or no longer do. */
    val hostsFailed: Int = 0,
    /** There was more than the [SearchLimits] allow. */
    val limited: Boolean = false
)

/**
 * The search everywhere (Settings, Global Search): looks through every tab of the active host, or of every host, and
 * collects what's there for the search to match names in. A host is asked for one folder at a time, so this takes a
 * while on a big one; what's found is handed on as it comes ([state]).
 *
 * It only works while the search is open ([start] to [stop]), and within [SearchLimits]. Nothing of it is written to
 * disk. What was found is kept in memory for a few minutes, so the search opened again has it at once, and one that was
 * closed halfway goes on from where it was.
 */
class GlobalSearch(
    private val scope: CoroutineScope,
    private val hosts: SearchHosts,
    private val limits: SearchLimits = SearchLimits(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    // Everything below is only touched on this one, so nothing needs a lock; only the requests themselves run elsewhere
    private val confined: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
) {
    private val _state = MutableStateFlow(GlobalSearchState())
    val state: StateFlow<GlobalSearchState> = _state.asStateFlow()

    /** What's known of one host. */
    private class HostIndex(val source: SearchSource) {
        val hits = ArrayList<SearchHit>()
        // The host's answers so far, so going on after the search was closed halfway doesn't ask again
        var files: List<StorageNode>? = null
        var lists: List<FileList>? = null
        val listFiles = HashMap<String, List<StorageNode>>()
        // The requests fill this one, on their own threads
        val folders = ConcurrentHashMap<String, List<StorageNode>>()

        var foldersScanned = 0
        var foldersFailed = 0
        var limited = false
        var failures = 0
        var gaveUp = false
        var done = false
        var job: Job? = null

        fun startOver() {
            hits.clear()
            foldersScanned = 0
            foldersFailed = 0
            limited = false
            failures = 0
        }
    }

    private class Request(val allHosts: Boolean, var others: Boolean = false)

    private val indexes = LinkedHashMap<String, HostIndex>()
    private var request: Request? = null
    private var publisher: Job? = null
    private var expiry: Job? = null
    private val changed = Channel<Unit>(Channel.CONFLATED)
    // What changed while the search is open: dropped once it's closed, rather than starting over under the user's hands
    private val stale = HashSet<String>()
    private val otherHosts = Semaphore(limits.otherHosts)

    /**
     * Looks through the active host, or with [allHosts] every one. The others are only asked once something is [typed], so
     * opening the search alone doesn't bother them; called again with it, they join in.
     */
    fun start(allHosts: Boolean, typed: Boolean) {
        scope.launch(confined) {
            expiry?.cancel()
            val now = request?.takeIf { it.allHosts == allHosts } ?: Request(allHosts).also { request = it }
            if (typed) now.others = true
            if (publisher?.isActive != true) {
                publisher = scope.launch(confined) {
                    for (signal in changed) {
                        publish()
                        delay(limits.publishMillis)
                    }
                }
            }
            val active = hosts.activeId
            lookThrough(active, isActive = true)
            if (now.allHosts && now.others) hosts.ids().forEach { if (it != active) lookThrough(it, isActive = false) }
            publish()
        }
    }

    /** Stops looking; what was found is kept for a while. */
    fun stop() {
        scope.launch(confined) {
            request = null
            publisher?.cancel()
            publisher = null
            indexes.values.forEach { it.job?.cancel() }
            stale.forEach { indexes.remove(it) }
            stale.clear()
            // A host that didn't answer gets another chance the next time
            indexes.values.removeAll { it.gaveUp }
            _state.value = _state.value.copy(searching = false)
            expiry?.cancel()
            expiry = scope.launch(confined) {
                delay(limits.keptMillis)
                clear()
            }
        }
    }

    /** Something on [hostId] changed, or with null anything may have: it's looked through anew the next time. */
    fun forget(hostId: String? = null) {
        scope.launch(confined) {
            val ids = if (hostId == null) indexes.keys.toList() else listOf(hostId)
            if (request != null) stale += ids else ids.forEach { indexes.remove(it) }
        }
    }

    /** Lets go of everything kept, unless the search is open: Android needs the memory. */
    fun trim() {
        scope.launch(confined) { if (request == null) clear() }
    }

    private fun clear() {
        indexes.clear()
        _state.value = GlobalSearchState()
    }

    private fun lookThrough(id: String, isActive: Boolean) {
        val index = indexes[id] ?: HostIndex(hosts.source(id) ?: return).also { indexes[id] = it }
        if (index.done || index.gaveUp || index.job?.isActive == true) return
        index.startOver()
        // Not the active one: that's the host the app is showing, whatever the last check said
        if (!isActive && !hosts.answers(id)) {
            index.gaveUp = true
            return
        }
        index.job = scope.launch(confined) {
            if (isActive) collect(index, limits.activeRequests)
            else otherHosts.withPermit { collect(index, limits.otherRequests) }
            index.done = !index.gaveUp
            // All of it is in the hits now
            index.folders.clear()
            index.listFiles.clear()
            index.job = null
            changed.trySend(Unit)
        }
    }

    private suspend fun collect(index: HostIndex, requests: Int) = coroutineScope {
        val source = index.source
        val permits = Semaphore(requests)
        fun enough() = index.gaveUp || index.limited || index.foldersScanned + index.foldersFailed >= limits.foldersPerHost

        /** One request to the host: null when it fails, or when there's been [enough]. */
        suspend fun <T> ask(call: suspend () -> ApiResponse<T>): T? = permits.withPermit {
            if (enough()) return@withPermit null
            val response = withContext(io) {
                try {
                    withTimeoutOrNull(limits.requestTimeoutMillis) { call() }
                } catch (_: CancellationException) {
                    // The search was closed; or else only the request was cut off
                    currentCoroutineContext().ensureActive()
                    null
                } catch (e: Exception) {
                    ProviderLog.e("Search", "a request to '${source.hostName}' failed: ${e.message}", e)
                    null
                }
            }
            if (response is ApiResponse.Success) {
                index.failures = 0
                return@withPermit response.data
            }
            // A folder that may not be opened is an answer too: only a host that doesn't answer is given up on
            val answered = response is ApiResponse.Error && !ErrorCodes.isNetworkError(response.error.code)
            index.failures = if (answered) 0 else index.failures + 1
            if (index.failures >= limits.failuresInRow) index.gaveUp = true
            null
        }

        val filesystemTabs = source.tabs.filter { it.screen == Screen.Filesystem }
        launch { collectFilesAndLists(index, nothingElse = filesystemTabs.isEmpty()) { call -> ask(call) } }

        val browse = source.provider.browse ?: return@coroutineScope
        roots(source, filesystemTabs).forEach { (root, tab) ->
            launch {
                val place = HitPlace(source.hostId, source.hostName, tab, root = root)
                val all = crawlFolders(
                    root = root,
                    list = { folder -> index.folders[folder] ?: ask { browse.list(folder) }?.children?.also { index.folders[folder] = it } },
                    enough = ::enough,
                    onListed = { folder, children ->
                        if (children == null) index.foldersFailed++ else index.foldersScanned++
                        // Not even its top, on a host with nothing else: it couldn't be looked through at all
                        if (children == null && folder == root && source.tabs.size == 1) index.gaveUp = true
                        add(index, children.orEmpty(), place)
                    }
                )
                if (!all && !index.gaveUp) index.limited = true
            }
        }
    }

    /** A request to a host, see [collect]. */
    private fun interface Ask {
        suspend fun ask(call: suspend () -> ApiResponse<Any>): Any?
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> Ask.of(call: suspend () -> ApiResponse<T>): T? = ask(call) as T?

    /**
     * The files of the Files tab, then the lists and what's in them. A file is there once: in the Files tab when it has it,
     * else in the first list with it. [nothingElse]: the host has no folders either, so without these it has failed.
     */
    private suspend fun collectFilesAndLists(index: HostIndex, nothingElse: Boolean, request: Ask) {
        val source = index.source
        val known = HashSet<String>()
        var answered = false
        val filesTab = source.tabs.firstOrNull { it.screen == Screen.Files }
        val fileOps = source.provider.fileList
        if (filesTab != null && fileOps != null) {
            val files = index.files ?: request.of { fileOps.list() }?.children?.also { index.files = it }
            if (files != null) {
                answered = true
                files.mapNotNullTo(known) { it.ref.id }
                add(index, files, HitPlace(source.hostId, source.hostName, filesTab))
            }
        }
        val listsTab = source.tabs.firstOrNull { it.screen == Screen.Lists }
        val listOps = source.provider.lists
        if (listsTab != null && listOps != null) {
            val lists = index.lists ?: request.of { listOps.lists() }?.also { index.lists = it }
            if (lists != null) answered = true
            val places = lists.orEmpty().map { list -> HitPlace(source.hostId, source.hostName, listsTab, list) to list }
            places.forEach { (place, list) ->
                add(index, listOf(StorageNode(ref = StorageRef(id = list.id), name = list.title, isDirectory = true)), place)
            }
            coroutineScope {
                places.filter { (_, list) -> list.fileCount != 0 }.forEach { (place, list) ->
                    launch {
                        val files = index.listFiles[list.id] ?: request.of { listOps.listContents(list.id) }?.files?.also { index.listFiles[list.id] = it }
                        add(index, files.orEmpty().filter { file -> file.ref.id?.let(known::add) ?: true }, place)
                    }
                }
            }
        }
        if (nothingElse && !answered) index.gaveUp = true
    }

    /**
     * The folders the Filesystem [tabs] of [source] start at, each with its tab; one inside another's is left out, as it's
     * looked through with that one.
     */
    private fun roots(source: SearchSource, tabs: List<Tab>): List<Pair<String, Tab>> {
        val all = tabs
            .map { tab -> tabRootPath(source.provider, tab.config?.rootFolder.orEmpty()).trim('/') to tab }
            .distinctBy { it.first }
        return all.filter { (root, _) -> all.none { (other, _) -> other != root && (other.isEmpty() || root.startsWith("$other/")) } }
    }

    private fun add(index: HostIndex, nodes: List<StorageNode>, place: HitPlace) {
        val room = minOf(limits.entriesPerHost - index.hits.size, limits.entriesInAll - indexes.values.sumOf { it.hits.size }).coerceAtLeast(0)
        val shown = nodes.filterNot(hosts::isHidden)
        shown.take(room).mapTo(index.hits) { SearchHit(it, place) }
        if (shown.size > room) index.limited = true
        changed.trySend(Unit)
    }

    private fun publish() {
        val now = request ?: return
        val active = hosts.activeId
        val shown = listOfNotNull(indexes[active]) + if (now.allHosts) indexes.filterKeys { it != active }.values else emptyList()
        _state.value = GlobalSearchState(
            hits = ArrayList<SearchHit>(shown.sumOf { it.hits.size }).apply { shown.forEach { addAll(it.hits) } },
            searching = shown.any { it.job?.isActive == true },
            foldersScanned = shown.sumOf { it.foldersScanned },
            foldersFailed = shown.sumOf { it.foldersFailed },
            hostsFailed = shown.count { it.gaveUp },
            limited = shown.any { it.limited }
        )
    }
}
