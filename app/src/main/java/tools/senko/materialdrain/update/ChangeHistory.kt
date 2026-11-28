package tools.senko.materialdrain.update

/** Which builds the full update sheet groups its changes by (its chips). */
enum class ChangeFilter {
    /** Every build: a header for each stable release, and one for each dev build in it */
    ALL,

    /** The stable releases only: each release's changes under it, those no release has yet under "next release" */
    STABLE,

    /** The dev builds only */
    DEV
}

/** What a header of the full update sheet stands for. */
enum class HeaderKind { STABLE, DEV }

/** A row of the full update sheet's list (see [historyRows]). */
sealed interface HistoryRow {
    val key: String

    /**
     * The start of a build's changes: [name] is the build ("1.6.1-dev.5", "1.6.0"), null for the release still to come.
     * [newer]: it has changes the installed build doesn't, so it's newer than the installed build.
     */
    data class Header(val name: String?, val kind: HeaderKind, val newer: Boolean) : HistoryRow {
        override val key: String get() = "header:$kind:$name"
    }

    data class Change(val change: UpdateChange, val newer: Boolean) : HistoryRow {
        override val key: String get() = "change:${change.time}:${change.text.hashCode()}"
    }

    /** Where the installed build is: the changes above it are those it doesn't have. */
    data class Installed(val versionName: String) : HistoryRow {
        override val key: String get() = "installed"
    }
}

/**
 * The full update sheet's list: [changes] (newest first) under a header for each build they came in, as [filter] groups
 * them, with the place of the [installed] build marked between the changes it doesn't have and those it has. Changes
 * which don't say their build (a release's description from before they did) get no headers.
 */
fun historyRows(changes: List<UpdateChange>, installed: InstalledBuild, filter: ChangeFilter): List<HistoryRow> {
    val shown = when (filter) {
        ChangeFilter.DEV -> changes.filter { it.version?.contains("-dev.") == true }
        else -> changes
    }
    // Whether a group (by its key) has a change the installed build doesn't
    fun newerOf(key: (UpdateChange) -> String?) = shown.groupBy(key).mapValues { (_, group) -> group.any { it.time > installed.commitTime } }
    val releaseNewer = newerOf { it.release }
    val versionNewer = newerOf { it.version }
    val rows = ArrayList<HistoryRow>()
    var lastRelease: String? = null
    var lastVersion: String? = null
    var first = true
    var markedInstalled = false
    for (change in shown) {
        val newer = change.time > installed.commitTime
        if (!newer && !markedInstalled) {
            rows += HistoryRow.Installed(installed.versionName)
            markedInstalled = true
        }
        if (change.version != null) {
            val releaseStarts = first || change.release != lastRelease
            if (filter == ChangeFilter.STABLE || filter == ChangeFilter.ALL) {
                // In All, the builds of the release to come are only dev builds: no header of their own for it
                if (releaseStarts && (filter == ChangeFilter.STABLE || change.release != null)) {
                    rows += HistoryRow.Header(change.release, HeaderKind.STABLE, releaseNewer[change.release] == true)
                }
            }
            val isDevBuild = "-dev." in change.version
            if (filter != ChangeFilter.STABLE && isDevBuild && (first || change.version != lastVersion)) {
                rows += HistoryRow.Header(change.version, HeaderKind.DEV, versionNewer[change.version] == true)
            }
        }
        rows += HistoryRow.Change(change, newer)
        lastRelease = change.release
        lastVersion = change.version
        first = false
    }
    if (!markedInstalled) rows += HistoryRow.Installed(installed.versionName)
    return rows
}
