package dev.teleplex.app

import dev.teleplex.app.player.SleepTimer
import dev.teleplex.app.update.plainNotes
import dev.teleplex.app.update.versionCode
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReleaseTest {
    @AfterTest
    fun reset() = SleepTimer.clear()

    @Test
    fun ordersVersionsLikeTheReleaseWorkflow() {
        assertEquals(10_000, versionCode("v1.0.0"))
        assertEquals(10_203, versionCode("1.2.3"))
        assertTrue(versionCode("v1.10.0") > versionCode("v1.9.9"))
        assertEquals(0, versionCode("nightly"))
        assertEquals(0, versionCode("v1.2"))
    }

    @Test
    fun notesReadPlainly() = assertEquals(
        "New\n• Episode list in the player\n• See the page",
        plainNotes("## New\n\n* **Episode list** in the `player` by @someone in https://github.com/x/y/pull/1\n- See [the page](https://example.com)\n\n**Full Changelog**: https://example.com"),
    )

    @Test
    fun sleepTimerCountsDownAndIsUsedOnce() {
        SleepTimer.set(15, now = 1_000)
        assertEquals(14 * 60_000L, SleepTimer.left(61_000))
        assertEquals(0, SleepTimer.left(5_000_000))
        assertFalse(SleepTimer.stopsHere())
        SleepTimer.set(SleepTimer.EPISODE_END, now = 0)
        assertNull(SleepTimer.left(1))
        assertTrue(SleepTimer.stopsHere())
        assertFalse(SleepTimer.stopsHere())
    }
}
