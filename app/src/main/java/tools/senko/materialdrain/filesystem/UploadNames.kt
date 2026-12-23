package tools.senko.materialdrain.filesystem

import tools.senko.materialdrain.download.nextDuplicateName

/**
 * The names files called [names] are uploaded with into a folder which holds [existing], in the same order. Two of them
 * with the same name can't both have it: the later ones get the next free one ("photo (1).jpg"), as the second would
 * replace the first. One whose name the folder already has keeps it, and so replaces that file, unless [keepBoth]: then
 * it gets a free one too. [ignoreCase] for hosts to which "Photo.jpg" and "photo.jpg" are the same file.
 */
internal fun uploadNames(names: List<String>, existing: Collection<String>, keepBoth: Boolean, ignoreCase: Boolean = false): List<String> {
    fun same(name: String) = if (ignoreCase) name.lowercase() else name
    val there = existing.mapTo(HashSet(), ::same)
    // A new name isn't one another of the files has, which would then have to make way for it
    val picked = names.mapTo(HashSet(), ::same)
    val used = HashSet<String>()
    return names.map { name ->
        var free = name
        if (same(name) in used || (keepBoth && same(name) in there)) {
            do free = nextDuplicateName(free) while (same(free) in there || same(free) in picked || same(free) in used)
        }
        used += same(free)
        free
    }
}

/** The ones of [names] the folder already has ([existing]), each once. */
internal fun takenNames(names: List<String>, existing: Collection<String>, ignoreCase: Boolean = false): List<String> {
    fun same(name: String) = if (ignoreCase) name.lowercase() else name
    val there = existing.mapTo(HashSet(), ::same)
    return names.filter { same(it) in there }.distinctBy(::same)
}
