package dev.teleplex.app.ui.stream

import dev.teleplex.app.library.DailyShow
import dev.teleplex.app.library.Episode
import dev.teleplex.app.library.Title
import dev.teleplex.app.library.VideoFile
import dev.teleplex.app.library.piped
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.ui.media.formatDuration

/** One thing to play, and what to call it on the player. */
data class Playable(
    val file: VideoFile,
    val name: String,
    val detail: String,
    /** Every copy of it, best first. */
    val copies: List<VideoFile>,
    val episode: Episode? = null,
) {
    /** The copies that are the same cut, as far as the names tell, so they share one position. */
    val same: List<VideoFile> get() = copies.filter { it.language == file.language }.ifEmpty { listOf(file) }
}

internal fun Playable.position(settings: TeleplexSettings): Long = same.maxOf { settings.position(it.key) }

internal fun Playable.progress(settings: TeleplexSettings): Float = same.maxOf { settings.progress(it.key) }

internal fun Title.playable(file: VideoFile): Playable = Playable(file, name, if (year > 0) year.toString() else file.chatTitle, files)

internal fun Title.playable(episode: Episode, file: VideoFile = episode.files.first()): Playable =
    Playable(file, name, piped(placeOf(episode), episode.name), episode.files, episode)

/** Seasons only matter in a show that has more than the first. */
private val Title.oneSeason: Boolean get() = seasons.all { it <= 1 }

internal fun Title.placeOf(episode: Episode): String = if (oneSeason && episode.season > 0) "Episode ${episode.number}" else episode.place

internal fun Title.shortOf(episode: Episode): String = if (oneSeason && episode.season > 0) "E${episode.number}" else episode.short

internal val Episode.place: String get() = if (season == 0) "Special $number" else "Season $season, episode $number"

private fun Title.place(episode: Episode): Int? =
    episodes.indexOfFirst { it.season == episode.season && it.number == episode.number }.takeIf { it >= 0 }

internal fun Title.after(episode: Episode): Playable? = place(episode)?.let { episodes.getOrNull(it + 1) }?.let { playable(it) }

internal fun Title.before(episode: Episode): Playable? = place(episode)?.let { episodes.getOrNull(it - 1) }?.let { playable(it) }

/** The best copy, in the language last watched. */
private fun List<VideoFile>.best(settings: TeleplexSettings): VideoFile {
    val last = filter { settings.playedAt(it.key) > 0 }.maxByOrNull { settings.playedAt(it.key) } ?: return first()
    return first { it.language == last.language }
}

/** What the Play button starts: where the person stopped, the next episode, or the beginning. */
internal fun Title.next(settings: TeleplexSettings): Playable {
    if (!isSeries) return playable(files.best(settings))
    val last = episodes.maxByOrNull { episode -> episode.files.maxOf { settings.playedAt(it.key) } } ?: episodes.first()
    if (last.files.all { settings.playedAt(it.key) == 0L }) return playable(episodes.first())
    val now = playable(last, last.files.best(settings))
    return if (now.position(settings) == 0L && now.same.any { settings.seen(it.key) }) after(last) ?: playable(episodes.first()) else now
}

/**
 * What a card under Latest starts. A show nobody has started begins with what just arrived: today's episode
 * of a daily serial, but the first episode of a season that was posted all at once.
 */
internal fun Title.latest(settings: TeleplexSettings): Playable {
    if (!isSeries || playedAt(settings) > 0) return next(settings)
    val regular = episodes.filter { it.season > 0 }.ifEmpty { episodes }
    return playable(regular.first { episode -> episode.files.any { it.dateSec >= addedSec - DAY_SECONDS / 2 } || episode === regular.last() })
}

/** What a card under Today's shows starts: the episode left halfway, else the newest. */
internal fun DailyShow.start(settings: TeleplexSettings): Playable {
    val last = title.episodes.maxBy { episode -> episode.files.maxOf { settings.playedAt(it.key) } }
    val half = title.playable(last).takeIf { it.position(settings) > 0 }
    // Of several copies, the one that was being watched.
    return half?.let { now -> now.copy(file = now.copies.maxBy { settings.position(it.key) }) } ?: title.playable(episode, file)
}

private const val DAY_SECONDS = 24 * 3600

/** "2 days ago" */
internal fun ago(dateSec: Int, nowSec: Long = System.currentTimeMillis() / 1000): String {
    val minutes = ((nowSec - dateSec) / 60).coerceAtLeast(0)
    val (count, unit) = when {
        minutes < 1 -> return "Just now"
        minutes < 60 -> minutes to "minute"
        minutes < 24 * 60 -> minutes / 60 to "hour"
        minutes < 7 * 24 * 60 -> minutes / (24 * 60) to "day"
        minutes < 30 * 24 * 60 -> minutes / (7 * 24 * 60) to "week"
        minutes < 365 * 24 * 60 -> minutes / (30 * 24 * 60) to "month"
        else -> minutes / (365 * 24 * 60) to "year"
    }
    return "$count $unit${if (count == 1L) "" else "s"} ago"
}

/** "S1 E3" */
internal val Episode.short: String get() = if (season == 0) "Special $number" else "S$season E$number"

internal fun Title.playedAt(settings: TeleplexSettings): Long = allFiles.maxOf { settings.playedAt(it.key) }

/** Started but not finished: a film partway through, or a show with episodes left. */
internal fun Title.inProgress(settings: TeleplexSettings): Boolean {
    if (playedAt(settings) <= settings.droppedAt(key)) return false
    if (!isSeries) return files.any { settings.position(it.key) > 0 }
    val next = next(settings)
    return next.episode != episodes.first() || next.position(settings) > 0
}

/** "2019 | 2:21:10 | 4K" or "2018 | 2 seasons | 14 episodes" */
internal fun Title.facts(): String = buildList {
    if (year > 0) add(year.toString())
    if (isSeries) {
        val count = seasons.count { it > 0 }
        if (count > 1) add("$count seasons")
        add(if (episodes.size == 1) "1 episode" else "${episodes.size} episodes")
    } else {
        add(formatDuration(files.maxOf { it.durationSec }))
        add(files.first().quality)
    }
}.filter { it.isNotEmpty() }.joinToString(" | ")
