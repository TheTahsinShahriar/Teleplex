package dev.teleplex.app.ui.stream

import dev.teleplex.app.ui.common.SpotCard
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import dev.teleplex.app.library.LibraryCore
import dev.teleplex.app.library.Title
import dev.teleplex.app.library.VideoFile
import dev.teleplex.app.telegram.TeleplexSettings.Key
import dev.teleplex.app.ui.common.LampSurface
import dev.teleplex.app.ui.common.ProgressLine
import dev.teleplex.app.ui.common.TelegramImage
import dev.teleplex.app.ui.common.quiet
import dev.teleplex.app.ui.media.MiniThumb
import dev.teleplex.app.ui.theme.TvColors
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val LocalLibrary = staticCompositionLocalOf<LibraryCore> { error("No library") }

/** A picture from a message, looked up when it's first shown. */
@Composable
fun MessageImage(chatId: Long, messageId: Long, mini: MiniThumb?, modifier: Modifier = Modifier) {
    val library = LocalLibrary.current
    val fileId by produceState(0, chatId, messageId) {
        value = library.resolve(chatId, messageId)?.posterFileId ?: 0
    }
    TelegramImage(fileId, mini, modifier)
}

@Composable
fun Still(file: VideoFile, modifier: Modifier = Modifier) = MessageImage(file.chatId, file.messageId, file.mini, modifier)

/** The same picture, replaced by a sharp frame of the video once there is one. */
@Composable
fun SharpStill(file: VideoFile, modifier: Modifier = Modifier, /** Off in long lists, which only use what's there. */ make: Boolean = true) {
    val library = LocalLibrary.current
    val made by library.frames.made.collectAsStateWithLifecycle()
    val frame by produceState<File?>(null, file.key, made) {
        if (library.settings[Key.SHARP_STILLS]) value = withContext(Dispatchers.IO) { if (make) library.frames.get(file) else library.frames.ready(file) }
    }
    Box(modifier) {
        if (frame == null) Still(file, Modifier.fillMaxSize())
        else AsyncImage(frame, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** The show's own lettering, in place of its name. */
@Composable
fun Logo(title: Title, modifier: Modifier = Modifier, alignment: Alignment = Alignment.BottomStart) {
    AsyncImage(LocalLibrary.current.covers.file(title.logo), title.name, modifier, alignment = alignment, contentScale = ContentScale.Fit)
}

/** The logo in the corner of a card, over a shadow that keeps it readable. */
@Composable
private fun BoxScope.CornerLogo(title: Title) {
    Box(Modifier.fillMaxSize().background(CornerShade))
    Logo(title, Modifier.align(Alignment.BottomStart).padding(8.dp).fillMaxWidth(0.42f).fillMaxHeight(0.42f))
}

private val CornerShade = Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.7f))

/** A flat picture for a title: the person's own cover, else a frame of the video. */
@Composable
fun CardPicture(title: Title, file: VideoFile, modifier: Modifier = Modifier) {
    val library = LocalLibrary.current
    val standing by produceState<Boolean?>(null, title.cover) {
        value = if (title.cover.isEmpty()) null else withContext(Dispatchers.IO) { library.covers.portrait(title.cover) }
    }
    Box(modifier.background(ground(title))) {
        if (title.cover.isEmpty() || standing == true) SharpStill(file, Modifier.fillMaxSize())
        if (title.cover.isNotEmpty() && standing != null) {
            // A standing poster stays whole, over a dimmed frame.
            if (standing == true) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)))
            AsyncImage(
                library.covers.file(title.cover), null, Modifier.fillMaxSize(),
                contentScale = if (standing == true) ContentScale.Fit else ContentScale.Crop,
            )
            if (title.logo.isNotEmpty() && standing == false) CornerLogo(title)
        }
    }
}

/** Deep, distinct grounds for titles that have no poster of their own. */
private val Grounds = listOf(0xFF4A1020, 0xFF123B3A, 0xFF3A2A10, 0xFF1C2B4F, 0xFF3B1846, 0xFF24401F, 0xFF4B2412, 0xFF2B2B33).map(::Color)

internal fun ground(title: Title): Color = Grounds[Math.floorMod(title.name.hashCode(), Grounds.size)]

/** Width over height of every poster, by the person's choice. */
val LibraryCore.posterShape: Float get() = if (settings[Key.WIDE_POSTERS]) 16f / 9f else 2f / 3f

/** The title's cover: the person's own, else a poster from Telegram, else its name set over a frame of the video. */
@Composable
fun Poster(title: Title, modifier: Modifier = Modifier) {
    val library = LocalLibrary.current
    val wide = library.settings[Key.WIDE_POSTERS]
    // A standing poster would lose most of itself in a flat card, so a frame of the video stands in.
    val art = title.art.takeUnless { wide && it?.portrait == true }
    Box(modifier.background(ground(title))) {
        when {
            title.cover.isNotEmpty() -> {
                // A film poster has its name on it already; a flat picture may not.
                val standing by produceState<Boolean?>(null, title.cover) {
                    value = withContext(Dispatchers.IO) { library.covers.portrait(title.cover) }
                }
                AsyncImage(
                    library.covers.file(title.cover), null, Modifier.fillMaxSize(),
                    // A flat picture fills a flat card: only a sliver of its sides is lost.
                    contentScale = if (library.settings[Key.FIT_COVERS] && !(wide && standing == false)) ContentScale.Fit else ContentScale.Crop,
                )
                if (title.logo.isNotEmpty()) CornerLogo(title)
                else if (standing == false) {
                    Box(Modifier.fillMaxSize().background(CornerShade))
                    Text(
                        title.name, Modifier.align(Alignment.BottomStart).padding(10.dp),
                        style = MaterialTheme.typography.titleSmall, color = TvColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            art != null && art.portrait -> MessageImage(art.chatId, art.messageId, art.mini, Modifier.fillMaxSize())
            else -> {
                // Long words would break in the middle at the larger size.
                val small = title.name.length > 24 || title.name.split(' ').any { it.length > 8 } && !wide
                val picture = if (wide) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(1f)
                if (art != null) MessageImage(art.chatId, art.messageId, art.mini, picture) else SharpStill(title.still, picture)
                val ground = ground(title)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient((if (wide) 0.3f else 0.15f) to Color.Transparent, (if (wide) 1f else 0.62f) to ground)))
                Text(
                    title.name,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = if (small) 14.sp else 18.sp,
                        lineHeight = if (small) 17.sp else 21.sp,
                    ),
                    color = TvColors.Text,
                    maxLines = if (wide) 2 else 5,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
                )
            }
        }
    }
}

@Composable
fun PosterCard(
    title: Title,
    onOpen: (Title, FocusRequester) -> Unit,
    modifier: Modifier = Modifier,
    progress: Float = 0f,
    onHold: ((Title, FocusRequester) -> Unit)? = null,
) {
    val self = remember { FocusRequester() }
    SpotCard({ onOpen(title, self) }, onHold?.let { { it(title, self) } }, modifier.focusRequester(self)) {
        Box(Modifier.fillMaxWidth().aspectRatio(LocalLibrary.current.posterShape)) {
            Poster(title, Modifier.fillMaxSize())
            if (progress > 0f) {
                ProgressLine(progress, Modifier.align(Alignment.BottomCenter).padding(6.dp), TvColors.Garnet)
            }
        }
    }
}

/** A wide row with a frame on the left, for episodes and copies. */
@Composable
fun FileRow(
    file: VideoFile?,
    name: String,
    detail: String,
    progress: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onHold: (() -> Unit)? = null,
    thumb: Dp = 118.dp,
) {
    LampSurface(onClick, modifier.fillMaxWidth(), onHold = onHold) {
        androidx.compose.foundation.layout.Row(
            Modifier.padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(thumb).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(TvColors.Haze)) {
                if (file != null) SharpStill(file, Modifier.fillMaxSize(), make = false)
                if (progress > 0f) ProgressLine(progress, Modifier.align(Alignment.BottomCenter).padding(5.dp), TvColors.Garnet)
            }
            Column {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (detail.isNotEmpty()) {
                    Text(detail, style = MaterialTheme.typography.bodyMedium, color = quiet(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
