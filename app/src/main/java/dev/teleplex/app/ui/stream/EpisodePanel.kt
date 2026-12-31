package dev.teleplex.app.ui.stream

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.library.Episode
import dev.teleplex.app.library.Title
import dev.teleplex.app.library.piped
import dev.teleplex.app.player.PlayerSurface
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.ui.common.ProgressLine
import dev.teleplex.app.ui.common.quiet
import dev.teleplex.app.ui.theme.TvColors

/** Newest first, with the specials after everything else. */
internal fun List<Episode>.newestFirst(): List<Episode> = filter { it.season > 0 }.asReversed() + filter { it.season == 0 }.asReversed()

/** Every episode of the show that's playing, over the right side of the picture. Opens at the one that's on. */
@Composable
internal fun EpisodePanel(show: Title, playing: Episode?, settings: TeleplexSettings, open: Boolean, close: () -> Unit, onPick: (Episode) -> Unit) {
    val episodes = remember(show) { show.episodes.newestFirst() }
    fun Episode.on() = playing != null && season == playing.season && number == playing.number
    val start = episodes.indexOfFirst { it.on() }.coerceAtLeast(0)
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    val holds by rememberUpdatedState(open)
    Column(
        Modifier.fillMaxHeight().width(420.dp).background(TvColors.Panel.copy(alpha = 0.96f))
            .focusProperties { onExit = { if (holds) cancelFocusChange() } }.focusGroup(),
    ) {
        Text("Episodes", Modifier.padding(start = 24.dp, top = 30.dp), style = MaterialTheme.typography.titleLarge)
        Text(
            "Hold OK to mark one as watched or not watched", Modifier.padding(start = 24.dp, top = 2.dp, bottom = 8.dp),
            style = MaterialTheme.typography.bodyMedium, color = TvColors.TextQuiet,
        )
        LazyColumn(
            // One newer episode peeks in above, to show there's more that way.
            state = rememberLazyListState((start - 1).coerceAtLeast(0)),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            itemsIndexed(episodes, key = { _, it -> it.season * 100_000 + it.number }) { index, episode ->
                Column {
                    if (show.seasons.size > 1 && (index == 0 || episodes[index - 1].season != episode.season)) {
                        Text(
                            if (episode.season == 0) "Specials" else "Season ${episode.season}",
                            Modifier.padding(start = 10.dp, top = if (index == 0) 2.dp else 14.dp, bottom = 6.dp),
                            style = MaterialTheme.typography.titleSmall, color = TvColors.TextQuiet,
                        )
                    }
                    Row(episode, episode.on(), settings, if (index == start) Modifier.focusRequester(first) else Modifier) {
                        if (episode.on()) close() else onPick(episode)
                    }
                }
            }
        }
    }
}

@Composable
private fun Row(episode: Episode, on: Boolean, settings: TeleplexSettings, modifier: Modifier, onClick: () -> Unit) =
    PlayerSurface(onClick, RoundedCornerShape(12.dp), Color.Transparent, modifier.fillMaxWidth(), 1f,
        onHold = if (on) null else ({ settings.setSeen(episode.files.map { it.key }, episode.files.none { settings.seen(it.key) }) }),
    ) {
        val revision by settings.revision.collectAsState()
        val file = episode.files.first()
        val progress = remember(episode, revision) { episode.files.maxOf { settings.progress(it.key) } }
        val seen = remember(episode, revision) { episode.files.any { settings.seen(it.key) } }
        Row(Modifier.padding(7.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(118.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(TvColors.Haze)) {
                SharpStill(file, Modifier.fillMaxSize(), make = false)
                if (progress > 0f) ProgressLine(progress, Modifier.align(Alignment.BottomCenter).padding(5.dp), TvColors.GarnetBright)
            }
            Column {
                Text(
                    episode.name.ifEmpty { null }?.let { "${episode.number}. $it" } ?: if (episode.season == 0) "Special ${episode.number}" else "Episode ${episode.number}",
                    style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    piped(if (on) "Playing now" else if (progress == 0f && seen) "Watched" else null, ago(file.dateSec)),
                    style = MaterialTheme.typography.bodyMedium, color = quiet(), maxLines = 1,
                )
            }
        }
    }
