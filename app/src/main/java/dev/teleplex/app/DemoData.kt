package dev.teleplex.app

import dev.teleplex.app.telegram.Alert
import dev.teleplex.app.telegram.ChatsSource
import dev.teleplex.app.telegram.MediaSource
import dev.teleplex.app.telegram.SaveState
import dev.teleplex.app.telegram.Shelf
import dev.teleplex.app.ui.chat.ChatItem
import dev.teleplex.app.ui.chat.ChatKind
import dev.teleplex.app.ui.chat.ConversationState
import dev.teleplex.app.ui.chat.FolderTab
import dev.teleplex.app.ui.chat.MessageItem
import dev.teleplex.app.ui.chat.SendState
import dev.teleplex.app.ui.media.MediaCategory
import dev.teleplex.app.ui.media.MediaItem
import dev.teleplex.app.ui.media.MediaKind
import kotlinx.coroutines.flow.MutableStateFlow

/** Made-up content for `--ez preview true`, so screens can be checked without an account. Debug builds only. */
object DemoData {

    val folders = listOf(FolderTab(null, "All chats"), FolderTab(1, "Family"), FolderTab(2, "Film club"), FolderTab(3, "Work"))

    val chats = listOf(
        ChatItem(1, "Film club", ChatKind.GROUP, "Nadia: Friday at eight then?", "20:14", unread = 6, pinned = true),
        ChatItem(2, "Mum", ChatKind.PERSON, "You: Landed, call you in ten", "19:52", pinned = true),
        ChatItem(3, "Open Air Cinema", ChatKind.CHANNEL, "Video, The Long Thaw, restored print", "18:30", unread = 128, verified = true),
        ChatItem(4, "Flat 4B", ChatKind.GROUP, "Sam: Boiler man is coming Tuesday between 9 and 12", "17:05", unread = 2, muted = true),
        ChatItem(5, "Rafi Ahmed", ChatKind.PERSON, "Voice message 0:42", "15:21", unread = 1),
        ChatItem(6, "Trail photos", ChatKind.CHANNEL, "Photo, Ridge at sunrise", "Tue", muted = true, unread = 14),
        ChatItem(7, "Cooking on Sundays with the whole extended family", ChatKind.GROUP, "Photo", "Mon"),
        ChatItem(8, "Priya", ChatKind.PERSON, "You: Sent the slides", "Sun", markedUnread = true),
        ChatItem(9, "City Library", ChatKind.CHANNEL, "New opening hours from March", "12 Dec", verified = true),
        ChatItem(10, "Jonas Weber", ChatKind.PERSON, "See you there", "3 Dec"),
    )

    private var nextId = 100L
    private fun media(title: String, chat: String, kind: MediaKind, seconds: Int = 0, mb: Long = 0) =
        MediaItem(chatId = 3, messageId = nextId++, title = title, chatTitle = chat, kind = kind, durationSec = seconds, sizeBytes = mb shl 20, dateSec = 1_766_000_000)

    private val films = listOf(
        media("The Long Thaw", "Open Air Cinema", MediaKind.VIDEO, 8470, 1840),
        media("Paper Lanterns", "Film club", MediaKind.VIDEO, 5995, 1210),
        media("Signal Decay", "Open Air Cinema", MediaKind.VIDEO, 6500, 1530),
        media("Neon Streetlights", "Film club", MediaKind.VIDEO, 6242, 990),
        media("Grain Silo Heist", "Open Air Cinema", MediaKind.VIDEO, 6724, 1400),
    )
    private val clips = listOf(
        media("Aurora timelapse", "Trail photos", MediaKind.VIDEO, 58, 24),
        media("Skating the south bank", "Film club", MediaKind.VIDEO, 243, 88),
        media("Fog on the ridgeline", "Trail photos", MediaKind.VIDEO, 137, 61),
        media("Dumplings, step by step", "Cooking on Sundays", MediaKind.VIDEO, 225, 70),
        media("Dog meets sea", "Flat 4B", MediaKind.VIDEO, 31, 12),
    )
    private val photos = listOf("Ridge at sunrise", "Harbour fog", "Kitchen, finally painted", "Misty river walk", "Winter hats")
        .map { media(it, "Trail photos", MediaKind.PHOTO, mb = 2) }
    private val audio = listOf(
        media("Late Night Mix – Side A", "Film club", MediaKind.AUDIO, 2284, 52),
        media("Rain on a tin roof", "Trail photos", MediaKind.AUDIO, 761, 17),
        media("Debate night, uncut", "City Library", MediaKind.AUDIO, 3309, 75),
    )
    private val files = listOf("Festival schedule.pdf", "Flat inspection.docx", "Trip budget.xlsx")
        .map { media(it, "Flat 4B", MediaKind.FILE, mb = 1) }
    private val links = listOf(
        media("Late screening tickets", "Film club", MediaKind.LINK).copy(url = "https://example.com/tickets"),
        media("Ridge walk route", "Trail photos", MediaKind.LINK).copy(url = "https://example.com/route"),
    )

    val shelves = mapOf(
        MediaCategory.MOVIES to Shelf(films, next = null),
        MediaCategory.VIDEOS to Shelf(clips, next = null),
        MediaCategory.PHOTOS to Shelf(photos, next = null),
        MediaCategory.AUDIO to Shelf(audio, next = null),
        MediaCategory.FILES to Shelf(files, next = null),
        MediaCategory.LINKS to Shelf(links, next = null),
    )

    fun conversation(chatId: Long): ConversationState {
        val chat = chats.first { it.id == chatId }
        val named = chat.kind == ChatKind.GROUP
        fun who(name: String) = if (named) name else ""
        return ConversationState(
            chat = chat,
            loading = false,
            canWrite = chat.kind != ChatKind.CHANNEL,
            messages = listOf(
                MessageItem(1, "Tomas joined", "18:02", "Yesterday", service = true),
                MessageItem(2, "What are we watching this week?", "18:10", "Yesterday", sender = who("Tomas")),
                MessageItem(3, "The Long Thaw. The restored print just went up and it looks lovely on a big screen.", "18:12", "Yesterday", mine = true, state = SendState.READ),
                MessageItem(4, "Here's the file", "18:30", "Yesterday", sender = who("Nadia"), media = films[0]),
                MessageItem(5, "Two hours twenty, so bring snacks", "18:31", "Yesterday", sender = who("Nadia")),
                MessageItem(6, "", "19:40", "Today", sender = who("Tomas"), media = photos[0]),
                MessageItem(7, "Tickets for the late screening: example.com/tickets", "19:58", "Today", sender = who("Tomas"), media = links[0]),
                MessageItem(8, "I can host", "20:09", "Today", mine = true, state = SendState.SENT),
                MessageItem(9, "Friday at eight then?", "20:14", "Today", sender = who("Nadia")),
            ),
        )
    }
}

class DemoChats : ChatsSource {
    override val folders = MutableStateFlow(DemoData.folders)
    override val folder = MutableStateFlow(DemoData.folders.first())
    override val chats = MutableStateFlow<List<ChatItem>?>(DemoData.chats)
    override val conversation = MutableStateFlow<ConversationState?>(null)
    override val alert = MutableStateFlow<Alert?>(null)
    override val online = MutableStateFlow(true)
    override fun selectFolder(tab: FolderTab) {
        folder.value = tab
        chats.value = if (tab.id == null) DemoData.chats else DemoData.chats.filter { it.id % 3 == (tab.id - 1).toLong() }
    }
    override fun openConversation(chatId: Long) {
        conversation.value = DemoData.conversation(chatId)
    }
    override fun closeConversation() {
        conversation.value = null
    }
    override fun loadOlder() = Unit
    override fun send(text: String) {
        conversation.value = conversation.value?.let {
            it.copy(messages = it.messages + MessageItem(it.messages.last().id + 1, text, "20:20", "Today", mine = true, state = SendState.SENT))
        }
    }
    override fun dismissAlert() {
        alert.value = null
    }
}

class DemoMedia : MediaSource {
    override val shelves = MutableStateFlow(DemoData.shelves)
    override val results = MutableStateFlow<Shelf?>(null)
    override val saves = MutableStateFlow<Map<String, SaveState>>(emptyMap())
    override fun load() = Unit
    override fun loadMore(category: MediaCategory) = Unit
    override fun search(text: String, category: MediaCategory?) {
        val pool = DemoData.shelves.filterKeys { category == null || it == category }.values.flatMap { it.items }
        results.value = if (text.isBlank()) null else Shelf(pool.filter { it.title.contains(text.trim(), ignoreCase = true) }, next = null)
    }
    override fun moreResults() = Unit
    override fun clearSearch() {
        results.value = null
    }
    override fun save(item: MediaItem) {
        saves.value += item.key to SaveState.Working(0.4f)
    }
}
