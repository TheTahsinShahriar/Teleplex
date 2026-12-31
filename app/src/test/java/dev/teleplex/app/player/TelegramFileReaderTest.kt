package dev.teleplex.app.player

import dev.teleplex.app.telegram.TdException
import dev.teleplex.app.telegram.TdRequests
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.drinkless.tdlib.TdApi

/** Behaves like TDLib's downloader: fills the file in steps from the last requested offset. */
private class FakeDownloads(val content: ByteArray, val step: Int, val stalled: Boolean = false) : TdRequests {
    private val partial = File.createTempFile("partial", null)
    private val finished = File(partial.path + ".done")
    private val have = BooleanArray(content.size)
    private var offset = 0
    private var active = false
    private var limit = 0
    var deletions = 0
    val requestedOffsets = mutableListOf<Long>()

    private fun prefix(from: Int): Int {
        var end = from
        while (end < have.size && have[end]) end++
        return end - from
    }

    private fun advance() {
        if (!active || stalled) return
        val start = offset + prefix(offset)
        val end = minOf(start + step, content.size, if (limit > 0) offset + limit else content.size)
        RandomAccessFile(partial, "rw").use { it.seek(start.toLong()); it.write(content, start, end - start) }
        have.fill(true, start, end)
        if (end == content.size || limit > 0 && end >= offset + limit) active = false
        if (have.all { it }) partial.copyTo(finished, overwrite = true).also { partial.delete() }
    }

    private fun file() = TdApi.File().apply {
        id = 1
        size = content.size.toLong()
        local = TdApi.LocalFile().apply {
            isDownloadingCompleted = have.all { it }
            path = if (isDownloadingCompleted) finished.path else partial.path
            isDownloadingActive = active
            downloadOffset = offset.toLong()
            downloadedPrefixSize = prefix(offset).toLong()
            downloadedSize = have.count { it }.toLong()
        }
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : TdApi.Object> call(function: TdApi.Function<T>): T = when (function) {
        is TdApi.GetFile -> file().also { advance() }
        is TdApi.DownloadFile -> {
            requestedOffsets += function.offset
            offset = function.offset.toInt()
            limit = function.limit.toInt()
            active = true
            file()
        }
        is TdApi.CancelDownloadFile -> TdApi.Ok().also { active = false }
        is TdApi.DeleteFile -> TdApi.Ok().also {
            deletions++
            have.fill(false)
            partial.delete()
        }
        is TdApi.GetFileDownloadedPrefixSize ->
            TdApi.FileDownloadedPrefixSize(prefix(function.offset.toInt()).toLong())
        else -> throw TdException(400, "unexpected")
    } as T

    fun delete() {
        partial.delete()
        finished.delete()
    }
}

class TelegramFileReaderTest {

    private val content = ByteArray(10_000) { (it * 31 % 251).toByte() }
    private var downloads = FakeDownloads(content, step = 700)

    @AfterTest
    fun cleanUp() = downloads.delete()

    private fun reader() = TelegramFileReader(downloads, 1, pollMs = 1, stallMs = 50)

    private fun TelegramFileReader.readAll(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(333)
        while (true) {
            val read = read(buffer, 0, buffer.size)
            if (read < 0) return out.toByteArray()
            out.write(buffer, 0, read)
        }
    }

    @Test
    fun readsWholeFileWhileItDownloadsAndMoves() = reader().use {
        assertEquals(10_000, it.open(0))
        assertContentEquals(content, it.readAll())
    }

    @Test
    fun seekingAheadMovesTheDownload() {
        reader().use {
            it.open(0)
            it.read(ByteArray(10), 0, 10)
        }
        reader().use {
            it.open(8_000)
            assertContentEquals(content.copyOfRange(8_000, 10_000), it.readAll())
        }
        assertTrue(8_000L in downloads.requestedOffsets)
        // The skipped middle still arrives when asked for.
        reader().use {
            it.open(0)
            assertContentEquals(content, it.readAll())
        }
    }

    @Test
    fun fetchesOnlyTheNextStretch() = TelegramFileReader(downloads, 1, pollMs = 1, stallMs = 50, window = 2_000).use {
        it.open(0)
        it.read(ByteArray(10), 0, 10)
        assertContentEquals(content.copyOfRange(10, content.size), it.readAll())
        assertTrue(downloads.requestedOffsets.size > 3)
        assertEquals(0, downloads.deletions)
    }

    @Test
    fun dropsWhatWasWatchedWhenSpaceIsLow() =
        TelegramFileReader(downloads, 1, pollMs = 1, stallMs = 50, window = 1_000, lowSpace = { true }).use {
            it.open(0)
            assertContentEquals(content, it.readAll())
            assertTrue(downloads.deletions > 0)
        }

    @Test
    fun openingAtTheEndReportsEndOfFile() = reader().use {
        it.open(10_000)
        assertEquals(-1, it.read(ByteArray(10), 0, 10))
    }

    @Test
    fun givesUpOnAStalledDownload() {
        downloads.delete()
        downloads = FakeDownloads(content, step = 700, stalled = true)
        reader().use {
            it.open(0)
            assertFailsWith<IOException> { it.read(ByteArray(10), 0, 10) }
        }
    }
}
