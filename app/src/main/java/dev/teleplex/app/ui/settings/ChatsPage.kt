package dev.teleplex.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key as Button
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key as button
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.telegram.Telegram
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.telegram.TeleplexSettings.Key
import dev.teleplex.app.ui.chat.BubbleColors
import dev.teleplex.app.ui.chat.ChatLook
import dev.teleplex.app.ui.chat.ChatSample
import dev.teleplex.app.ui.chat.FolderTab
import dev.teleplex.app.ui.chat.arranged
import dev.teleplex.app.ui.chat.key
import dev.teleplex.app.ui.common.LampSurface
import dev.teleplex.app.ui.setup.FolderPicker
import dev.teleplex.app.ui.theme.TvColors

/** Left and Right move it, OK puts it back to [normal]. */
@Composable
internal fun SliderRow(title: String, value: Int, range: IntRange, step: Int, normal: Int, unit: String, onChange: (Int) -> Unit) {
    val now by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    LampSurface(
        { change(normal) },
        Modifier.fillMaxWidth()
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.first.toFloat()..range.last.toFloat()) }
            .onPreviewKeyEvent { event ->
                val by = when (event.button) {
                    Button.DirectionLeft -> -step
                    Button.DirectionRight -> step
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) (now + by).coerceIn(range).let { if (it != now) change(it) }
                true
            },
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 13.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            val part = (value - range.first).toFloat() / (range.last - range.first)
            Box(Modifier.width(210.dp).height(18.dp), contentAlignment = Alignment.CenterStart) {
                Box(Modifier.fillMaxWidth().height(4.dp).background(LocalContentColor.current.copy(alpha = 0.25f), CircleShape))
                Box(Modifier.fillMaxWidth(part).height(4.dp).background(TvColors.GarnetBright, CircleShape))
                Box(Modifier.padding(start = 192.dp * part).size(18.dp).background(TvColors.Lamp, CircleShape))
            }
            Text("$value$unit", Modifier.width(54.dp), style = MaterialTheme.typography.labelMedium, color = LocalContentColor.current.copy(alpha = 0.7f))
        }
    }
}

/** OK picks a row up, Up and Down move it, OK puts it down. */
@Composable
internal fun <T> MovableRows(items: List<T>, id: (T) -> Any, name: (Int, T) -> String, onMove: (List<T>) -> Unit) {
    var held by remember { mutableStateOf<Any?>(null) }
    val now by rememberUpdatedState(items)
    items.forEachIndexed { index, item ->
        key(id(item)) {
            val up = held == id(item)
            LampSurface(
                { held = if (up) null else id(item) },
                Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused && up) held = null }
                    .onPreviewKeyEvent { event ->
                        val by = when (event.button) {
                            Button.DirectionUp -> -1
                            Button.DirectionDown -> 1
                            else -> return@onPreviewKeyEvent false
                        }
                        if (!up) return@onPreviewKeyEvent false
                        val at = now.indexOfFirst { id(it) == id(item) }
                        if (event.type == KeyEventType.KeyDown && at + by in now.indices) onMove(now.toMutableList().apply { add(at + by, removeAt(at)) })
                        true
                    },
                color = if (up) TvColors.Garnet else androidx.compose.ui.graphics.Color.Transparent,
                focusedColor = if (up) TvColors.Garnet else TvColors.Spot,
            ) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name(index, item), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    Text(if (up) "Up and Down move it" else "OK to move", style = MaterialTheme.typography.labelMedium, color = LocalContentColor.current.copy(alpha = 0.7f))
                }
            }
        }
    }
}

/** Two bubbles that show what the sliders do. */
@Composable
internal fun ChatPreview(local: TeleplexSettings) {
    val revision by local.revision.collectAsState()
    val look = remember(revision) { local.chatLook }
    Column(Modifier.fillMaxWidth().padding(start = 40.dp, end = 40.dp, bottom = 12.dp)) { ChatSample(look) }
}

@Composable
internal fun ChatsPage(telegram: Telegram) {
    val local = telegram.settings.local
    val revision by local.revision.collectAsState()
    val look = remember(revision) { local.chatLook }
    val normal = remember { ChatLook() }
    fun set(change: ChatLook.() -> ChatLook) { local.chatLook = local.chatLook.change() }
    Text(
        "Left and Right move a slider. OK puts it back to normal.",
        style = MaterialTheme.typography.bodyMedium, color = TvColors.TextQuiet, modifier = Modifier.padding(start = 16.dp, bottom = 4.dp),
    )
    SliderRow("Message text", look.text, ChatLook.Text, 5, normal.text, "%") { set { copy(text = it) } }
    SliderRow("Bubble width", look.width, ChatLook.Width, 20, normal.width, "") { set { copy(width = it) } }
    SliderRow("Rounded corners", look.corners, ChatLook.Corners, 2, normal.corners, "") { set { copy(corners = it) } }
    SliderRow("Space between messages", look.gap, ChatLook.Gap, 1, normal.gap, "") { set { copy(gap = it) } }
    val (name, color) = BubbleColors[look.color.coerceIn(BubbleColors.indices)]
    SettingRow("Your bubble color", name, { set { copy(color = (this.color + 1) % BubbleColors.size) } }) { Box(Modifier.size(26.dp).background(color, CircleShape)) }
    Heading("Chat list")
    SliderRow("List text", look.listText, ChatLook.Text, 5, normal.listText, "%") { set { copy(listText = it) } }
    Toggle(local, Key.CHAT_PREVIEWS, "Show the last message", "Off fits more chats on the screen")
    Toggle(local, Key.CHAT_PHOTOS, "Show pictures", "The round ones beside each name")

    val folders by telegram.chats.folders.collectAsState()
    if (folders.isEmpty()) return
    var choosing by remember { mutableStateOf(false) }
    val tabs = remember(folders) { listOf(FolderTab(null, "All chats")) + folders.map { FolderTab(it.id, it.title) } }
    val shown = remember(tabs, revision) { tabs.arranged(local.folderOrder, local.hiddenFolders) }
    Heading("Folders, in order. The app opens on the first")
    MovableRows(shown, { it.key }, { _, it -> it.title }) { moved ->
        // Hidden ones keep a place, so they come back near where they were.
        local.folderOrder = moved.map { it.key } + tabs.map { it.key }.filter { id -> moved.none { it.key == id } }
    }
    SettingRow("Choose folders to show", "${shown.size} of ${tabs.size} shown", { choosing = true })
    if (choosing) FolderPicker(tabs.arranged(local.folderOrder, emptySet()), local) { choosing = false }
}
