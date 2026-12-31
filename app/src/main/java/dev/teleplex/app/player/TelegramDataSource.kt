package dev.teleplex.app.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import dev.teleplex.app.telegram.TdRequests
import java.io.IOException

/** Feeds ExoPlayer from a [TelegramFileReader], so playback starts before the download ends. */
@UnstableApi
class TelegramDataSource(private val requests: TdRequests, private val stream: Stream) : BaseDataSource(/* isNetwork = */ true) {

    /** What the reader needs to know about the TV, and which file each video id in a playlist stands for. */
    class Stream(
        val playlistVideos: Map<Long, Int> = emptyMap(),
        val lowSpace: () -> Boolean = { false },
        val keep: () -> Boolean = { false },
    )

    class Factory(private val requests: TdRequests, private val stream: Stream) : DataSource.Factory {
        override fun createDataSource(): DataSource = TelegramDataSource(requests, stream)
    }

    private var uri: Uri? = null
    private var reader: TelegramFileReader? = null
    private var remaining = UNKNOWN
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        // Telegram's playlists name the video as "mtproto:" and its id.
        val fileId = if (dataSpec.uri.scheme == "mtproto") {
            dataSpec.uri.schemeSpecificPart.trimStart('/').toLongOrNull()?.let(stream.playlistVideos::get)
        } else {
            dataSpec.uri.lastPathSegment?.toIntOrNull()
        } ?: throw IOException("Bad media address")
        val size = TelegramFileReader(requests, fileId, lowSpace = stream.lowSpace, keep = stream.keep).also { reader = it }.open(dataSpec.position)
        if (size > 0 && dataSpec.position > size) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        remaining = when {
            dataSpec.length != UNKNOWN -> dataSpec.length
            size > 0 -> size - dataSpec.position
            else -> UNKNOWN
        }
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val source = reader ?: throw IOException("Not open")
        val wanted = if (remaining == UNKNOWN) length else minOf(length.toLong(), remaining).toInt()
        val read = source.read(buffer, offset, wanted)
        if (read < 0) return C.RESULT_END_OF_INPUT
        if (remaining != UNKNOWN) remaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        try {
            reader?.close()
        } finally {
            reader = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    companion object {
        private const val UNKNOWN = C.LENGTH_UNSET.toLong()

        fun uri(fileId: Int): Uri = Uri.parse("telegram://file/$fileId")
    }
}
