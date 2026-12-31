package dev.teleplex.app.library

import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A video's bytes, from any position, for as long as it stays open. */
interface FrameSource : AutoCloseable {
    val size: Long
    /** Reads at least one byte, or returns -1 at the end. Throws [IOException] once it has read too much. */
    fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int
}

/**
 * Sharp pictures for the cards, taken from the videos themselves, since Telegram's own thumbnails are tiny.
 * One at a time and never during playback: a TV has little bandwidth and few video decoders to spare.
 */
class Frames(
    private val dir: File,
    scope: CoroutineScope,
    private val playing: StateFlow<String?>,
    private val local: (String) -> File?,
    private val open: suspend (VideoFile) -> FrameSource?,
) {
    /** What's on screen now asks last, so the newest request goes first. */
    private val waiting = ArrayDeque<VideoFile>()
    private val pending = MutableStateFlow(0)
    private val failed: MutableSet<String> = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val _made = MutableStateFlow(0)
    /** Counts up with every new picture. */
    val made: StateFlow<Int> = _made

    init {
        scope.launch(Dispatchers.IO) {
            while (true) {
                pending.first { it > 0 }
                playing.first { it == null }
                val file = synchronized(waiting) { waiting.removeLastOrNull().also { pending.value = waiting.size } } ?: continue
                if (file(file.key).isFile) continue
                // A video this TV can't take a picture of is not worth trying again until the next start.
                if (make(file)) _made.value++ else if (playing.value != null) get(file) else failed += file.key
                delay(300)
            }
        }
    }

    private fun file(key: String) = File(dir, key.replace(':', '_') + ".jpg")

    /** The picture, if it's already there. */
    fun ready(video: VideoFile): File? = file(video.key).takeIf { it.isFile }

    /** The picture if there is one, else null while it's being made. */
    fun get(video: VideoFile): File? {
        file(video.key).takeIf { it.isFile }?.let { return it }
        if (video.key !in failed) synchronized(waiting) {
            waiting.removeAll { it.key == video.key }
            waiting += video
            while (waiting.size > MAX_WAITING) waiting.removeFirst()
            pending.value = waiting.size
        }
        return null
    }

    private suspend fun make(video: VideoFile): Boolean {
        val retriever = MediaMetadataRetriever()
        var source: FrameSource? = null
        try {
            val saved = local(video.key)
            if (saved != null) {
                retriever.setDataSource(saved.path)
            } else {
                source = open(video) ?: return false
                retriever.setDataSource(Reader(source))
            }
            val length = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
                ?: (video.durationSec * 1000L)
            // Past the titles, but early enough to give nothing away. Fades to black get a second try.
            val picture = listOf(0.12, 0.2).firstNotNullOfOrNull { at -> retriever.frame((length * at * 1000).toLong())?.takeIf { !it.dark() } } ?: return false
            dir.mkdirs()
            val part = File(dir, "part")
            part.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 82, it) }
            trim()
            return part.renameTo(file(video.key))
        } catch (e: IOException) {
            Log.i(TAG, "No picture: ${e.message}")
        } catch (e: RuntimeException) {
            // The retriever's way of saying it can't read the file.
            Log.i(TAG, "No picture: ${e.message}")
        } catch (e: OutOfMemoryError) {
            Log.i(TAG, "No picture: out of memory")
        } finally {
            runCatching { retriever.release() }
            runCatching { source?.close() }
        }
        return false
    }

    private fun MediaMetadataRetriever.frame(us: Long): Bitmap? {
        if (Build.VERSION.SDK_INT >= 27) return getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, WIDTH, HEIGHT)
        val whole = getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
        val scale = minOf(1f, WIDTH / whole.width.toFloat())
        return Bitmap.createScaledBitmap(whole, (whole.width * scale).toInt().coerceAtLeast(1), (whole.height * scale).toInt().coerceAtLeast(1), true)
    }

    private fun Bitmap.dark(): Boolean {
        val tiny = Bitmap.createScaledBitmap(this, 16, 9, true)
        var light = 0
        for (y in 0 until 9) for (x in 0 until 16) tiny.getPixel(x, y).let { light += (it shr 16 and 255) + (it shr 8 and 255) + (it and 255) }
        return light / (16 * 9 * 3) < 14
    }

    private fun trim() {
        val all = dir.listFiles().orEmpty()
        if (all.size > MAX_KEPT) all.sortedBy { it.lastModified() }.take(all.size - MAX_KEPT).forEach { it.delete() }
    }

    fun clear() {
        synchronized(waiting) { waiting.clear(); pending.value = 0 }
        failed.clear()
        dir.listFiles()?.forEach { it.delete() }
    }

    private class Reader(private val source: FrameSource) : MediaDataSource() {
        override fun getSize(): Long = source.size
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int =
            if (size == 0) 0 else if (position >= source.size) -1 else source.read(position, buffer, offset, size)
        // Whoever opened the source closes it.
        override fun close() = Unit
    }

    private companion object {
        const val TAG = "Teleplex"
        const val WIDTH = 1280
        const val HEIGHT = 720
        const val MAX_WAITING = 24
        const val MAX_KEPT = 250
    }
}
