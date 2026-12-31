package dev.teleplex.app.ui.media

/** What a media message contains. */
enum class MediaKind(val label: String) {
    VIDEO("Video"),
    PHOTO("Photo"),
    AUDIO("Audio"),
    FILE("File"),
    LINK("Link"),
}

/** The shelves on the Media screen. */
enum class MediaCategory(val label: String) {
    MOVIES("Movies"),
    VIDEOS("Videos"),
    PHOTOS("Photos"),
    AUDIO("Audio"),
    FILES("Files"),
    LINKS("Links"),
}

/** One playable, viewable or downloadable message attachment. */
data class MediaItem(
    val chatId: Long,
    val messageId: Long,
    val title: String,
    val chatTitle: String,
    val kind: MediaKind,
    val caption: String = "",
    /** TDLib file with the full content (0 for links). */
    val fileId: Int = 0,
    val fileName: String = "",
    val mimeType: String = "",
    val sizeBytes: Long = 0,
    /** TDLib file with a still preview (0 = none). */
    val thumbFileId: Int = 0,
    /** Larger still, used by the detail screen and "sharp previews". */
    val posterFileId: Int = 0,
    /** Tiny blurred JPEG that ships inside the message. */
    val miniThumb: MiniThumb? = null,
    val durationSec: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val dateSec: Int = 0,
    val url: String = "",
    val versions: List<MediaVersion> = emptyList(),
) {
    val key: String get() = "$chatId:$messageId"
}

/** A smaller copy Telegram made of a video: a playlist, and the file it points into. */
data class MediaVersion(val id: Long, val height: Int, val codec: String, val playlistFileId: Int, val videoFileId: Int)

/** Compared by identity, so list diffing never walks the bytes. */
class MiniThumb(val bytes: ByteArray)

/** 42 -> "0:42", 4057 -> "1:07:37", unknown -> "". */
fun formatDuration(seconds: Int): String = when {
    seconds <= 0 -> ""
    seconds >= 3600 -> "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    else -> "%d:%02d".format(seconds / 60, seconds % 60)
}

/** 1536 -> "1.5 KB", unknown -> "". */
fun formatSize(bytes: Long): String {
    if (bytes <= 0) return ""
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return if (unit == 0 || value >= 100) "%.0f %s".format(value, units[unit])
    else "%.1f %s".format(value, units[unit])
}
