package dev.teleplex.app.telegram

import dev.teleplex.app.ui.chat.ChatKind
import dev.teleplex.app.ui.common.initials
import dev.teleplex.app.ui.media.MediaCategory
import dev.teleplex.app.ui.media.MediaItem
import dev.teleplex.app.ui.media.MediaKind
import dev.teleplex.app.ui.media.formatDuration
import dev.teleplex.app.ui.media.formatSize
import java.util.Calendar
import java.util.Locale
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.drinkless.tdlib.TdApi

private fun formatted(text: String, vararg entities: TdApi.TextEntity) = TdApi.FormattedText(text, arrayOf(*entities))

private fun position(list: TdApi.ChatList, order: Long, pinned: Boolean = false) =
    TdApi.ChatPosition(list, order, pinned, null)

class MessageMappingTest {

    @Test
    fun textAndCaptions() {
        assertEquals("hello", TdApi.MessageText().apply { text = formatted(" hello ") }.summary())
        assertEquals("Photo", TdApi.MessagePhoto().apply { caption = formatted("") }.summary())
        assertEquals("Photo, sunset", TdApi.MessagePhoto().apply { caption = formatted("sunset") }.summary())
        assertEquals("", (null as TdApi.MessageContent?).summary())
    }

    @Test
    fun serviceMessagesAreRecognised() {
        assertTrue(TdApi.MessageChatJoinByLink().isService())
        assertFalse(TdApi.MessageText().isService())
    }

    @Test
    fun linksGetASchemeAndPlainTextIsNotMedia() {
        val text = "see example.com/a now"
        val content = TdApi.MessageText().apply {
            this.text = formatted(text, TdApi.TextEntity(4, 13, TdApi.TextEntityTypeUrl()))
        }
        assertEquals("https://example.com/a", content.firstUrl())
        val plain = TdApi.Message().apply { this.content = TdApi.MessageText().apply { this.text = formatted("hi") } }
        assertNull(plain.toMedia("Chat"))
    }

    @Test
    fun moviesSentAsFilesAreVideos() {
        val message = TdApi.Message().apply {
            content = TdApi.MessageDocument().apply {
                caption = formatted("")
                document = TdApi.Document().apply {
                    fileName = "Film.2024.MKV"
                    mimeType = "application/octet-stream"
                    document = TdApi.File().apply { id = 7; size = 900L shl 20 }
                }
            }
        }
        val item = message.toMedia("Chat")!!
        assertEquals(MediaKind.VIDEO, item.kind)
        assertEquals(7, item.fileId)
        assertTrue(MediaCategory.MOVIES.accepts(item))
    }

    @Test
    fun chatKinds() {
        assertEquals(ChatKind.CHANNEL, TdApi.ChatTypeSupergroup(1, true).kind())
        assertEquals(ChatKind.GROUP, TdApi.ChatTypeSupergroup(1, false).kind())
        assertEquals(ChatKind.PERSON, TdApi.ChatTypePrivate(1).kind())
    }
}

class ChatPositionTest {

    @Test
    fun foldersDoNotReplaceEachOther() {
        val positions = arrayOf(position(TdApi.ChatListMain(), 5), position(TdApi.ChatListFolder(1), 6))
            .withPosition(position(TdApi.ChatListFolder(2), 7))
        assertEquals(3, positions.size)
    }

    @Test
    fun orderZeroRemovesOnlyThatList() {
        val chat = TdApi.Chat().apply {
            positions = arrayOf(position(TdApi.ChatListMain(), 5), position(TdApi.ChatListFolder(1), 6))
                .withPosition(position(TdApi.ChatListFolder(1), 0))
        }
        assertNull(chat.positionIn(1))
        assertEquals(5, chat.positionIn(null)?.order)
    }
}

class FormattingTest {

    @BeforeTest
    fun fixLocale() = Locale.setDefault(Locale.UK)

    @Test
    fun durations() {
        assertEquals("", formatDuration(0))
        assertEquals("0:42", formatDuration(42))
        assertEquals("1:07:37", formatDuration(4057))
    }

    @Test
    fun sizes() {
        assertEquals("", formatSize(0))
        assertEquals("512 B", formatSize(512))
        assertEquals("1.5 KB", formatSize(1536))
        assertEquals("700 MB", formatSize(700L shl 20))
    }

    @Test
    fun chatListTimes() {
        val now = Calendar.getInstance().apply { set(2026, Calendar.MARCH, 10, 9, 0, 0) }
        fun at(year: Int, month: Int, day: Int, hour: Int) = (Calendar.getInstance()
            .apply { set(year, month, day, hour, 5, 0) }.timeInMillis / 1000).toInt()
        assertEquals("08:05", listTime(at(2026, Calendar.MARCH, 10, 8), now))
        assertEquals("Mon", listTime(at(2026, Calendar.MARCH, 9, 23), now))
        assertEquals("10 Mar 25", listTime(at(2025, Calendar.MARCH, 10, 8), now))
        assertEquals("Yesterday", dayLabel(at(2026, Calendar.MARCH, 9, 23), now))
    }

    @Test
    fun initialsKeepEmojiWhole() {
        assertEquals("AC", initials("Alex Chen"))
        assertEquals("🔥S", initials("🔥 Sigma"))
        assertEquals("#", initials("•"))
    }

    @Test
    fun exportNamesAreSafe() {
        val item = MediaItem(1, 2, "t", "c", MediaKind.FILE, fileName = "../a/b:c.pdf")
        assertEquals("_a_b_c.pdf", exportName(item, "x"))
        assertEquals("x", exportName(item.copy(fileName = ""), "x"))
    }

    @Test
    fun floodWaitIsReadable() {
        assertEquals("Too many tries. Wait 5 minutes and try again.", authMessage(429, "Too Many Requests: retry after 300"))
    }
}
