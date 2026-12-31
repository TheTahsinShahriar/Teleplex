package dev.teleplex.app.ui.common

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import dev.teleplex.app.telegram.FileStore
import dev.teleplex.app.ui.media.MiniThumb
import io.nayuki.qrcodegen.QrCode
import java.io.File

/** Where images come from; null in the debug preview. */
val LocalFiles = staticCompositionLocalOf<FileStore?> { null }

/** A Telegram image: the blurred preview that came with the message, then the real thing. */
@Composable
fun TelegramImage(
    fileId: Int,
    mini: MiniThumb?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    description: String? = null,
) {
    val files = LocalFiles.current
    val path by produceState(files?.cachedPath(fileId), fileId) {
        value = files?.path(fileId)
    }
    val blurred = remember(mini) {
        mini?.let { BitmapFactory.decodeByteArray(it.bytes, 0, it.bytes.size) }?.asImageBitmap()
    }
    Box(modifier) {
        if (blurred != null) {
            Image(blurred, null, Modifier.fillMaxSize(), contentScale = contentScale, filterQuality = FilterQuality.High)
        }
        path?.let {
            AsyncImage(File(it), description, Modifier.fillMaxSize(), contentScale = contentScale)
        }
    }
}

private val AvatarColors = listOf(0xFF6C6AB8, 0xFF7A4FA3, 0xFF4F7F9E, 0xFFA65B78, 0xFF5C78B5, 0xFF8A5F9C).map(::Color)

@Composable
fun Avatar(title: String, id: Long, photoFileId: Int, mini: MiniThumb?, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(CircleShape).background(AvatarColors[Math.floorMod(id, AvatarColors.size.toLong()).toInt()]),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            initials(title),
            style = if (size >= 40.dp) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelSmall,
            color = Color.White,
        )
        if (photoFileId != 0) TelegramImage(photoFileId, mini, Modifier.fillMaxSize())
    }
}

/** Up to two initials, keeping emoji and other surrogate pairs whole. */
internal fun initials(title: String): String = title.split(' ')
    .mapNotNull { word ->
        val first = word.firstOrNull() ?: return@mapNotNull null
        if (first.isLetterOrDigit() || first.isSurrogate()) word.substring(0, word.offsetByCodePoints(0, 1)).uppercase()
        else null
    }
    .take(2).joinToString("").ifEmpty { "#" }

/** A QR code on white with the quiet zone scanners need. */
@Composable
fun QrImage(content: String, size: Dp, modifier: Modifier = Modifier) {
    val bitmap = remember(content) {
        val qr = QrCode.encodeText(content, QrCode.Ecc.MEDIUM)
        val side = qr.size + 2 * QUIET_ZONE
        val pixels = IntArray(side * side) { i ->
            if (qr.getModule(i % side - QUIET_ZONE, i / side - QUIET_ZONE)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Image(bitmap, "QR code", modifier.size(size), filterQuality = FilterQuality.None)
}

private const val QUIET_ZONE = 4
