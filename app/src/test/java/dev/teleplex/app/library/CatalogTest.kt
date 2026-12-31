package dev.teleplex.app.library

import dev.teleplex.app.ui.media.MiniThumb
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CatalogTest {

    private var id = 0L
    private fun file(name: String, mb: Long = 900, seconds: Int = 0, chat: String = "Films") =
        VideoFile(1, ++id, chat, name, "", seconds, mb shl 20, id.toInt())

    private fun build(vararg files: VideoFile, edits: Map<String, Edit> = emptyMap()) = buildCatalog(files.toList(), edits, emptyMap())

    @Test
    fun copiesOfAFilmBecomeOneTitleBestFirst() {
        val title = build(file("Dune.2021.720p.mkv"), file("Dune (2021) 2160p.mkv", mb = 9000), file("dune 1080p.mkv", mb = 2000)).single()
        assertEquals(listOf("4K", "1080p", "720p"), title.files.map { it.quality })
        assertEquals(2021, title.year)
        assertFalse(title.isSeries)
    }

    @Test
    fun remakesStayApart() = assertEquals(2, build(file("Dune.1984.mkv"), file("Dune.2021.mkv", mb = 901)).size)

    @Test
    fun theSameFileInTwoChatsCountsOnce() =
        assertEquals(1, build(file("Dune.2021.mkv"), file("Dune.2021.mkv", chat = "Other")).single().files.size)

    @Test
    fun episodesAreOrderedAndSpecialsComeLast() {
        val show = build(
            file("Show.S02E01.mkv", mb = 1), file("Show.S01E10.mkv", mb = 2), file("Show.S01E02.mkv", mb = 3), file("Show.S00E01.mkv", mb = 4),
        ).single()
        assertEquals(listOf(1 to 2, 1 to 10, 2 to 1, 0 to 1), show.episodes.map { it.season to it.number })
        assertEquals(listOf(1, 2, 0), show.seasons)
    }

    @Test
    fun renamingMergesAndHidingHides() {
        val files = arrayOf(file("Dune.2021.mkv"), file("Doon Part One.mkv", mb = 950))
        val merged = build(*files, edits = mapOf("doonpartone" to Edit("Dune (2021)"))).single()
        assertEquals(setOf("dune", "doonpartone"), merged.detected)
        assertTrue(build(files[0], edits = mapOf("dune" to Edit(hidden = true))).single().hidden)
    }

    private fun names(vararg files: String) = build(*files.map { file(it) }.toTypedArray()).map { it.name }.sorted()

    @Test
    fun smallDifferencesInANameDontSplitATitle() {
        assertEquals(1, names("Anupamaa S01E01.mkv", "Anupama S01E02.mkv").size)
        assertEquals(1, names("Jagadhatri S01E01.mkv", "Jagaddhatri.S01E02.720p.mkv", "Jagadhattri Ep 3.mkv").size)
        assertEquals(1, names("Anurager Chhowa S01E01.mkv", "Anurager Choya S01E02.mkv").size)
        assertEquals(listOf("Dune"), names("Dune.2021.1080p.mkv", "Dune Hindi Dubbed 2021 720p.mkv", "Dune Full Movie 2021.mkv"))
        assertEquals(1, names("Rocky II (1979).mkv", "Rocky 2 1979 720p.mkv").size)
        assertEquals(1, names("The Office S01E01.mkv", "Office S01E02.mkv").size)
        assertEquals(1, names("Amélie (2001).mkv", "Amelie 2001 720p.mkv").size)
        assertEquals(1, names("অনুরাগের ছোঁয়া S01E01.mkv", "অনুরাগের ছোঁয়া S01E02.mkv").size)
    }

    @Test
    fun differentTitlesWithSimilarNamesStayApart() {
        assertEquals(2, names("Toy Story 2 (1999).mkv", "Toy Story 3 (2010).mkv").size)
        assertEquals(2, names("The Good Wife S01E01.mkv", "The Good Life S01E01.mkv").size)
        assertEquals(2, names("Predator (1987).mkv", "Predators (2010).mkv").size)
        assertEquals(2, names("The Office US S01E01.mkv", "The Office UK S01E01.mkv").size)
        assertEquals(2, names("Bigg Boss Tamil S01E01.mkv", "Bigg Boss Telugu S01E01.mkv").size)
        assertEquals(1, names("Quiz Night Bangla S01E01.mkv", "Quiz Night S01E02.mkv").size)
    }

    @Test
    fun editsCoverSpellingsThatTurnUpLater() {
        val files = arrayOf(file("Anupama S01E01.mkv"), file("Anupamaa S01E02.mkv"))
        val show = build(*files, edits = mapOf("anupama" to Edit("My show", hidden = true))).single()
        assertEquals("My show", show.name)
        assertTrue(show.hidden)
        assertEquals(2, show.episodes.size)
    }

    @Test
    fun copiesSayTheirLanguage() {
        assertEquals("Hindi", file("Dune Hindi Dubbed 2021 720p.mkv").language)
        assertEquals("Hindi and English", file("Dune.2021.1080p.Hindi.English.mkv").language)
        assertEquals("", file("Hindi Medium (2017).mkv").language)
    }

    @Test
    fun picksAndCoversFollowTheTitle() {
        val title = build(file("Dune.2021.mkv"), edits = mapOf("dune" to Edit(picked = true, cover = "x.jpg"))).single()
        assertTrue(title.picked)
        assertEquals("x.jpg", title.cover)
    }

    @Test
    fun sorting() {
        val all = build(file("The Beacon (2001).mkv"), file("Zebra (2020).mkv", mb = 901), file("Attic (1990).mkv", mb = 902))
        assertEquals(listOf("Attic", "Zebra", "The Beacon"), all.sortedBy(Sort.ADDED).map { it.name })
        assertEquals(listOf("Attic", "The Beacon", "Zebra"), all.sortedBy(Sort.NAME).map { it.name })
        assertEquals(listOf("Zebra", "The Beacon", "Attic"), all.sortedBy(Sort.YEAR).map { it.name })
    }

    @Test
    fun longVideosWithoutFilmMarksAreKeptApart() = assertTrue(build(file("Board meeting.mp4", seconds = 5000)).single().other)

    @Test
    fun clipsSamplesAndTrailersAreLeftOut() {
        assertFalse(file("Dune.2021.mkv", mb = 20, seconds = 90).belongs())
        assertFalse(file("dune.2021.sample.mkv", mb = 40).belongs())
        assertFalse(file("Show.S01E01.mkv", seconds = 30).belongs())
        assertTrue(file("Show.S01E01.mkv", mb = 120, seconds = 1300).belongs())
        assertTrue(file("Dune.2021.mkv", mb = 1200).belongs())
    }

    @Test
    fun savedLibraryReadsBackAndDamageCountsAsEmpty() {
        val path = File.createTempFile("library", null)
        try {
            val store = LibraryFile(path)
            val mini = MiniThumb(byteArrayOf(1, 2, 3))
            val saved = Saved(listOf(file("Dune.mkv").copy(mini = mini)), mapOf("dune" to Art(5, 6, null, true)), mapOf("dune" to Edit("Dune", true, true, "a.jpg", "b.png")), 42)
            store.write(saved)
            val back = store.read()
            assertEquals(saved.copy(files = emptyList()), back.copy(files = emptyList()))
            assertEquals(saved.files.single().copy(mini = null), back.files.single().copy(mini = null))
            assertContentEquals(mini.bytes, back.files.single().mini?.bytes)
            path.writeBytes(path.readBytes().copyOf(30))
            assertEquals(Saved(), store.read())
        } finally {
            path.delete()
        }
    }

    @Test
    fun libraryFromBeforeLogosStillOpens() {
        val path = File.createTempFile("library", null)
        try {
            java.io.DataOutputStream(path.outputStream()).use {
                it.writeInt(1); it.writeLong(42); it.writeInt(0); it.writeInt(0); it.writeInt(2)
                listOf("dune", "heat").forEach { name ->
                    it.writeUTF(name); it.writeUTF(""); it.writeBoolean(true); it.writeBoolean(false); it.writeUTF("$name.jpg")
                }
            }
            val edits = mapOf("dune" to Edit(hidden = true, cover = "dune.jpg"), "heat" to Edit(hidden = true, cover = "heat.jpg"))
            assertEquals(Saved(edits = edits, scannedAt = 42), LibraryFile(path).read())
        } finally {
            path.delete()
        }
    }

    @Test
    fun episodeNamesDropTheShow() {
        assertEquals("December 30", "Parineeta December 30".withoutShow("Parineeta"))
        assertEquals("December 30", "Annapurnar Lokkhira-December 30".withoutShow("Annapurnar Lokkhira"))
        assertEquals("Kusum Gets Angry", "Kusum Gets Angry".withoutShow("Kusum"))
        assertEquals("Maa May Leave", "Maa May Leave".withoutShow("Maa"))
        assertEquals("Maachh", "Maachh".withoutShow("Maa"))
        assertEquals("", "Kusum".withoutShow("Kusum"))
    }
}
