package tools.senko.materialdrain.filesystem

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.StorageProvider

/**
 * Looks through [root] and every folder under it, level by level, so what's closest to it comes first. [list] gives
 * what's in a folder, null when it can't be opened; how many are listed at once is up to it. [onListed] is told of each
 * folder as it comes, one at a time, with null for one that couldn't be opened.
 *
 * No folder is asked for any more once [enough] says so. [list] should check it too when its turn comes, and give null:
 * a whole level waits for it at once.
 *
 * @return whether that was all there is: false when [enough] stopped it
 */
internal suspend fun crawlFolders(
    root: String,
    list: suspend (folder: String) -> List<StorageNode>?,
    enough: () -> Boolean = { false },
    onListed: (folder: String, children: List<StorageNode>?) -> Unit
): Boolean {
    val lock = Mutex()
    // A folder reachable twice (a link back up the tree) is only listed once
    val visited = hashSetOf(root)
    var level = listOf(root)
    while (level.isNotEmpty()) {
        if (enough()) return false
        val next = ArrayList<String>()
        var cut = false
        coroutineScope {
            level.forEach { folder ->
                launch {
                    val children = if (enough()) null else list(folder)
                    lock.withLock {
                        if (children == null && enough()) {
                            cut = true
                            return@withLock
                        }
                        children?.forEach { child -> if (child.isDirectory && visited.add(child.ref.path)) next += child.ref.path }
                        onListed(folder, children)
                    }
                }
            }
        }
        if (cut) return false
        level = next
    }
    return true
}

/**
 * The top of a Filesystem tab of [provider]: the provider's own root (Pixeldrain's "me" bucket, a config's browse_root)
 * and, under it, the tab's own when it has one ([tabRoot], see ScreenConfig.rootFolder).
 */
internal fun tabRootPath(provider: StorageProvider, tabRoot: String): String {
    if (tabRoot.isEmpty()) return provider.rootPath
    val base = provider.rootPath.trim('/')
    return if (base.isEmpty()) tabRoot else "$base/$tabRoot"
}
