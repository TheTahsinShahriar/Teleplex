package dev.teleplex.app.ui.media

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.R
import dev.teleplex.app.telegram.SaveState
import dev.teleplex.app.ui.common.PillButton
import dev.teleplex.app.ui.common.ProgressLine
import dev.teleplex.app.ui.common.QrImage
import dev.teleplex.app.ui.common.TelegramImage
import dev.teleplex.app.ui.common.TvIcon
import dev.teleplex.app.ui.theme.TvColors
import java.text.DateFormat
import java.util.Date

/** One item up close: what it is, and what can be done with it. */
@Composable
fun MediaDetail(
    item: MediaItem,
    resumeAt: Long,
    save: SaveState?,
    onPlay: (fromStart: Boolean) -> Unit,
    onSave: () -> Unit,
    onOpenChat: () -> Unit,
) {
    val first = remember { FocusRequester() }
    val context = LocalContext.current
    var notice by remember { mutableStateOf<String?>(null) }
    val playable = item.kind == MediaKind.VIDEO || item.kind == MediaKind.AUDIO
    LaunchedEffect(item.key) { runCatching { first.requestFocus() } }

    Row(
        Modifier.fillMaxSize().background(TvColors.Night).padding(horizontal = 48.dp, vertical = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(36.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (item.kind == MediaKind.LINK) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                QrImage(item.url, 240.dp, Modifier.clip(RoundedCornerShape(16.dp)))
                Text("Scan to open on your phone", style = MaterialTheme.typography.bodyMedium, color = TvColors.TextQuiet)
            }
        } else {
            Box(
                Modifier.weight(1f).aspectRatio(16f / 9f).clip(RoundedCornerShape(20.dp)).background(TvColors.Dusk),
                contentAlignment = Alignment.Center,
            ) {
                TvIcon(item.kind.icon, 72.dp, TvColors.Ash)
                TelegramImage(item.posterFileId, item.miniThumb, Modifier.fillMaxSize())
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(item.title, style = MaterialTheme.typography.headlineMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(item.chatTitle, style = MaterialTheme.typography.titleMedium, color = TvColors.TextQuiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val facts = listOf(
                formatDuration(item.durationSec),
                formatSize(item.sizeBytes),
                if (item.dateSec > 0) DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.dateSec * 1000L)) else "",
            ).filter { it.isNotEmpty() }.joinToString(" | ")
            Text(facts, style = MaterialTheme.typography.bodyMedium, color = TvColors.TextQuiet)
            val description = if (item.kind == MediaKind.LINK) item.url else item.caption
            if (description.isNotEmpty() && description != item.title) {
                Text(description, style = MaterialTheme.typography.bodyMedium, maxLines = 5, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(12.dp))
            if (playable) {
                PillButton(
                    if (resumeAt > 0) "Resume at ${formatDuration((resumeAt / 1000).toInt())}" else "Play",
                    { onPlay(false) }, Modifier.focusRequester(first), R.drawable.ic_play, color = TvColors.Garnet,
                )
                if (resumeAt > 0) PillButton("Play from the start", { onPlay(true) })
            }
            if (item.kind == MediaKind.LINK) {
                PillButton("Open on this TV", {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, item.url.toUri()))
                    } catch (e: ActivityNotFoundException) {
                        notice = "No app on this TV can open the link. Scan the code with your phone instead."
                    }
                }, Modifier.focusRequester(first), R.drawable.ic_link, color = TvColors.Garnet)
            } else {
                PillButton(
                    when (save) {
                        is SaveState.Working -> "Saving, ${(save.fraction * 100).toInt()}%"
                        is SaveState.Done -> "Save again"
                        else -> "Save to this TV"
                    },
                    onSave,
                    if (playable) Modifier else Modifier.focusRequester(first),
                    R.drawable.ic_file,
                )
            }
            PillButton("Open chat", onOpenChat, icon = R.drawable.ic_chat)
            when (save) {
                is SaveState.Working -> ProgressLine(save.fraction, Modifier.fillMaxWidth(0.7f).padding(top = 6.dp))
                is SaveState.Done -> Text(save.where, style = MaterialTheme.typography.bodyMedium, color = TvColors.TextQuiet)
                is SaveState.Failed -> Text(save.reason, style = MaterialTheme.typography.bodyMedium, color = TvColors.Rose)
                null -> Unit
            }
            notice?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = TvColors.Rose) }
        }
    }
}
