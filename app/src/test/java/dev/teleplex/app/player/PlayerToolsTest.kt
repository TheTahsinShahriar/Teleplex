package dev.teleplex.app.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerToolsTest {
    private val rate = 48_000

    private fun tone(db: Double, seconds: Int) = ShortArray(rate * 2 * seconds) { i ->
        (sin(2 * PI * 440 * (i / 2) / rate) * 32768 * sqrt(2.0) * Math.pow(10.0, db / 20)).toInt().coerceIn(-32768, 32767).toShort()
    }

    private fun level(samples: ShortArray, from: Int, to: Int): Double {
        var sum = 0.0
        for (i in from until to) sum += samples[i].toDouble() * samples[i]
        return 10 * log10(sum / (to - from) / 32768 / 32768)
    }

    private fun Leveler.run(samples: ShortArray): ShortArray {
        // Players hand over uneven pieces.
        var at = 0
        while (at < samples.size) {
            val piece = samples.copyOfRange(at, minOf(samples.size, at + 3_334))
            process(piece, piece.size)
            piece.copyInto(samples, at)
            at += piece.size
        }
        return samples
    }

    @Test
    fun quietComesUpAndLoudComesDown() {
        val quiet = Leveler(rate, 2).run(tone(-30.0, 6))
        assertEquals(-20.0, level(quiet, rate * 10, rate * 12), 1.0)
        val loud = Leveler(rate, 2).run(tone(-8.0, 3))
        assertTrue(level(loud, rate * 4, rate * 6) < -15)
    }

    @Test
    fun suddenNoiseAfterQuietNeverClips() {
        val leveler = Leveler(rate, 2)
        leveler.run(tone(-32.0, 6))
        val bang = leveler.run(tone(-4.0, 2))
        assertTrue(bang.maxOf { abs(it.toInt()) } <= 30_000)
        assertTrue(level(bang, rate * 2, rate * 4) < -12)
    }

    @Test
    fun silenceStaysSilent() {
        val leveler = Leveler(rate, 2)
        leveler.run(tone(-20.0, 1))
        val hiss = leveler.run(tone(-70.0, 5))
        assertEquals(-70.0, level(hiss, rate * 8, rate * 10), 2.0)
    }

    @Test
    fun marksAnIntroOnce() {
        val started = (null as Intro?).marked(IntroMark.START, 60_000)
        assertEquals(Intro(60_000), started)
        assertFalse(started!!.ready)
        assertNull(started.marked(IntroMark.END, 50_000))
        assertNull((null as Intro?).marked(IntroMark.END, 50_000))
        val done = started.marked(IntroMark.END, 150_000)!!.copy(auto = true)
        assertEquals(done, Intro.parse(done.toString()))
        assertTrue(done.covers(60_000) && done.covers(100_000))
        assertFalse(done.covers(59_999) || done.covers(150_000))
        assertTrue(done.begins(60_500))
        assertFalse(done.begins(90_000))
        assertTrue(done.marked(IntroMark.START, 1_000)!!.auto)
        assertNull(Intro.parse("nonsense"))
    }
}
