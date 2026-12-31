package dev.teleplex.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.R
import dev.teleplex.app.library.piped
import dev.teleplex.app.ui.common.Avatar
import dev.teleplex.app.ui.common.LampSurface
import dev.teleplex.app.ui.common.Spinner
import dev.teleplex.app.ui.common.TelegramImage
import dev.teleplex.app.ui.common.TvIcon
import dev.teleplex.app.ui.common.TvTextField
import dev.teleplex.app.ui.common.quiet
import dev.teleplex.app.ui.media.MediaItem
import dev.teleplex.app.ui.media.MediaKind
import dev.teleplex.app.ui.media.formatDuration
import dev.teleplex.app.ui.media.formatSize
import dev.teleplex.app.ui.media.icon
import dev.teleplex.app.ui.theme.TvColors
import kotlinx.coroutines.launch

@Composable
fun Conversation(
    state: ConversationState,
    look: ChatLook,
    onSend: (String) -> Unit,
    onLoadOlder: () -> Unit,
    onOpenMedia: (MediaItem, FocusRequester) -> Unit,
) {
    val chatId = state.chat.id
    // Newest first, because the list is laid out from the bottom.
    val messages = remember(state.messages) { state.messages.asReversed() }
    val list = remember(chatId) { androidx.compose.foundation.lazy.LazyListState() }
    val newest = remember(chatId) { FocusRequester() }
    var landed by remember(chatId) { mutableStateOf(false) }
    var reading by remember(chatId) { mutableStateOf<MessageItem?>(null) }

    LaunchedEffect(chatId, state.loading, messages.isEmpty()) {
        if (!landed && !state.loading && messages.isNotEmpty()) {
            landed = true
            list.scrollToItem(0)
            withFrameNanos { }
            runCatching { newest.requestFocus() }
        }
    }
    // Follow new messages only while the reader is already at the bottom.
    LaunchedEffect(messages.firstOrNull()?.id) {
        if (list.firstVisibleItemIndex <= 2) list.animateScrollToItem(0)
    }
    val nearStart by remember(chatId) {
        derivedStateOf {
            val info = list.layoutInfo
            info.totalItemsCount > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 10
        }
    }
    LaunchedEffect(nearStart, messages.size, state.loading) {
        if (nearStart && !state.loading) onLoadOlder()
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 40.dp, top = 24.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(state.chat.title, chatId, state.chat.photoFileId, state.chat.photoMini, 36.dp)
            Text(
                state.chat.title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                messages.isNotEmpty() -> TextSize(look.text) { LazyColumn(
                    state = list,
                    reverseLayout = true,
                    modifier = Modifier.fillMaxSize().focusRestorer(newest),
                    contentPadding = PaddingValues(start = 24.dp, end = 40.dp, top = 8.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(look.gap.dp),
                ) {
                    itemsIndexed(messages, key = { _, message -> message.id }) { index, message ->
                        val older = messages.getOrNull(index + 1)
                        Column(Modifier.fillMaxWidth()) {
                            if (older?.day != message.day) Notice(message.day)
                            MessageRow(
                                message = message,
                                look = look,
                                showSender = message.sender.isNotEmpty() &&
                                    (older == null || older.sender != message.sender || older.service || older.day != message.day),
                                modifier = if (index == 0) Modifier.focusRequester(newest) else Modifier,
                                onOpenMedia = onOpenMedia,
                                onRead = { reading = message },
                            )
                        }
                    }
                } }
                state.loading -> Spinner(Modifier.align(Alignment.Center))
                state.error == null -> Text(
                    "No messages yet.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = TvColors.TextQuiet,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
        state.error?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = TvColors.Rose,
                modifier = Modifier.padding(start = 24.dp, end = 40.dp, bottom = 6.dp),
            )
        }
        if (state.canWrite) Composer(chatId, onSend)
    }

    reading?.let { message -> Reader(message, look) { reading = null } }
}

/** Text at its own size, whatever the size is in the rest of the app. */
@Composable
internal fun TextSize(percent: Int, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, LocalResources.current.configuration.fontScale * percent / 100f), content = content)
}

/** Two messages in [look], for Settings. The remote passes them by. */
@Composable
internal fun ChatSample(look: ChatLook) = TextSize(look.text) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(look.gap.dp)) {
        val still = Modifier.focusProperties { canFocus = false }
        MessageRow(MessageItem(1, "Are we still watching the new episode tonight?", "20:14", "", sender = "Asha"), look, true, still, { _, _ -> }, {})
        MessageRow(MessageItem(2, "Yes! Nine o'clock, and I'm bringing snacks.", "20:15", "", mine = true, state = SendState.READ), look, false, still, { _, _ -> }, {})
    }
}

@Composable
private fun Notice(text: String, modifier: Modifier = Modifier) = Text(
    text,
    style = MaterialTheme.typography.labelSmall,
    color = TvColors.TextQuiet,
    textAlign = TextAlign.Center,
    modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
)

@Composable
private fun MessageRow(
    message: MessageItem,
    look: ChatLook,
    showSender: Boolean,
    modifier: Modifier,
    onOpenMedia: (MediaItem, FocusRequester) -> Unit,
    onRead: () -> Unit,
) {
    if (message.service) {
        // Focusable, so the remote can scroll through long runs of these.
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            LampSurface({}, modifier, RoundedCornerShape(50), contentColor = TvColors.TextQuiet) {
                Text(
                    message.text,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
        return
    }
    val self = remember { FocusRequester() }
    val mine = if (message.mine) BubbleColors[look.color.coerceIn(BubbleColors.indices)].second else TvColors.Haze
    var cut by remember(message.text) { mutableStateOf(false) }
    val media = message.media
    Box(Modifier.fillMaxWidth(), contentAlignment = if (message.mine) Alignment.CenterEnd else Alignment.CenterStart) {
        LampSurface(
            onClick = {
                when {
                    media != null -> onOpenMedia(media, self)
                    cut -> onRead()
                }
            },
            modifier = modifier.focusRequester(self).widthIn(max = look.width.dp),
            shape = look.corners.dp.let { round ->
                val tail = minOf(round, 4.dp)
                if (message.mine) RoundedCornerShape(round, round, tail, round) else RoundedCornerShape(round, round, round, tail)
            },
            color = mine,
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (showSender) {
                    Text(message.sender, style = MaterialTheme.typography.labelMedium, color = quiet(), maxLines = 1)
                }
                if (media != null) MediaPreview(media, (look.width * 0.71f).dp)
                if (message.text.isNotEmpty()) {
                    Text(
                        message.text,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = MAX_LINES,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { cut = it.hasVisualOverflow },
                    )
                    if (cut && media == null) {
                        Text("Press OK to read it all", style = MaterialTheme.typography.labelSmall, color = quiet())
                    }
                }
                Row(
                    Modifier.align(Alignment.End),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(message.time, style = MaterialTheme.typography.labelSmall, color = quiet())
                    when (message.state) {
                        SendState.NONE -> Unit
                        SendState.SENDING -> TvIcon(R.drawable.ic_clock, 14.dp, quiet(), "Sending")
                        SendState.SENT -> TvIcon(R.drawable.ic_check, 14.dp, quiet(), "Sent")
                        SendState.READ -> TvIcon(R.drawable.ic_check_all, 14.dp, quiet(), "Read")
                        SendState.FAILED -> TvIcon(R.drawable.ic_error, 14.dp, TvColors.Rose, "Not sent")
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaPreview(media: MediaItem, wide: Dp) {
    if (media.kind == MediaKind.VIDEO || media.kind == MediaKind.PHOTO) {
        val ratio = if (media.width > 0 && media.height > 0) {
            (media.width.toFloat() / media.height).coerceIn(0.8f, 2.2f)
        } else {
            16f / 9f
        }
        Box(
            Modifier.width(if (ratio < 1.1f) wide * 0.63f else wide).aspectRatio(ratio)
                .clip(RoundedCornerShape(10.dp)).background(TvColors.Night),
        ) {
            if (media.kind == MediaKind.PHOTO) {
                Box(Modifier.align(Alignment.Center)) { TvIcon(media.kind.icon, 36.dp, TvColors.Ash) }
            }
            TelegramImage(media.thumbFileId, media.miniThumb, Modifier.fillMaxSize())
            if (media.kind == MediaKind.VIDEO) {
                Box(
                    Modifier.align(Alignment.Center).size(44.dp).background(TvColors.Night.copy(alpha = 0.7f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { TvIcon(R.drawable.ic_play, 28.dp, TvColors.Text, "Play") }
                val length = formatDuration(media.durationSec).ifEmpty { formatSize(media.sizeBytes) }
                if (length.isNotEmpty()) {
                    Text(
                        length,
                        style = MaterialTheme.typography.labelSmall,
                        color = TvColors.Text,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                            .background(TvColors.Night.copy(alpha = 0.75f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
        }
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        TvIcon(media.kind.icon, 26.dp)
        Column {
            Text(media.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val detail = when (media.kind) {
                MediaKind.LINK -> media.url
                MediaKind.AUDIO -> formatDuration(media.durationSec)
                else -> formatSize(media.sizeBytes)
            }
            if (detail.isNotEmpty()) {
                Text(detail, style = MaterialTheme.typography.labelSmall, color = quiet(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Composer(chatId: Long, onSend: (String) -> Unit) {
    var draft by remember(chatId) { mutableStateOf("") }
    val submit = {
        if (draft.isNotBlank()) {
            onSend(draft)
            draft = ""
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 40.dp, top = 4.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvTextField(draft, { draft = it }, "Write a message", Modifier.weight(1f), action = ImeAction.Send, onAction = submit)
        LampSurface(submit, Modifier.size(46.dp), CircleShape, TvColors.Haze) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvIcon(R.drawable.ic_send, 20.dp, label = "Send")
            }
        }
    }
}

/** Full text of a long message. Up and Down scroll, Back closes. */
@Composable
private fun Reader(message: MessageItem, look: ChatLook, onClose: () -> Unit) {
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        val scroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        Column(
            Modifier
                .fillMaxSize()
                .background(TvColors.Night)
                .focusRequester(focus)
                .onPreviewKeyEvent { event ->
                    val step = when (event.key) {
                        Key.DirectionDown -> 260f
                        Key.DirectionUp -> -260f
                        else -> return@onPreviewKeyEvent false
                    }
                    if (event.type == KeyEventType.KeyDown) scope.launch { scroll.animateScrollBy(step) }
                    true
                }
                .focusable()
                .verticalScroll(scroll)
                .padding(vertical = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TextSize(look.text) { Column(Modifier.widthIn(max = 620.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (message.sender.isNotEmpty()) Text(message.sender, style = MaterialTheme.typography.titleMedium)
                Text(message.text, style = MaterialTheme.typography.bodyLarge, color = TvColors.Text)
                Text(piped(message.day, message.time), style = MaterialTheme.typography.labelSmall, color = TvColors.TextQuiet)
            } }
        }
    }
}

private const val MAX_LINES = 9
