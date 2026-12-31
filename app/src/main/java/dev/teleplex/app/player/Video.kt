package dev.teleplex.app.player

import android.net.Uri
import android.os.StatFs
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem as PlayerItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.FileDataSource
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import dev.teleplex.app.telegram.Telegram
import dev.teleplex.app.ui.media.MediaItem
import dev.teleplex.app.ui.media.MediaVersion
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi

/** Where one version of a video comes from. */
sealed interface Media {
    /** Already on the TV. */
    data class Local(val file: File) : Media
    data class Stream(val fileId: Int) : Media
    /** A smaller version Telegram made: a playlist that points into one file. */
    data class Playlist(val version: MediaVersion) : Media
}

/** One entry in the player's quality list. */
data class Version(val label: String, val detail: String, val media: Media)

/** Something to play, in every quality it comes in, best first. */
data class Video(
    val title: String,
    val detail: String,
    val versions: List<Version>,
    val start: Int = 0,
    /** Every copy's key, so stopping in one quality resumes in another. */
    val keys: List<String>,
    val durationSec: Int = 0,
    val audio: Boolean = false,
    /** The cover, for audio. */
    val cover: MediaItem? = null,
)

/** What a message offers: the file as it was sent, then the smaller versions Telegram made of it. */
fun MediaItem.playerVersions(label: String = "", detail: String = ""): List<Version> {
    val height = minOf(width, height)
    val name = label.ifEmpty { if (height > 0) "${height}p" else "Original" }
    val smaller = versions.filter { (height == 0 || it.height < height) && decodes(it.codec) }
        .sortedByDescending { it.height }.distinctBy { it.height }
        .map { Version("${it.height}p", "Smaller, from Telegram", Media.Playlist(it)) }
    return listOf(Version(name, detail, Media.Stream(fileId))) + smaller
}

/** Whether this TV can play a codec, by Telegram's name for it. */
@OptIn(UnstableApi::class)
private fun decodes(codec: String): Boolean {
    val type = when (codec.lowercase()) {
        "h264", "avc" -> MimeTypes.VIDEO_H264
        "h265", "hevc" -> MimeTypes.VIDEO_H265
        "av1", "av01" -> MimeTypes.VIDEO_AV1
        "vp9" -> MimeTypes.VIDEO_VP9
        else -> return false
    }
    return try {
        MediaCodecUtil.getDecoderInfos(type, false, false).any { it.hardwareAccelerated }
    } catch (e: MediaCodecUtil.DecoderQueryException) {
        false
    }
}

/** Turns versions into something ExoPlayer can read, and cleans up after them. */
@OptIn(UnstableApi::class)
internal class Streams(private val telegram: Telegram, private val keep: () -> Boolean) {
    private val folder = telegram.client.filesPath

    fun source(media: Media): MediaSource {
        media.fileId?.let { playing[it] = this }
        if (media is Media.Local) {
            return DefaultMediaSourceFactory(FileDataSource.Factory()).createMediaSource(PlayerItem.fromUri(Uri.fromFile(media.file)))
        }
        val stream = TelegramDataSource.Stream(
            playlistVideos = if (media is Media.Playlist) mapOf(media.version.id to media.version.videoFileId) else emptyMap(),
            lowSpace = { free() < LOW_BYTES },
            keep = keep,
        )
        val item = when (media) {
            is Media.Playlist -> PlayerItem.Builder().setUri(TelegramDataSource.uri(media.version.playlistFileId))
                .setMimeType(MimeTypes.APPLICATION_M3U8).build()
            else -> PlayerItem.fromUri(TelegramDataSource.uri(media.fileId ?: 0))
        }
        return DefaultMediaSourceFactory(TelegramDataSource.Factory(telegram.client, stream)).createMediaSource(item)
    }

    /** Stops the transfer. A streamed video leaves nothing behind, unless it's also being saved. */
    fun release(media: Media) {
        val fileId = media.fileId ?: return
        playing.remove(fileId, this)
        CoroutineScope(Dispatchers.Default).launch {
            if (keep() || playing.containsKey(fileId)) return@launch
            telegram.client.callOrNull(TdApi.CancelDownloadFile(fileId, false))
            telegram.client.callOrNull(TdApi.DeleteFile(fileId))
        }
    }

    private fun free(): Long = try {
        StatFs(folder).availableBytes
    } catch (e: IllegalArgumentException) {
        Long.MAX_VALUE
    }

    private val Media.fileId: Int?
        get() = when (this) {
            is Media.Local -> null
            is Media.Stream -> fileId
            is Media.Playlist -> version.videoFileId
        }

    private companion object {
        const val LOW_BYTES = 500L shl 20
        /** The same video can be opened again before the last player has cleaned up. */
        val playing = ConcurrentHashMap<Int, Streams>()
    }
}
