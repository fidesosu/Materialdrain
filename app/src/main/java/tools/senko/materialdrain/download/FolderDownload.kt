package tools.senko.materialdrain.download

import kotlinx.coroutines.ensureActive
import tools.senko.materialdrain.provider.api.BrowseOps
import kotlin.coroutines.coroutineContext
import tools.senko.materialdrain.provider.api.ApiResponse
import tools.senko.materialdrain.provider.api.StorageNode

/** A file found in a downloaded folder, and the folder it goes into, from the downloaded one down ("Photos/2026"). */
internal class TreeFile(val node: StorageNode, val folder: String) {
    val path: String get() = if (folder.isEmpty()) node.name else "$folder/${node.name}"
}

/** What looking through downloaded folders found: their files, their empty folders, and how many couldn't be listed. */
internal class FolderTree(val files: List<TreeFile>, val emptyFolders: List<String>, val failedFolders: Int)

/**
 * Lists the folders among [items] and every folder in them, one after another. A file of [items] goes at the top; a
 * folder's files go under its name, and under their own folders' names below it.
 */
internal suspend fun walkFolders(browse: BrowseOps, items: List<StorageNode>): FolderTree {
    val files = ArrayList<TreeFile>()
    val emptyFolders = ArrayList<String>()
    var failed = 0
    // A folder reachable twice (a link back up the tree) is only listed once
    val visited = HashSet<String>()
    // Each folder still to be listed, with where it goes
    val pending = ArrayDeque<Pair<StorageNode, String>>()
    items.forEach { if (it.isDirectory) pending += it to it.name else files += TreeFile(it, "") }
    while (pending.isNotEmpty()) {
        coroutineContext.ensureActive()
        val (folder, at) = pending.removeFirst()
        if (!visited.add(folder.ref.path)) continue
        when (val response = browse.list(folder.ref.path)) {
            is ApiResponse.Success -> {
                val children = response.data.children
                if (children.isEmpty()) emptyFolders += at
                children.forEach { child ->
                    if (child.isDirectory) pending += child to "$at/${child.name}" else files += TreeFile(child, at)
                }
            }
            is ApiResponse.Error -> failed++
        }
    }
    return FolderTree(files, emptyFolders, failed)
}
