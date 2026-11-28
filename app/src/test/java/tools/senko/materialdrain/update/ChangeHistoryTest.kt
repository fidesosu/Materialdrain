package tools.senko.materialdrain.update

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The full update sheet's list (historyRows): the changes under a header for each build they came in, grouped as the
 * chips choose, with the installed build's place marked.
 */
class ChangeHistoryTest {

    // Newest first: two dev builds after 1.6.0, then two of the dev builds 1.6.0 was made of, then an older release's
    private val changes = listOf(
        UpdateChange(600, "f", "1.6.1-dev.2", null),
        UpdateChange(500, "e", "1.6.1-dev.1", null),
        UpdateChange(400, "d", "1.6.0-dev.2", "1.6.0"),
        UpdateChange(300, "c", "1.6.0-dev.1", "1.6.0"),
        UpdateChange(200, "b", "1.5.1", "1.5.1"),
        UpdateChange(100, "a", "1.5.1", "1.5.1")
    )

    private fun installedAt(time: Long) = InstalledBuild("installed", versionCode = 1, commitTime = time, updatable = true, isDev = true)

    /** The rows as short strings: "H dev 1.6.1-dev.2 newer", "C f", "I". */
    private fun describe(rows: List<HistoryRow>) = rows.map { row ->
        when (row) {
            is HistoryRow.Header -> "H ${row.kind.name.lowercase()} ${row.name}" + if (row.newer) " newer" else ""
            is HistoryRow.Change -> "C ${row.change.text}"
            is HistoryRow.Installed -> "I"
        }
    }

    @Test
    fun allHasAHeaderForEachDevBuildAndEachRelease() {
        assertEquals(
            listOf(
                "H dev 1.6.1-dev.2 newer", "C f",
                "I",
                "H dev 1.6.1-dev.1", "C e",
                "H stable 1.6.0", "H dev 1.6.0-dev.2", "C d",
                "H dev 1.6.0-dev.1", "C c",
                "H stable 1.5.1", "C b", "C a"
            ),
            describe(historyRows(changes, installedAt(500), ChangeFilter.ALL))
        )
    }

    @Test
    fun stableGroupsByReleaseWithTheReleaseToComeFirst() {
        assertEquals(
            listOf(
                "H stable null newer", "C f", "C e",
                "I",
                "H stable 1.6.0", "C d", "C c",
                "H stable 1.5.1", "C b", "C a"
            ),
            describe(historyRows(changes, installedAt(450), ChangeFilter.STABLE))
        )
    }

    @Test
    fun devLeavesOutTheChangesOfReleasesWithoutDevBuilds() {
        assertEquals(
            listOf(
                "H dev 1.6.1-dev.2 newer", "C f",
                "H dev 1.6.1-dev.1 newer", "C e",
                "H dev 1.6.0-dev.2 newer", "C d",
                "I",
                "H dev 1.6.0-dev.1", "C c"
            ),
            describe(historyRows(changes, installedAt(300), ChangeFilter.DEV))
        )
    }

    @Test
    fun theInstalledBuildIsMarkedAfterAllWhenItHasNothing() {
        assertEquals("I", describe(historyRows(changes.take(1), installedAt(0), ChangeFilter.ALL)).last())
    }

    @Test
    fun changesWhichDontSayTheirBuildGetNoHeaders() {
        val old = listOf(UpdateChange(300, "c"), UpdateChange(200, "b"))
        assertEquals(listOf("C c", "I", "C b"), describe(historyRows(old, installedAt(250), ChangeFilter.ALL)))
    }

    @Test
    fun aReleaseDescriptionWithoutVersionsStillReads() {
        val change = Json { ignoreUnknownKeys = true }.decodeFromString<UpdateChange>("""{"time": 5, "text": "x"}""")
        assertNull(change.version)
        assertNull(change.release)
    }
}
