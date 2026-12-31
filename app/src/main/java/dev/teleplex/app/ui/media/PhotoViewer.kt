package dev.teleplex.app.ui.media

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.ui.common.TelegramImage
import dev.teleplex.app.ui.common.TvIcon
import dev.teleplex.app.ui.theme.TvColors

/** Full-screen photos. Left and Right move between them, OK hides the caption, Down opens details. */
@Composable
fun PhotoViewer(photos: List<MediaItem>, start: Int, onDetails: (MediaItem) -> Unit) {
    var index by remember { mutableIntStateOf(start) }
    var caption by remember { mutableStateOf(true) }
    val focus = remember { FocusRequester() }
    val photo = photos[index]
    LaunchedEffect(Unit) { focus.requestFocus() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> { if (index > 0) index--; true }
                    Key.DirectionRight -> { if (index < photos.lastIndex) index++; true }
                    Key.DirectionDown -> { onDetails(photo); true }
                    Key.DirectionCenter, Key.Enter -> { caption = !caption; true }
                    else -> false
                }
            }
            .focusable(),
    ) {
        Box(Modifier.align(Alignment.Center)) { TvIcon(MediaKind.PHOTO.icon, 72.dp, TvColors.Haze) }
        TelegramImage(photo.fileId, photo.miniThumb, Modifier.fillMaxSize(), ContentScale.Fit, photo.title)
        if (caption) {
            Column(
                Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                    .padding(start = 48.dp, end = 48.dp, top = 48.dp, bottom = 28.dp),
            ) {
                Text(photo.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    if (photos.size > 1) "${photo.chatTitle} | ${index + 1} of ${photos.size}. Press Down to save." else "${photo.chatTitle}. Press Down to save.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvColors.TextQuiet,
                )
            }
        }
    }
}
