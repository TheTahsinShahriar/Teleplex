package dev.teleplex.app.player

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Stops playback after a while. It outlives an episode, so it isn't part of the player screen. */
object SleepTimer {
    val CHOICES = listOf(15, 30, 45, 60, 90)

    /** The choice in minutes, 0 when off, [EPISODE_END] for the end of what's playing. */
    var choice by mutableStateOf(0)
        private set
    private var endsAt = 0L

    fun set(minutes: Int, now: Long = SystemClock.elapsedRealtime()) {
        choice = minutes
        endsAt = now + minutes * 60_000L
    }

    fun clear() {
        choice = 0
    }

    /** Milliseconds left, or null when no clock is running. */
    fun left(now: Long = SystemClock.elapsedRealtime()): Long? = if (choice > 0) maxOf(0, endsAt - now) else null

    /** Whether playback stops at the end of the episode. Uses the choice up. */
    fun stopsHere(): Boolean = (choice == EPISODE_END).also { if (it) clear() }

    const val EPISODE_END = -1
}
