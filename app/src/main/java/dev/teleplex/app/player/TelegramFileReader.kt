package dev.teleplex.app.player

import dev.teleplex.app.telegram.TdException
import dev.teleplex.app.telegram.TdRequests
import java.io.Closeable
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.TdApi

/**
 * Reads a Telegram file from any position while TDLib is still downloading it, blocking
 * until the bytes arrive. Reading elsewhere moves the download there.
 *
 * Unless [keep] says the file is being saved, only the next stretch is fetched, and when the TV runs
 * low on space what was already watched is dropped. So a film can be bigger than the free space.
 */
class TelegramFileReader(
    private val requests: TdRequests,
    private val fileId: Int,
    private val pollMs: Long = 120,
    private val stallMs: Long = 45_000,
    private val window: Long = 64L shl 20,
    private val lowSpace: () -> Boolean = { false },
    private val keep: () -> Boolean = { false },
    private val priority: Int = 32,
) : Closeable {

    private var file: RandomAccessFile? = null
    private var openPath = ""
    private var position = 0L
    /** Bytes known to be on disk from [position] on. */
    private var ready = 0L
    private var size = 0L
    /** Where the stretch asked for ends. */
    private var goal = Long.MAX_VALUE

    /** Moves to a position and returns the file's size, or 0 when Telegram doesn't know it. */
    fun open(at: Long): Long {
        val info = request(TdApi.GetFile(fileId))
        position = at
        ready = 0
        size = if (info.size > 0) info.size else info.expectedSize
        if (!info.local.isDownloadingCompleted && (size == 0L || at < size)) startDownload()
        return size
    }

    /** Reads at least one byte, or returns -1 at the end of the file. */
    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (ready <= 0 && !awaitData()) return -1
        val source = file ?: throw IOException("File not open")
        source.seek(position)
        val read = source.read(buffer, offset, minOf(length.toLong(), ready).toInt())
        if (read < 0) throw IOException("Downloaded data went missing")
        position += read
        ready -= read
        // Asks for more while half of the stretch is still ahead, so playback never catches up with it.
        if (goal < size && position > goal - window / 2) startDownload()
        return read
    }

    private fun startDownload() {
        val whole = keep()
        if (!whole && lowSpace() && request(TdApi.GetFile(fileId)).local.downloadedSize > window * 2) {
            close()
            ready = 0
            request(TdApi.CancelDownloadFile(fileId, false))
            request(TdApi.DeleteFile(fileId))
        }
        goal = if (whole) Long.MAX_VALUE else position + window
        request(TdApi.DownloadFile(fileId, priority, position, if (whole) 0 else window, false))
    }

    /** Waits for bytes at [position]. Returns false at the end of the file. */
    private fun awaitData(): Boolean {
        var idleSince = System.nanoTime()
        var lastSize = -1L
        while (true) {
            val info = request(TdApi.GetFile(fileId))
            val local = info.local
            if (local.isDownloadingCompleted) {
                openFile(local.path)
                ready = (file?.length() ?: 0L) - position
                return ready > 0
            }
            if (info.size in 1..position) return false
            val prefix = request(TdApi.GetFileDownloadedPrefixSize(fileId, position)).size
            if (prefix > 0 && !local.path.isNullOrEmpty()) {
                openFile(local.path)
                ready = prefix
                return true
            }
            if (local.downloadedSize != lastSize) {
                lastSize = local.downloadedSize
                idleSince = System.nanoTime()
            } else if ((System.nanoTime() - idleSince) / 1_000_000 > stallMs) {
                throw IOException("Download stalled")
            }
            // Something else may have stopped the download or moved it away from here.
            val elsewhere = local.downloadOffset > position ||
                local.downloadOffset + local.downloadedPrefixSize < position
            if (!local.isDownloadingActive || elsewhere) startDownload()
            try {
                Thread.sleep(pollMs)
            } catch (e: InterruptedException) {
                throw InterruptedIOException()
            }
        }
    }

    /** TDLib renames the file when it completes, so the path can change mid-read. */
    private fun openFile(path: String) {
        if (file != null && path == openPath) return
        close()
        file = try {
            RandomAccessFile(path, "r")
        } catch (e: FileNotFoundException) {
            throw IOException("Downloaded file is missing", e)
        }
        openPath = path
    }

    private fun <T : TdApi.Object> request(function: TdApi.Function<T>): T = try {
        runBlocking { requests.call(function) }
    } catch (e: TdException) {
        throw IOException("Telegram: ${e.message}", e)
    } catch (e: InterruptedException) {
        throw InterruptedIOException()
    }

    override fun close() {
        openPath = ""
        file?.close()
        file = null
    }
}
