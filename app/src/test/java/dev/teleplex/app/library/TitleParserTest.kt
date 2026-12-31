package dev.teleplex.app.library

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TitleParserTest {

    private fun check(file: String, title: String, year: Int = 0, season: Int = 0, episode: Int = 0, caption: String = "", chat: String = "") {
        val parsed = TitleParser.parse(file, caption, chat)
        assertEquals(listOf(title, year, season, episode), parsed?.run { listOf(this.title, this.year, this.season, this.episode) }, file)
    }

    @Test
    fun films() {
        check("The.Long.Thaw.2019.1080p.BluRay.x264-GRP.mkv", "The Long Thaw", 2019)
        check("Paper Lanterns (2021) [720p] [WEBRip].mp4", "Paper Lanterns", 2021)
        check("Blade.Runner.2049.2017.2160p.mkv", "Blade Runner 2049", 2017)
        check("1917.2019.1080p.mkv", "1917", 2019)
        check("2012.2009.720p.mkv", "2012", 2009)
        check("300.2006.mkv", "300", 2006)
        check("(500) Days of Summer (2009).mkv", "(500) Days of Summer", 2009)
        check("@somechannel_Signal_Decay_2020_WEB-DL.mkv", "Signal Decay", 2020)
        check("www.example.com - Signal Decay (2020).mkv", "Signal Decay", 2020)
        check("Charlotte's Web 2006.mkv", "Charlotte's Web", 2006)
        check("signal decay.mp4", "Signal Decay")
        check("আয়নাবাজি (2016) 1080p.mkv", "আয়নাবাজি", 2016)
    }

    @Test
    fun episodes() {
        check("Harbour.Lights.S02E05.The.Pilot.Boat.1080p.WEB-DL.mkv", "Harbour Lights", 0, 2, 5)
        check("Harbour Lights - 1x07 - Fog.avi", "Harbour Lights", 0, 1, 7)
        check("Harbour Lights Season 3 Episode 12.mp4", "Harbour Lights", 0, 3, 12)
        check("Harbour Lights (2018) S01 E02 720p.mkv", "Harbour Lights", 2018, 1, 2)
        check("[Subs] Moon Courier - 08 [1080p][ABCD1234].mkv", "Moon Courier", 0, 1, 8)
        check("Moon Courier EP09.mp4", "Moon Courier", 0, 1, 9)
        check("Harbour.Lights.S01E01E02.mkv", "Harbour Lights", 0, 1, 1)
        assertEquals("The Pilot Boat", TitleParser.parse("Harbour.Lights.S02E05.The.Pilot.Boat.1080p.mkv", "")?.episodeName)
    }

    @Test
    fun captionsFillInForPoorFileNames() {
        check("video_2024-03-01_10-22-11.mp4", "The Long Thaw", 2019, caption = "🎬 The Long Thaw (2019)\nRestored print")
        check("S01E03.mkv", "Harbour Lights", 0, 1, 3, caption = "Harbour Lights")
        check("E04.mkv", "Harbour Lights", 0, 1, 4, chat = "Harbour Lights")
        check("VID_1234.mp4", "Harbour Lights", 0, 1, 5, caption = "Title: Harbour Lights\nHarbour Lights S01E05")
    }

    @Test
    fun namesThatSayNothing() {
        assertNull(TitleParser.parse("video_2024-03-01_10-22-11.mp4", ""))
        assertNull(TitleParser.parse("9f8a7b6c5d4e3f2a1b.mp4", ""))
        assertNull(TitleParser.parse("", ""))
    }

    @Test
    fun qualityIsNormalised() {
        assertEquals("4K", TitleParser.parse("Attic.2160p.mkv", "")?.quality)
        assertEquals("720p", TitleParser.parse("Attic 720P.mkv", "")?.quality)
    }
}
