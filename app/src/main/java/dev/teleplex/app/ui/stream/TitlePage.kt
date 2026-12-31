package dev.teleplex.app.ui.stream

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.R
import dev.teleplex.app.library.Download
import dev.teleplex.app.library.Downloads
import dev.teleplex.app.library.Title
import dev.teleplex.app.library.piped
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.ui.common.PillButton
import dev.teleplex.app.ui.common.Tab
import dev.teleplex.app.ui.common.arrive
import dev.teleplex.app.ui.common.enterAt
import dev.teleplex.app.ui.media.formatDuration
import dev.teleplex.app.ui.theme.TvColors

/** One film or show: play it, pick an episode or a copy, save it, or hide it. */
@Composable
fun TitlePage(
    title: Title,
    settings: TeleplexSettings,
    onPlay: (Playable, fromStart: Boolean) -> Unit,
    onHide: () -> Unit,
) {
    val library = LocalLibrary.current
    val downloads by library.downloads.all.collectAsStateWithLifecycle()
    val play = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { play.requestFocus() } }
    // The player saves its position while closing, after this page is back.
    val revision by settings.revision.collectAsState()
    val next = remember(title, revision) { title.next(settings) }
    val season = rememberSaveable(title.key) { mutableIntStateOf(next.episode?.season ?: 0) }
    val resumeAt = remember(next, revision) { if (settings[TeleplexSettings.Key.RESUME_PLAYBACK]) next.position(settings) else 0L }

    Box(Modifier.fillMaxSize().background(TvColors.Night)) {
        SharpStill(next.file, Modifier.align(Alignment.TopEnd).arrive(millis = 500).fillMaxWidth(0.8f).aspectRatio(16f / 9f).alpha(0.28f))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0.2f to TvColors.Night, 0.75f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 0.8f to TvColors.Night)))
    }
    Row(
        Modifier.fillMaxSize().arrive(x = 28.dp, millis = 320).padding(start = 48.dp, end = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(36.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
            val wide = settings[TeleplexSettings.Key.WIDE_POSTERS]
            if (!wide) Poster(title, Modifier.width(150.dp).aspectRatio(library.posterShape).clip(RoundedCornerShape(12.dp)))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (wide && title.isSeries) Poster(title, Modifier.width(176.dp).aspectRatio(library.posterShape).clip(RoundedCornerShape(12.dp)))
                if (title.logo.isNotEmpty() && !(wide && title.isSeries)) Logo(title, Modifier.width(240.dp).height(96.dp))
                else Text(title.name, style = MaterialTheme.typography.headlineMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
                Text(title.facts(), style = MaterialTheme.typography.bodyLarge, color = TvColors.TextQuiet)
                Spacer(Modifier.height(8.dp))
                val episode = next.episode?.let { if (it.season == 0) "special ${it.number}" else "S${it.season} E${it.number}" }
                PillButton(
                    listOfNotNull(if (resumeAt > 0) "Resume" else "Play", episode ?: if (resumeAt > 0) "at ${formatDuration((resumeAt / 1000).toInt())}" else null)
                        .joinToString(" "),
                    { onPlay(next, false) }, Modifier.focusRequester(play), R.drawable.ic_play, color = TvColors.Garnet,
                )
                if (resumeAt > 0) PillButton("Play from the start", { onPlay(next, true) })
                val wanted = if (title.isSeries) title.episodes.filter { it.season == season.intValue }.map { it.files.first() } else listOf(next.file)
                val states = wanted.map { downloads[it.key] }
                val allDone = states.all { it?.done == true }
                val allAsked = states.all { it?.done == true || it?.pending == true }
                val what = if (!title.isSeries) "" else if (season.intValue == 0) " specials" else " season ${season.intValue}"
                val failed = states.firstNotNullOfOrNull { it?.state as? Download.State.Failed }
                PillButton(
                    when {
                        allDone -> if (title.isSeries) "Delete downloaded episodes" else "Delete download"
                        allAsked && title.isSeries -> "Cancel, ${states.count { it?.done == true }} of ${states.size} done"
                        allAsked -> "Cancel, ${states.first()?.label?.lowercase()}"
                        else -> "Download$what"
                    },
                    {
                        when {
                            allDone -> library.downloads.remove(wanted.map { it.key })
                            allAsked -> library.downloads.remove(wanted.map { it.key }.filter { downloads[it]?.pending == true })
                            else -> library.downloads.add(wanted.map { it.key to title.downloadName(it) })
                        }
                    },
                    icon = R.drawable.ic_download,
                )
                if (failed != null) {
                    Text(failed.reason, style = MaterialTheme.typography.bodyMedium, color = TvColors.Rose)
                } else if (title.isSeries) {
                    Text("Hold OK on an episode to download just that one.", style = MaterialTheme.typography.bodyMedium, color = TvColors.TextQuiet)
                }
                if (title.isSeries) {
                    PillButton(if (library.daily.has(title)) "Remove from Today's shows" else "Add to Today's shows", { library.daily.toggle(title) })
                }
                // It leaves the list as soon as it's pressed (and the title leaves Continue watching), so the remote moves on first.
                if (remember(title, revision) { title.inProgress(settings) }) {
                    PillButton("Not watching this", { runCatching { play.requestFocus() }; settings.drop(title.key) })
                }
                PillButton("Hide from library", onHide)
            }
        }
        when {
            title.isSeries -> Episodes(title, next, settings, season, library.downloads, Modifier.weight(1.1f)) { onPlay(it, false) }
            title.files.size > 1 -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Versions", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
                LazyColumn(Modifier.focusRestorer(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(title.files, key = { it.key }) { file ->
                        FileRow(file, file.quality.ifEmpty { "Copy" }, file.details, settings.progress(file.key), {
                            onPlay(title.playable(file), false)
                        })
                    }
                }
            }
            else -> Box(Modifier.weight(0.9f).aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)).background(ground(title))) {
                SharpStill(title.still, Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun Episodes(
    title: Title,
    next: Playable,
    settings: TeleplexSettings,
    chosen: MutableIntState,
    downloads: Downloads,
    modifier: Modifier,
    onPlay: (Playable) -> Unit,
) {
    var season by chosen
    val saved by downloads.all.collectAsStateWithLifecycle()
    val shown = title.episodes.filter { it.season == season }
    val current = remember { FocusRequester() }
    Column(modifier.fillMaxHeight()) {
        if (title.seasons.size > 1) {
            LazyRow(
                Modifier.padding(top = 28.dp).enterAt(current),
                contentPadding = PaddingValues(start = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(title.seasons) { number ->
                    Tab(if (number == 0) "Specials" else "Season $number", number == season, current) { season = number }
                }
            }
        }
        val start = shown.indexOfFirst { it == next.episode }.coerceAtLeast(0)
        // A list per season, so changing season starts at its top.
        androidx.compose.runtime.key(season) {
            LazyColumn(
                Modifier.fillMaxWidth().arrive(y = 12.dp).focusRestorer(),
                state = rememberLazyListState(start),
                contentPadding = PaddingValues(top = if (title.seasons.size > 1) 12.dp else 36.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(shown, key = { it.season * 10_000 + it.number }) { episode ->
                    val file = episode.files.first()
                    val mine = episode.files.firstNotNullOfOrNull { saved[it.key] }
                    val seen = episode.files.any { settings.seen(it.key) }
                    FileRow(
                        file,
                        "${episode.number}. ${episode.name.ifEmpty { "Episode ${episode.number}" }}",
                        piped(formatDuration(file.durationSec), if (seen) "Watched" else "", mine?.label.orEmpty(), if (mine == null) file.quality else ""),
                        episode.files.maxOf { settings.progress(it.key) },
                        { onPlay(title.playable(episode, episode.files.firstOrNull { saved[it.key]?.done == true } ?: file)) },
                        onHold = {
                            if (mine == null || mine.state is Download.State.Failed) downloads.add(listOf(file.key to title.downloadName(file)))
                            else downloads.remove(listOf(mine.key))
                        },
                    )
                }
            }
        }
    }
}
