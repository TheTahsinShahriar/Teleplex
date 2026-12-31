package dev.teleplex.app.ui.stream

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.R
import dev.teleplex.app.library.Download
import dev.teleplex.app.library.Downloads
import dev.teleplex.app.library.Title
import dev.teleplex.app.library.VideoFile
import dev.teleplex.app.library.piped
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.ui.common.Art
import dev.teleplex.app.ui.common.PillButton
import dev.teleplex.app.ui.media.formatSize
import dev.teleplex.app.ui.theme.TvColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a download is called in the list and in its file's index. */
internal fun Title.downloadName(file: VideoFile): String {
    val episode = episodes.firstOrNull { episode -> episode.files.any { it.key == file.key } } ?: return name
    return piped(name, if (episode.season == 0) "Special ${episode.number}" else "S${episode.season} E${episode.number}")
}

internal fun Title.playableFor(key: String): Playable? {
    episodes.forEach { episode -> episode.files.firstOrNull { it.key == key }?.let { return playable(episode, it) } }
    return files.firstOrNull { it.key == key }?.let { playable(it) }
}

@Composable
internal fun DownloadsTab(titles: List<Title>, downloads: Downloads, settings: TeleplexSettings, onPlay: (Title, Playable) -> Unit) {
    val all by downloads.all.collectAsStateWithLifecycle()
    val done = all.values.count { it.done }
    val free by produceState(0L, done) { value = withContext(Dispatchers.IO) { downloads.freeBytes() } }
    val owners = remember(titles, all.keys) {
        titles.flatMap { title -> title.allFiles.filter { it.key in all }.map { it.key to title } }.toMap()
    }
    if (all.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Art(R.drawable.art_downloads, 200.dp, Modifier.padding(bottom = 10.dp))
                Text("No downloads yet", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "Open a movie or series and choose Download to watch it later without waiting.",
                    style = MaterialTheme.typography.bodyLarge, color = TvColors.TextQuiet,
                )
            }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Text("Downloads", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 28.dp, top = 28.dp))
        Text(
            listOf(formatSize(all.values.sumOf { it.bytes }).let { if (it.isEmpty()) "" else "$it used" }, "${formatSize(free)} free")
                .filter { it.isNotEmpty() }.joinToString(" | "),
            style = MaterialTheme.typography.bodyMedium, color = TvColors.TextQuiet, modifier = Modifier.padding(start = 28.dp, top = 2.dp, bottom = 8.dp),
        )
        LazyColumn(
            Modifier.fillMaxSize().focusRestorer(),
            contentPadding = PaddingValues(start = 22.dp, end = 40.dp, top = 4.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(all.values.toList(), key = { it.key }) { item ->
                val title = owners[item.key]
                val play = title?.playableFor(item.key)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    FileRow(
                        play?.file, item.name,
                        piped(item.label, formatSize(item.bytes)),
                        (item.state as? Download.State.Working)?.fraction ?: settings.progress(item.key),
                        {
                            if (item.state is Download.State.Failed) downloads.add(listOf(item.key to item.name))
                            else if (title != null && play != null) onPlay(title, play)
                        },
                        Modifier.weight(1f), thumb = 132.dp,
                    )
                    PillButton(if (item.done) "Delete" else "Cancel", { downloads.remove(listOf(item.key)) })
                }
            }
        }
    }
}
