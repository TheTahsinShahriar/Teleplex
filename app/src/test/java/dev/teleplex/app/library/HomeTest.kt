package dev.teleplex.app.library

import dev.teleplex.app.ui.stream.after
import dev.teleplex.app.ui.stream.ago
import dev.teleplex.app.ui.stream.before
import dev.teleplex.app.ui.stream.newestFirst
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HomeTest {
    private var id = 0L
    private fun show(vararg names: String) =
        buildCatalog(names.map { VideoFile(1, ++id, "TV", "$it.mkv", "", 2400, 900L + id shl 20, id.toInt()) }, emptyMap(), emptyMap()).single()

    private val show = show("Alpha.S01E01", "Alpha.S01E02", "Alpha.S02E01", "Alpha.S00E01")

    @Test
    fun listsNewestFirstAndSpecialsLast() =
        assertEquals(listOf(2 to 1, 1 to 2, 1 to 1, 0 to 1), show.episodes.newestFirst().map { it.season to it.number })

    @Test
    fun nextAndPreviousFollowTheStory() {
        val (first, second) = show.episodes
        assertEquals(2, show.after(first)?.episode?.number)
        assertEquals(2, show.after(second)?.episode?.season)
        assertNull(show.before(first))
    }

    @Test
    fun anEpisodeTheShowLeavesOutHasNoNeighbours() {
        val old = show("Alpha.S01E40").episodes.single()
        assertNull(show.after(old))
        assertNull(show.before(old))
    }

    @Test
    fun saysHowLongAgo() {
        val now = 1_000_000_000L
        fun at(seconds: Long) = ago((now - seconds).toInt(), now)
        assertEquals("Just now", at(20))
        assertEquals("1 hour ago", at(3700))
        assertEquals("2 days ago", at(2 * 86_400 + 5))
        assertEquals("1 week ago", at(8 * 86_400))
        assertEquals("1 year ago", at(400 * 86_400))
        assertEquals("Just now", at(-500))
    }
}
