package dev.teleplex.app.telegram

import dev.teleplex.app.ui.chat.ChatItem
import dev.teleplex.app.ui.chat.ChatKind
import dev.teleplex.app.ui.chat.MessageItem
import dev.teleplex.app.ui.chat.SendState
import dev.teleplex.app.ui.media.MediaItem
import dev.teleplex.app.ui.media.MediaKind
import dev.teleplex.app.ui.media.MediaVersion
import dev.teleplex.app.ui.media.MiniThumb
import dev.teleplex.app.ui.media.formatDuration
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import org.drinkless.tdlib.TdApi

fun TdApi.ChatType?.kind(): ChatKind = when (this) {
    is TdApi.ChatTypeSupergroup -> if (isChannel) ChatKind.CHANNEL else ChatKind.GROUP
    is TdApi.ChatTypeBasicGroup -> ChatKind.GROUP
    else -> ChatKind.PERSON
}

fun TdApi.Chat.toItem(store: ChatStore, folderId: Int? = null): ChatItem {
    val kind = type.kind()
    val last = lastMessage
    val sender = when {
        last == null || last.content.isService() -> ""
        last.isOutgoing && kind != ChatKind.CHANNEL -> "You: "
        kind == ChatKind.GROUP -> store.senderName(last.senderId).substringBefore(' ')
            .let { if (it.isEmpty()) "" else "$it: " }
        else -> ""
    }
    return ChatItem(
        id = id,
        title = title?.takeIf { it.isNotBlank() } ?: "Deleted account",
        kind = kind,
        preview = last?.let { sender + it.content.summary().replace('\n', ' ') }.orEmpty(),
        time = last?.let { listTime(it.date) }.orEmpty(),
        unread = unreadCount,
        markedUnread = isMarkedAsUnread,
        pinned = positionIn(folderId)?.isPinned == true,
        muted = store.isMuted(this),
        verified = store.isVerified(this),
        photoFileId = photo?.small?.id ?: 0,
        photoMini = photo?.minithumbnail.toMini(),
    )
}

fun TdApi.Message.toItem(chat: TdApi.Chat, store: ChatStore): MessageItem {
    val service = content.isService()
    val media = toMedia(chat.title.orEmpty())
    val text = content.bodyText()
    val mine = isOutgoing && !isChannelPost
    return MessageItem(
        id = id,
        text = when {
            service -> content.serviceText(store, senderId)
            text.isNotBlank() -> text
            media != null -> ""
            else -> content.summary()
        },
        time = format("HH:mm", date),
        day = dayLabel(date),
        mine = mine,
        sender = if (!mine && chat.type.kind() == ChatKind.GROUP) store.senderName(senderId) else "",
        state = when {
            !mine -> SendState.NONE
            sendingState is TdApi.MessageSendingStateFailed -> SendState.FAILED
            sendingState is TdApi.MessageSendingStatePending -> SendState.SENDING
            id <= chat.lastReadOutboxMessageId -> SendState.READ
            else -> SendState.SENT
        },
        media = media,
        service = service,
    )
}

/** Text or caption the sender typed; empty when there is none. */
internal fun TdApi.MessageContent?.bodyText(): String = when (this) {
    is TdApi.MessageText -> text?.text
    is TdApi.MessagePhoto -> caption?.text
    is TdApi.MessageVideo -> caption?.text
    is TdApi.MessageAnimation -> caption?.text
    is TdApi.MessageAudio -> caption?.text
    is TdApi.MessageDocument -> caption?.text
    is TdApi.MessageVoiceNote -> caption?.text
    is TdApi.MessageAnimatedEmoji -> emoji
    else -> null
}.orEmpty().trim()

/** One-line description for the chat list, alerts and messages with no richer view. */
internal fun TdApi.MessageContent?.summary(): String {
    val body = bodyText()
    fun label(name: String) = if (body.isEmpty()) name else "$name, $body"
    return when (this) {
        null -> ""
        is TdApi.MessageText, is TdApi.MessageAnimatedEmoji -> body
        is TdApi.MessagePhoto -> label("Photo")
        is TdApi.MessageVideo -> label("Video")
        is TdApi.MessageAnimation -> label("GIF")
        is TdApi.MessageAudio -> audio?.title?.takeIf { it.isNotBlank() } ?: label("Audio")
        is TdApi.MessageDocument -> document?.fileName?.takeIf { it.isNotBlank() } ?: label("File")
        is TdApi.MessageVoiceNote -> "Voice message ${formatDuration(voiceNote?.duration ?: 0)}".trim()
        is TdApi.MessageVideoNote -> "Video message ${formatDuration(videoNote?.duration ?: 0)}".trim()
        is TdApi.MessageSticker -> "${sticker?.emoji.orEmpty()} Sticker".trim()
        is TdApi.MessageDice -> "$emoji ${if (value > 0) value.toString() else ""}".trim()
        is TdApi.MessageLocation -> if (livePeriod > 0) "Live location" else "Location"
        is TdApi.MessageVenue -> "Location, ${venue?.title.orEmpty()}"
        is TdApi.MessageContact ->
            "Contact, ${contact?.firstName.orEmpty()} ${contact?.lastName.orEmpty()}".trim()
        is TdApi.MessagePoll -> pollText()
        is TdApi.MessageGame -> "Game"
        is TdApi.MessageInvoice -> "Invoice"
        is TdApi.MessageStory -> "Story"
        is TdApi.MessagePaidMedia -> "Paid media"
        is TdApi.MessageGiveaway -> "Giveaway"
        is TdApi.MessageCall -> {
            val name = if (isVideo) "Video call" else "Call"
            if (duration > 0) "$name, ${formatDuration(duration)}" else name
        }
        is TdApi.MessageExpiredPhoto, is TdApi.MessageExpiredVideo,
        is TdApi.MessageExpiredVideoNote, is TdApi.MessageExpiredVoiceNote -> "Expired media"
        else -> if (isService()) serviceText(null, null) else "Message not supported on TV"
    }
}

private fun TdApi.MessagePoll.pollText(): String {
    val question = poll?.question?.text.orEmpty()
    val options = poll?.options.orEmpty().joinToString("\n") { "${it.votePercentage}%  ${it.text?.text.orEmpty()}" }
    return "Poll: $question\n$options".trim()
}

internal fun TdApi.MessageContent?.isService(): Boolean = when (this) {
    is TdApi.MessageBasicGroupChatCreate, is TdApi.MessageSupergroupChatCreate,
    is TdApi.MessageChatChangeTitle, is TdApi.MessageChatChangePhoto, is TdApi.MessageChatDeletePhoto,
    is TdApi.MessageChatAddMembers, is TdApi.MessageChatJoinByLink, is TdApi.MessageChatJoinByRequest,
    is TdApi.MessageChatDeleteMember, is TdApi.MessageChatUpgradeTo, is TdApi.MessageChatUpgradeFrom,
    is TdApi.MessagePinMessage, is TdApi.MessageScreenshotTaken, is TdApi.MessageChatSetBackground,
    is TdApi.MessageChatSetTheme, is TdApi.MessageChatSetMessageAutoDeleteTime, is TdApi.MessageChatBoost,
    is TdApi.MessageForumTopicCreated, is TdApi.MessageForumTopicEdited,
    is TdApi.MessageForumTopicIsClosedToggled, is TdApi.MessageForumTopicIsHiddenToggled,
    is TdApi.MessageVideoChatStarted, is TdApi.MessageVideoChatEnded, is TdApi.MessageVideoChatScheduled,
    is TdApi.MessageInviteVideoChatParticipants, is TdApi.MessageContactRegistered,
    is TdApi.MessageCustomServiceAction -> true
    else -> false
}

private fun TdApi.MessageContent?.serviceText(store: ChatStore?, sender: TdApi.MessageSender?): String {
    val who = store?.senderName(sender)?.ifEmpty { null } ?: "Someone"
    fun name(userId: Long) = store?.user(userId)?.fullName() ?: "someone"
    return when (this) {
        is TdApi.MessageBasicGroupChatCreate, is TdApi.MessageSupergroupChatCreate -> "Chat created"
        is TdApi.MessageChatChangeTitle -> "Name changed to $title"
        is TdApi.MessageChatChangePhoto -> "Photo changed"
        is TdApi.MessageChatDeletePhoto -> "Photo removed"
        is TdApi.MessageChatAddMembers -> {
            val ids = memberUserIds ?: LongArray(0)
            when {
                store == null -> "New members"
                ids.size == 1 && (sender as? TdApi.MessageSenderUser)?.userId == ids[0] -> "$who joined"
                ids.size > 3 -> "$who added ${ids.size} people"
                else -> "$who added ${ids.joinToString { name(it) }}"
            }
        }
        is TdApi.MessageChatJoinByLink, is TdApi.MessageChatJoinByRequest -> "$who joined"
        is TdApi.MessageChatDeleteMember -> when {
            store == null -> "Someone left"
            (sender as? TdApi.MessageSenderUser)?.userId == userId -> "$who left"
            else -> "$who removed ${name(userId)}"
        }
        is TdApi.MessagePinMessage -> "$who pinned a message"
        is TdApi.MessageScreenshotTaken -> "$who took a screenshot"
        is TdApi.MessageForumTopicCreated -> "Topic created: $name"
        is TdApi.MessageVideoChatStarted -> "Video chat started"
        is TdApi.MessageVideoChatEnded -> "Video chat ended"
        is TdApi.MessageVideoChatScheduled -> "Video chat scheduled"
        is TdApi.MessageContactRegistered -> "$who joined Telegram"
        is TdApi.MessageCustomServiceAction -> text.orEmpty()
        else -> "Chat settings changed"
    }
}

/** The attachment as a media item, or null for messages with nothing to open. */
fun TdApi.Message.toMedia(chatTitle: String): MediaItem? {
    val body = content.bodyText()
    val firstLine = body.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    fun item(kind: MediaKind, title: String?, fallback: String) = MediaItem(
        chatId = chatId,
        messageId = id,
        title = title?.trim()?.ifEmpty { null } ?: fallback,
        chatTitle = chatTitle,
        kind = kind,
        caption = body,
        dateSec = date,
    )
    fun TdApi.File?.bytes(): Long = this?.let { if (it.size > 0) it.size else it.expectedSize } ?: 0
    return when (val c = content) {
        is TdApi.MessagePhoto -> {
            val sizes = c.photo?.sizes.orEmpty().filter { it.photo != null }.sortedBy { it.width }
            val full = sizes.lastOrNull() ?: return null
            item(MediaKind.PHOTO, firstLine, "Photo").copy(
                fileId = full.photo.id,
                mimeType = "image/jpeg",
                sizeBytes = full.photo.bytes(),
                thumbFileId = (sizes.firstOrNull { it.width >= 300 } ?: full).photo.id,
                posterFileId = full.photo.id,
                miniThumb = c.photo.minithumbnail.toMini(),
                width = full.width,
                height = full.height,
            )
        }
        is TdApi.MessageVideo -> {
            val video = c.video ?: return null
            val cover = c.cover?.sizes.orEmpty().filter { it.photo != null }.maxByOrNull { it.width }?.photo?.id ?: 0
            val thumb = video.thumbnail.stillId()
            item(MediaKind.VIDEO, firstLine.ifEmpty { video.fileName.orEmpty() }, "Video").copy(
                fileId = video.video.id,
                fileName = video.fileName.orEmpty(),
                mimeType = video.mimeType.orEmpty().ifEmpty { "video/mp4" },
                sizeBytes = video.video.bytes(),
                thumbFileId = if (thumb != 0) thumb else cover,
                posterFileId = if (cover != 0) cover else thumb,
                miniThumb = video.minithumbnail.toMini(),
                durationSec = video.duration,
                width = video.width,
                height = video.height,
                versions = c.alternativeVideos.orEmpty().filter { it.hlsFile != null && it.video != null }
                    .map { MediaVersion(it.id, minOf(it.width, it.height), it.codec.orEmpty(), it.hlsFile.id, it.video.id) },
            )
        }
        is TdApi.MessageAnimation -> {
            val gif = c.animation ?: return null
            item(MediaKind.VIDEO, firstLine, "GIF").copy(
                fileId = gif.animation.id,
                fileName = gif.fileName.orEmpty(),
                mimeType = gif.mimeType.orEmpty().ifEmpty { "video/mp4" },
                sizeBytes = gif.animation.bytes(),
                thumbFileId = gif.thumbnail.stillId(),
                posterFileId = gif.thumbnail.stillId(),
                miniThumb = gif.minithumbnail.toMini(),
                durationSec = gif.duration,
                width = gif.width,
                height = gif.height,
            )
        }
        is TdApi.MessageVideoNote -> {
            val note = c.videoNote ?: return null
            item(MediaKind.VIDEO, null, "Video message").copy(
                fileId = note.video.id,
                mimeType = "video/mp4",
                sizeBytes = note.video.bytes(),
                thumbFileId = note.thumbnail.stillId(),
                posterFileId = note.thumbnail.stillId(),
                miniThumb = note.minithumbnail.toMini(),
                durationSec = note.duration,
                width = note.length,
                height = note.length,
            )
        }
        is TdApi.MessageAudio -> {
            val audio = c.audio ?: return null
            val name = listOf(audio.performer, audio.title).filter { !it.isNullOrBlank() }.joinToString(" – ")
            item(MediaKind.AUDIO, name.ifEmpty { audio.fileName }, "Audio").copy(
                fileId = audio.audio.id,
                fileName = audio.fileName.orEmpty(),
                mimeType = audio.mimeType.orEmpty().ifEmpty { "audio/mpeg" },
                sizeBytes = audio.audio.bytes(),
                thumbFileId = audio.albumCoverThumbnail.stillId(),
                posterFileId = audio.albumCoverThumbnail.stillId(),
                miniThumb = audio.albumCoverMinithumbnail.toMini(),
                durationSec = audio.duration,
            )
        }
        is TdApi.MessageVoiceNote -> {
            val voice = c.voiceNote ?: return null
            item(MediaKind.AUDIO, null, "Voice message").copy(
                fileId = voice.voice.id,
                mimeType = voice.mimeType.orEmpty().ifEmpty { "audio/ogg" },
                sizeBytes = voice.voice.bytes(),
                durationSec = voice.duration,
            )
        }
        is TdApi.MessageDocument -> {
            val doc = c.document ?: return null
            val mime = doc.mimeType.orEmpty()
            // Movies are often sent as plain files: treat them as what they are.
            val kind = when {
                mime.startsWith("video/") || doc.fileName.hasExtension("mkv", "mp4", "avi", "webm", "mov", "ts") ->
                    MediaKind.VIDEO
                mime.startsWith("audio/") -> MediaKind.AUDIO
                mime in setOf("image/jpeg", "image/png", "image/webp") -> MediaKind.PHOTO
                else -> MediaKind.FILE
            }
            item(kind, doc.fileName, "File").copy(
                fileId = doc.document.id,
                fileName = doc.fileName.orEmpty(),
                mimeType = mime.ifEmpty { "application/octet-stream" },
                sizeBytes = doc.document.bytes(),
                thumbFileId = doc.thumbnail.stillId(),
                posterFileId = doc.thumbnail.stillId(),
                miniThumb = doc.minithumbnail.toMini(),
            )
        }
        is TdApi.MessageText -> {
            val url = c.firstUrl() ?: return null
            val preview = c.linkPreview
            item(MediaKind.LINK, preview?.title?.takeIf { it.isNotBlank() } ?: firstLine, url).copy(url = url)
        }
        else -> null
    }
}

private fun String?.hasExtension(vararg extensions: String): Boolean =
    this != null && substringAfterLast('.', "").lowercase(Locale.ROOT) in extensions

/** First web link in a message, with a scheme so other apps can open it. */
internal fun TdApi.MessageText.firstUrl(): String? {
    val body = text?.text.orEmpty()
    val raw = text?.entities.orEmpty().firstNotNullOfOrNull { entity ->
        when (val type = entity.type) {
            is TdApi.TextEntityTypeTextUrl -> type.url
            is TdApi.TextEntityTypeUrl -> body.substring(
                entity.offset.coerceIn(0, body.length),
                (entity.offset + entity.length).coerceIn(0, body.length),
            )
            else -> null
        }
    }?.takeIf { it.isNotBlank() } ?: return null
    return if (raw.contains("://")) raw else "https://$raw"
}

/** Only JPEG, PNG and WebP thumbnails decode as stills. */
private fun TdApi.Thumbnail?.stillId(): Int = when (this?.format) {
    is TdApi.ThumbnailFormatJpeg, is TdApi.ThumbnailFormatPng, is TdApi.ThumbnailFormatWebp -> this?.file?.id ?: 0
    else -> 0
}

private fun TdApi.Minithumbnail?.toMini(): MiniThumb? =
    this?.data?.takeIf { it.isNotEmpty() }?.let(::MiniThumb)

private fun format(pattern: String, seconds: Int): String =
    SimpleDateFormat(pattern, Locale.getDefault()).format(Date(seconds * 1000L))

private fun daysAgo(seconds: Int, now: Calendar): Int {
    fun Calendar.startOfDay() = (clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val then = (now.clone() as Calendar).apply { timeInMillis = seconds * 1000L }
    return Math.round((now.startOfDay() - then.startOfDay()) / 86_400_000.0).toInt()
}

/** Chat list time: "14:05" today, "Mon" this week, "3 Oct" this year, "3 Oct 24" before. */
internal fun listTime(seconds: Int, now: Calendar = Calendar.getInstance()): String {
    if (seconds <= 0) return ""
    val days = daysAgo(seconds, now)
    return when {
        days <= 0 -> format("HH:mm", seconds)
        days < 7 -> format("EEE", seconds)
        format("yyyy", seconds).toInt() == now.get(Calendar.YEAR) -> format("d MMM", seconds)
        else -> format("d MMM yy", seconds)
    }
}

/** Day separator inside a conversation. */
internal fun dayLabel(seconds: Int, now: Calendar = Calendar.getInstance()): String =
    when (daysAgo(seconds, now)) {
        0 -> "Today"
        1 -> "Yesterday"
        else -> format(
            if (format("yyyy", seconds).toInt() == now.get(Calendar.YEAR)) "EEEE, d MMMM" else "d MMMM yyyy",
            seconds,
        )
    }
