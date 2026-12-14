package tools.senko.materialdrain.archive

import android.content.res.Resources
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tools.senko.materialdrain.R
import tools.senko.materialdrain.provider.api.ApiResponse
import tools.senko.materialdrain.provider.api.ArchiveEntry
import tools.senko.materialdrain.provider.api.ArchiveEntryDetails
import tools.senko.materialdrain.provider.api.ErrorCodes
import tools.senko.materialdrain.provider.api.ProviderError
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageProvider
import tools.senko.materialdrain.provider.api.StorageRef
import java.util.concurrent.ConcurrentHashMap
import tools.senko.materialdrain.files.key

/**
 * Everything in [archive], by folder, made once from its listing ([entries]): so each folder of it opens at once. Folders
 * the listing only implies (by a file in them) are there too, and what it doesn't say is a file or a folder is settled
 * here (see [looksLikeFolder]).
 */
class ArchiveIndex(
    private val archive: StorageRef,
    entries: List<ArchiveEntry>,
    isKnownExtension: (String) -> Boolean = ::isKnownFileExtension
) {
    private val folders: Map<String, List<StorageNode>>

    /** How many files it has, and how many bytes they are once unpacked. */
    val fileCount: Int
    val unpackedBytes: Long

    init {
        // What's in each folder by name, as the listing has it; null for a folder only its files tell of
        val found = LinkedHashMap<String, LinkedHashMap<String, ArchiveEntry?>>()
        found[""] = LinkedHashMap()
        for (entry in entries) {
            // "./a" is "a". A name which goes up is never one of the archive's own: nothing of it may end up outside of
            // the folder it's downloaded into
            val names = entry.path.split('/').filter { it.isNotEmpty() && it != "." }
            if (names.isEmpty() || ".." in names) continue
            var folder = ""
            names.forEachIndexed { index, name ->
                val here = found.getOrPut(folder) { LinkedHashMap() }
                if (index == names.lastIndex) here[name] = entry else here.getOrPut(name) { null }
                folder = if (folder.isEmpty()) name else "$folder/$name"
            }
        }
        val isFolder = HashMap<String, Boolean>()
        for ((folder, children) in found) {
            val certain = children.mapValues { (name, entry) ->
                when {
                    // It has something in it, or it says so
                    join(folder, name) in found || entry == null -> true
                    entry.isDirectory != null -> entry.isDirectory
                    (entry.size ?: 0L) > 0L -> false
                    else -> null
                }
            }
            val files = certain.filterValues { it == false }.keys
            val others = certain.filterValues { it == true }.keys
            certain.forEach { (name, known) -> isFolder[join(folder, name)] = known ?: looksLikeFolder(name, files, others, isKnownExtension) }
        }
        val top = ArchivePath(archive, "").path
        var count = 0
        var bytes = 0L
        val listed = HashMap<String, List<StorageNode>>()
        for ((folder, children) in found) {
            listed[folder] = children.map { (name, entry) ->
                val path = join(folder, name)
                if (isFolder.getValue(path)) {
                    StorageNode(ref = StorageRef(path = "$top/$path"), name = name, isDirectory = true)
                } else {
                    count++
                    bytes += entry?.size ?: 0L
                    StorageNode(
                        // Where it is in which archive: files of the same name in two archives aren't the same file
                        ref = StorageRef(path = "$top/$path"),
                        name = name,
                        isDirectory = false,
                        size = entry?.size,
                        richDetails = ArchiveEntryDetails(archive, entry?.path ?: path)
                    )
                }
            }
        }
        // The empty ones, which can be opened too
        isFolder.forEach { (path, folder) -> if (folder && path !in listed) listed[path] = emptyList() }
        folders = listed
        fileCount = count
        unpackedBytes = bytes
    }

    /** What's in the folder [inside] of the archive ("" for its top), or null when it has no such folder. */
    fun children(inside: String): List<StorageNode>? = folders[inside]

    private fun join(folder: String, name: String) = if (folder.isEmpty()) name else "$folder/$name"
}

/** The archives looked inside lately, so going on through one, or searching it, doesn't ask the host again. */
object ArchiveIndexes {
    private val kept = LruCache<String, ArchiveIndex>(8)
    // One at a time for each archive: the details load it while Browse may already be asking for it too
    private val loading = ConcurrentHashMap<String, Mutex>()

    private fun keyOf(hostId: String, archive: StorageRef) = "$hostId\n${ArchivePath(archive, "").path}"

    /** What's in [archive] on [provider]: as it was read before, or read now. */
    suspend fun of(provider: StorageProvider, archive: StorageRef, resources: Resources): ApiResponse<ArchiveIndex> {
        val key = keyOf(provider.id, archive)
        return loading.getOrPut(key) { Mutex() }.withLock {
            kept.get(key)?.let { return@withLock ApiResponse.Success(it) }
            val archives = archivesOf(provider, resources)
                ?: return@withLock ApiResponse.Error(ProviderError(ErrorCodes.NOT_SUPPORTED, resources.getString(R.string.files_this_host_can_t_look)))
            // Off the main thread: an archive can have very many files
            withContext(Dispatchers.IO) {
                when (val response = archives.entries(archive)) {
                    is ApiResponse.Success -> ApiResponse.Success(ArchiveIndex(archive, response.data).also { kept.put(key, it) })
                    is ApiResponse.Error -> ApiResponse.Error(response.error)
                }
            }
        }
    }

    /** Forgets what's in the archives of a host, for after they may have changed: they're read again. */
    fun forget(hostId: String) {
        kept.snapshot().keys.filter { it.startsWith("$hostId\n") }.forEach { kept.remove(it) }
    }
}
