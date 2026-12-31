package dev.teleplex.app.ui.chat

import dev.teleplex.app.ui.media.MediaItem
import dev.teleplex.app.ui.media.MiniThumb

enum class ChatKind { PERSON, GROUP, CHANNEL }

/** One row in the chat list. */
data class ChatItem(
    val id: Long,
    val title: String,
    val kind: ChatKind,
    val preview: String = "",
    val time: String = "",
    val unread: Int = 0,
    val markedUnread: Boolean = false,
    val pinned: Boolean = false,
    val muted: Boolean = false,
    val verified: Boolean = false,
    val photoFileId: Int = 0,
    val photoMini: MiniThumb? = null,
)

/** A tab above the chat list; a null id is the main list. */
data class FolderTab(val id: Int?, val title: String)

enum class SendState { NONE, SENDING, SENT, READ, FAILED }

/** One message as the conversation shows it. */
data class MessageItem(
    val id: Long,
    val text: String,
    val time: String,
    val day: String,
    val mine: Boolean = false,
    val sender: String = "",
    val state: SendState = SendState.NONE,
    val media: MediaItem? = null,
    /** Joins, title changes and the like: centered, no bubble. */
    val service: Boolean = false,
)

/** Everything the open conversation needs. */
data class ConversationState(
    val chat: ChatItem,
    val messages: List<MessageItem> = emptyList(),
    val loading: Boolean = true,
    val canWrite: Boolean = false,
    val error: String? = null,
)
