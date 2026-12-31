package dev.teleplex.app.library

import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.telegram.TeleplexSettings.Key
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** A show from the daily list with its newest episode. */
data class DailyShow(val title: Title, val episode: Episode, val file: VideoFile, val watched: Boolean)

/** The picked shows, in the person's order. [picks] are detected names, so renaming a show keeps it in the list. */
internal fun List<Title>.daily(picks: List<String>, seen: (String) -> Boolean, saved: (String) -> Boolean): List<DailyShow> =
    picks.mapNotNull { pick -> firstOrNull { it.isSeries && pick in it.detected } }.distinctBy { it.key }.map { title ->
        // Specials sort last, but they aren't the newest episode.
        val newest = title.episodes.lastOrNull { it.season > 0 } ?: title.episodes.last()
        DailyShow(
            title, newest,
            newest.files.firstOrNull { saved(it.key) } ?: newest.files.first(),
            newest.files.any { seen(it.key) },
        )
    }

/** What comes after [playing] in the list and hasn't been watched. */
internal fun List<DailyShow>.after(playing: String): DailyShow? {
    val at = indexOfFirst { show -> show.title.allFiles.any { it.key == playing } }
    // Finishing an older episode leads to the show's newest one before the next show.
    return drop(if (at >= 0 && this[at].episode.files.none { it.key == playing }) at else at + 1).firstOrNull { !it.watched }
}

/** The episode to have on the TV now: the first unwatched one or, near the end of one from the list, the one after it. */
internal fun List<DailyShow>.wanted(playing: String?, nearEnd: Boolean): DailyShow? =
    if (playing != null && any { show -> show.episode.files.any { it.key == playing } }) (if (nearEnd) after(playing) else null)
    else firstOrNull { !it.watched }

/**
 * Which of the episodes this list downloaded can go: the watched ones, and those a newer episode
 * replaced before anyone started them. Never the one that's playing.
 */
internal fun List<DailyShow>.spent(mine: Set<String>, playing: String?, seen: (String) -> Boolean, started: (String) -> Boolean): Set<String> {
    val newest = flatMapTo(HashSet()) { show -> show.episode.files.map { it.key } }
    val listed = flatMapTo(HashSet()) { show -> show.title.allFiles.map { it.key } }
    return mine.filterTo(HashSet()) { it != playing && (seen(it) || it in listed && it !in newest && !started(it)) }
}

/**
 * Shows watched every day. Keeps the next one's newest episode on the TV, and deletes it once it's
 * watched. Only touches downloads it asked for itself.
 */
class Daily(private val library: LibraryCore, scope: CoroutineScope) {
    private val settings = library.settings
    private val downloads = library.downloads
    private val tried = HashMap<String, Long>()

    /** Milliseconds left in what's playing, or null. */
    val left = MutableStateFlow<Long?>(null)

    init {
        scope.launch(Dispatchers.IO) {
            downloads.ready.await()
            combine(
                library.state.map { it.all }.distinctUntilChanged(),
                settings.revision,
                downloads.playing,
                left.map { it?.div(15_000) }.distinctUntilChanged(),
                // Tries failed downloads again now and then.
                flow { while (true) { emit(Unit); delay(RETRY_MS) } },
            ) { _, _, _, _, _ -> }.conflate().collect { step() }
        }
    }

    fun shows(titles: List<Title> = library.state.value.all, settings: TeleplexSettings = this.settings): List<DailyShow> =
        library.visible(titles, settings).daily(settings.daily, settings::seen) { downloads.all.value[it]?.done == true }

    fun has(title: Title): Boolean = settings.daily.any { it in title.detected }

    fun toggle(title: Title) {
        settings.daily = if (has(title)) settings.daily - title.detected else settings.daily + title.detected.first()
    }

    /** Replaces the list with these titles, in this order. */
    fun set(titles: List<Title>) {
        settings.daily = titles.filter { it.isSeries }.map { it.detected.first() }
    }

    private fun step() {
        if (!settings[Key.STREAMING] || library.state.value.all.isEmpty()) return
        val shows = shows()
        val playing = downloads.playing.value
        if (settings[Key.DAILY_DELETE]) {
            val spent = shows.spent(settings.dailyFiles, playing, settings::seen) { settings.position(it) > 0 }
            if (spent.isNotEmpty()) {
                downloads.remove(spent)
                settings.dailyFiles -= spent
            }
        }
        if (!settings[Key.DAILY_DOWNLOAD]) return
        val remaining = left.value
        val lead = settings.dailyLead
        val near = remaining != null && (lead == 0 || remaining <= TimeUnit.MINUTES.toMillis(lead.toLong()))
        val next = shows.wanted(playing, near) ?: return
        val key = next.file.key
        val now = downloads.all.value[key]
        val failed = now?.state is Download.State.Failed
        // Asked for before and gone since means the person deleted it.
        if (now != null && !failed || now == null && key in settings.dailyFiles) return
        if (failed && System.currentTimeMillis() - (tried[key] ?: 0L) < RETRY_MS) return
        tried[key] = System.currentTimeMillis()
        settings.dailyFiles += key
        val place = if (next.episode.season > 0) "S${next.episode.season} E${next.episode.number}" else "special ${next.episode.number}"
        downloads.add(listOf(key to piped(next.title.name, place)))
    }

    private companion object {
        const val RETRY_MS = 10 * 60_000L
    }
}
