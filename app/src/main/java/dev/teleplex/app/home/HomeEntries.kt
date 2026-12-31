package dev.teleplex.app.home

import dev.teleplex.app.library.DailyShow
import dev.teleplex.app.library.Title
import dev.teleplex.app.library.VideoFile
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.ui.stream.Playable
import dev.teleplex.app.ui.stream.inProgress
import dev.teleplex.app.ui.stream.latest
import dev.teleplex.app.ui.stream.next
import dev.teleplex.app.ui.stream.playedAt
import dev.teleplex.app.ui.stream.position
import dev.teleplex.app.ui.stream.start

/** One card on the TV's home screen. */
internal data class HomeEntry(
    val title: Title,
    val what: Playable,
    val kind: Kind,
    val positionMs: Long,
    /** Home screens put the latest first. */
    val atMs: Long,
) {
    enum class Kind { NEW, CONTINUE, NEXT }

    val file: VideoFile get() = what.file
}

/** For the row every app shares: today's unwatched episodes in the person's order, or without any chosen shows what was left halfway. */
internal fun watchNext(titles: List<Title>, daily: List<DailyShow>, settings: TeleplexSettings): List<HomeEntry> {
    if (daily.isEmpty()) {
        return titles.filter { it.inProgress(settings) }.map { it.entry(it.next(settings), settings, HomeEntry.Kind.NEXT) }.sortedByDescending { it.atMs }.take(10)
    }
    val today = daily.filter { !it.watched }.map { it.title.entry(it.start(settings), settings, HomeEntry.Kind.NEW) }
    val latest = today.maxOfOrNull { it.atMs } ?: 0
    // The home screen sorts by time, so a second between them keeps the order.
    return today.mapIndexed { index, entry -> entry.copy(atMs = latest - index * 1000L) }
}

/** Teleplex's own row, on home screens that give apps one: Today's shows, or the latest when none are chosen. */
internal fun ownRow(titles: List<Title>, daily: List<DailyShow>, settings: TeleplexSettings): List<HomeEntry> =
    if (daily.isNotEmpty()) daily.sortedBy { it.watched }.map { it.title.entry(it.start(settings), settings, HomeEntry.Kind.NEW) }
    else titles.sortedByDescending { it.addedSec }.take(12).map { it.entry(it.latest(settings), settings, HomeEntry.Kind.NEW) }

private fun Title.entry(what: Playable, settings: TeleplexSettings, kind: HomeEntry.Kind): HomeEntry {
    val position = what.position(settings)
    val arrived = what.file.dateSec * 1000L
    return HomeEntry(
        this, what, if (position > 0) HomeEntry.Kind.CONTINUE else kind, position,
        if (kind == HomeEntry.Kind.NEW) maxOf(arrived, if (position > 0) playedAt(settings) else 0) else playedAt(settings),
    )
}
