package dev.teleplex.app.player

import dev.teleplex.app.library.FrameSource
import dev.teleplex.app.telegram.TdRequests
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.TdApi

/** Fetches only the parts of a Telegram video that one picture needs, then deletes them. */
class TelegramFrameSource(
    private val requests: TdRequests,
    private val fileId: Int,
    /** Something else is using the file, so it has to stay. */
    private val busy: () -> Boolean,
    /** The bandwidth is needed for something better. */
    private val stop: () -> Boolean = { false },
) : FrameSource {
    private val reader = TelegramFileReader(requests, fileId, stallMs = 15_000, window = WINDOW, priority = 1)
    override val size: Long = reader.open(0)
    private var at = 0L
    private val stretches = HashSet<Long>()
    private val deadline = System.nanoTime() + LIMIT_NS

    override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        if (busy() || stop()) throw IOException("Something is playing")
        if (System.nanoTime() > deadline) throw IOException("Took too long")
        stretches += position / WINDOW
        if (stretches.size > MAX_STRETCHES) throw IOException("Needs too much of the video")
        if (position != at) reader.open(position)
        val read = reader.read(buffer, offset, length)
        at = position + maxOf(read, 0)
        return read
    }

    override fun close() {
        reader.close()
        if (busy()) return
        runBlocking {
            runCatching { requests.call(TdApi.CancelDownloadFile(fileId, false)) }
            runCatching { requests.call(TdApi.DeleteFile(fileId)) }
        }
    }

    private companion object {
        const val WINDOW = 1L shl 20
        /** Up to 24 MB for one picture. */
        const val MAX_STRETCHES = 24
        const val LIMIT_NS = 60_000_000_000L
    }
}
