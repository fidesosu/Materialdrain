package tools.senko.materialdrain.search

import tools.senko.materialdrain.Tab
import tools.senko.materialdrain.files.key
import tools.senko.materialdrain.provider.api.FileList
import tools.senko.materialdrain.provider.api.StorageNode

/**
 * Where a match of a search everywhere is: the host, the tab of it, and the [list] it's in (or is), for one of the Lists
 * tab. [root] is the folder a Filesystem tab starts at. Shared by everything found there.
 */
class HitPlace(val hostId: String, val hostName: String, val tab: Tab, val list: FileList? = null, val root: String = "")

/**
 * One thing a search can find: a file or a folder (or a list, as a folder). [place] is null when it's on the page the
 * search was opened on, as with a search of only that page.
 */
class SearchHit(val node: StorageNode, val place: HitPlace? = null) {
    /** Tells it apart from every other match, also from one with the same path on another host or in another tab. */
    val key: String
        get() = if (place == null) node.key else "${place.hostId}\n${place.tab.id}\n${place.list?.id.orEmpty()}\n${node.key}"
}

/**
 * What a search looks for matches in: [size] things, and the ones of them whose name has the text in it ([find], off the
 * main thread), so only those are made into hits. Another one means there's something else to look in.
 */
class SearchCandidates(val size: Int, val find: (text: String) -> List<SearchHit>) {
    companion object {
        /** The files and folders of the page the search was opened on. */
        fun of(nodes: List<StorageNode>) = SearchCandidates(nodes.size) { text ->
            nodes.filter { it.name.contains(text, ignoreCase = true) }.map { SearchHit(it) }
        }

        /** What a search everywhere has come across so far. */
        fun ofHits(hits: List<SearchHit>) = SearchCandidates(hits.size) { text ->
            hits.filter { it.node.name.contains(text, ignoreCase = true) }
        }
    }
}
