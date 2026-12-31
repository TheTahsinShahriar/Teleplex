package dev.teleplex.app.library

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DailyTest {

    private var id = 0L
    private val files = listOf("Alpha.S01E01", "Alpha.S01E02", "Beta.S01E07", "Beta.S00E01", "Gamma.S02E03", "Dune.2021")
        .map { VideoFile(1, ++id, "TV", "$it.mkv", "", 2400, 900L + id shl 20, id.toInt()) }
    private val titles = buildCatalog(files, emptyMap(), emptyMap())
    private fun key(name: String) = files.first { it.fileName == "$name.mkv" }.key
    private fun list(vararg seen: String, picks: List<String> = listOf("gamma", "alpha", "beta")) =
        titles.daily(picks, { it in seen.map(::key) }, { false })
    private fun DailyShow?.name() = this?.file?.fileName?.removeSuffix(".mkv")

    @Test
    fun keepsTheOrderAndTakesTheNewestEpisode() =
        assertEquals(listOf("Gamma.S02E03", "Alpha.S01E02", "Beta.S01E07"), list().map { it.name() })

    @Test
    fun skipsFilmsMissingShowsAndRepeats() =
        assertEquals(listOf("Alpha.S01E02"), list(picks = listOf("dune", "gone", "alpha", "alpha")).map { it.name() })

    @Test
    fun wantsTheFirstUnwatchedShow() {
        assertEquals("Gamma.S02E03", list().wanted(null, false).name())
        assertEquals("Alpha.S01E02", list("Gamma.S02E03").wanted(null, false).name())
        assertNull(list("Gamma.S02E03", "Alpha.S01E02", "Beta.S01E07").wanted(null, false))
    }

    @Test
    fun wantsTheNextShowOnlyNearTheEnd() {
        assertNull(list().wanted(key("Gamma.S02E03"), false))
        assertEquals("Alpha.S01E02", list().wanted(key("Gamma.S02E03"), true).name())
        assertEquals("Beta.S01E07", list("Alpha.S01E02").wanted(key("Gamma.S02E03"), true).name())
        assertNull(list().wanted(key("Beta.S01E07"), true))
    }

    @Test
    fun somethingElsePlayingStillGetsTheFirstShow() = assertEquals("Gamma.S02E03", list().wanted(key("Dune.2021"), false).name())

    @Test
    fun deletesOnlyWhatIsWatchedOrReplaced() {
        val mine = setOf(key("Gamma.S02E03"), key("Alpha.S01E01"), key("Beta.S01E07"))
        fun spent(playing: String? = null, seen: Set<String> = emptySet(), started: Set<String> = emptySet()) =
            list().spent(mine, playing, { it in seen }, { it in started })
        assertEquals(setOf(key("Alpha.S01E01")), spent())
        assertEquals(emptySet(), spent(started = setOf(key("Alpha.S01E01"))))
        assertEquals(setOf(key("Alpha.S01E01"), key("Gamma.S02E03")), spent(seen = setOf(key("Gamma.S02E03"))))
        assertEquals(setOf(key("Alpha.S01E01")), spent(playing = key("Gamma.S02E03"), seen = setOf(key("Gamma.S02E03"))))
        // Taken off the list: the file stays.
        assertEquals(emptySet(), titles.daily(listOf("beta"), { false }, { false }).spent(mine, null, { false }, { false }))
    }

    @Test
    fun anOlderEpisodeLeadsToTheNewestOfItsShow() {
        assertEquals("Alpha.S01E02", list().after(key("Alpha.S01E01")).name())
        assertEquals("Beta.S01E07", list("Alpha.S01E02").after(key("Alpha.S01E01")).name())
    }
}
