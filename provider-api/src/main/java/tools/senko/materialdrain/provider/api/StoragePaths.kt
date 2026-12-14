package tools.senko.materialdrain.provider.api

/** Folders before files, each by name: how a host's listing is ordered before the app sorts it. */
val foldersFirstByName: Comparator<StorageNode> = compareBy<StorageNode> { !it.isDirectory }.thenBy { it.name.lowercase() }

/** The folders on the way to [path] ("a/b" gives "a" and "a/b"), for a host which doesn't list them itself. */
fun pathBreadcrumb(path: String): List<StorageNode> {
    if (path.isEmpty()) return emptyList()
    var built = ""
    return path.split('/').map { segment ->
        built = if (built.isEmpty()) segment else "$built/$segment"
        StorageNode(ref = StorageRef(path = built), name = segment, isDirectory = true)
    }
}
