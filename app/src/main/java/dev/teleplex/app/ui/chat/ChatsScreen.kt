package dev.teleplex.app.ui.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.R
import dev.teleplex.app.telegram.ChatsSource
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.ui.common.Avatar
import dev.teleplex.app.ui.common.LampSurface
import dev.teleplex.app.ui.common.Spinner
import dev.teleplex.app.ui.common.Tab
import dev.teleplex.app.ui.common.TvIcon
import dev.teleplex.app.ui.common.enterAt
import dev.teleplex.app.ui.common.quiet
import dev.teleplex.app.ui.media.MediaItem
import dev.teleplex.app.ui.stream.LocalLibrary
import dev.teleplex.app.ui.theme.TvColors
import kotlinx.coroutines.launch

/** Chat list on the left, the open conversation on the right. */
@Composable
fun ChatsScreen(
    source: ChatsSource,
    onOpenMedia: (MediaItem, FocusRequester) -> Unit,
    /** True when the list should take focus as soon as it has something in it. */
    focusList: Boolean,
    onListFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val conversation by source.conversation.collectAsStateWithLifecycle()
    val chats by source.chats.collectAsStateWithLifecycle()
    val openRow = remember { FocusRequester() }
    val firstRow = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val openId = conversation?.chat?.id

    LaunchedEffect(focusList, chats.isNullOrEmpty()) {
        if (focusList && !chats.isNullOrEmpty()) {
            withFrameNanos { }
            if (runCatching { firstRow.requestFocus() }.getOrDefault(false)) onListFocused()
        }
    }

    BackHandler(enabled = conversation != null) {
        // Put focus back on the chat's row, scrolling to it if new messages moved it.
        val index = chats?.indexOfFirst { it.id == openId } ?: -1
        scope.launch {
            if (index >= 0) {
                if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) listState.scrollToItem(index)
                withFrameNanos { }
                runCatching { openRow.requestFocus() }
            } else {
                runCatching { firstRow.requestFocus() }
            }
            source.closeConversation()
        }
    }

    val settings = LocalLibrary.current.settings
    val revision by settings.revision.collectAsState()
    val look = remember(revision) { settings.chatLook }
    val previews = remember(revision) { settings[TeleplexSettings.Key.CHAT_PREVIEWS] }
    val photos = remember(revision) { settings[TeleplexSettings.Key.CHAT_PHOTOS] }
    Row(modifier.fillMaxSize()) {
        Column(Modifier.width(320.dp).fillMaxHeight()) {
            FolderTabs(source)
            val list = chats
            when {
                list == null -> Centered { Spinner() }
                list.isEmpty() -> Centered {
                    Text("No chats here yet.", style = MaterialTheme.typography.bodyLarge, color = TvColors.TextQuiet)
                }
                else -> TextSize(look.listText) { LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().focusRestorer(firstRow),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(list, key = { it.id }) { chat ->
                        var row = Modifier.fillMaxWidth()
                        if (chat.id == list.first().id) row = row.focusRequester(firstRow)
                        if (chat.id == openId) row = row.focusRequester(openRow)
                        ChatRow(chat, chat.id == openId, previews, photos, { source.openConversation(chat.id) }, row)
                    }
                } }
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight().background(TvColors.Dusk)) {
            val open = conversation
            if (open == null) {
                Centered {
                    Text(
                        "Pick a chat to read it here",
                        style = MaterialTheme.typography.titleMedium,
                        color = TvColors.TextQuiet,
                    )
                }
            } else {
                Conversation(open, look, source::send, source::loadOlder, onOpenMedia)
            }
        }
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) =
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }

@Composable
private fun FolderTabs(source: ChatsSource) {
    val folders by source.folders.collectAsStateWithLifecycle()
    val selected by source.folder.collectAsStateWithLifecycle()
    if (folders.size < 2) {
        Text(
            "Chats",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = 24.dp, top = 28.dp, bottom = 10.dp),
        )
        return
    }
    val chosen = remember { FocusRequester() }
    LazyRow(
        modifier = Modifier.fillMaxWidth().padding(top = 26.dp, bottom = 8.dp).enterAt(chosen),
        contentPadding = PaddingValues(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(folders, key = { it.id ?: 0 }) { folder ->
            Tab(folder.title, folder == selected, chosen) { source.selectFolder(folder) }
        }
    }
}

@Composable
private fun ChatRow(chat: ChatItem, open: Boolean, preview: Boolean, photo: Boolean, onClick: () -> Unit, modifier: Modifier) {
    LampSurface(onClick, modifier, color = if (open) TvColors.Haze else androidx.compose.ui.graphics.Color.Transparent) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (photo) Avatar(chat.title, chat.id, chat.photoFileId, chat.photoMini, if (preview) 44.dp else 30.dp)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        chat.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (chat.verified) TvIcon(R.drawable.ic_verified, 14.dp, quiet(), "Verified")
                    if (chat.muted) TvIcon(R.drawable.ic_muted, 14.dp, quiet(), "Muted")
                }
                if (preview) Text(
                    chat.preview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = quiet(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!preview) {
                if (chat.unread > 0 || chat.markedUnread) UnreadBadge(chat)
                Text(chat.time, style = MaterialTheme.typography.labelSmall, color = quiet(), maxLines = 1)
            } else Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(chat.time, style = MaterialTheme.typography.labelSmall, color = quiet(), maxLines = 1)
                when {
                    chat.unread > 0 || chat.markedUnread -> UnreadBadge(chat)
                    chat.pinned -> TvIcon(R.drawable.ic_pin, 14.dp, quiet(), "Pinned")
                    else -> Text("", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun UnreadBadge(chat: ChatItem) {
    Text(
        when {
            chat.unread == 0 -> " "
            chat.unread > 999 -> "999+"
            else -> chat.unread.toString()
        },
        style = MaterialTheme.typography.labelSmall,
        color = if (chat.muted) LocalContentColor.current else TvColors.Ink,
        modifier = Modifier
            .background(
                if (chat.muted) LocalContentColor.current.copy(alpha = 0.18f) else TvColors.Rose,
                RoundedCornerShape(50),
            )
            .padding(horizontal = 7.dp),
    )
}
