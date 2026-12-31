package dev.teleplex.app.ui.chat

import androidx.compose.ui.graphics.Color

/** How chats look. Sizes are percentages, or dp. */
data class ChatLook(
    val text: Int = 100,
    val listText: Int = 100,
    val width: Int = 380,
    val corners: Int = 16,
    val gap: Int = 5,
    /** Place in [BubbleColors] for the person's own messages. */
    val color: Int = 0,
) {
    companion object {
        val Text = 70..200
        val Width = 260..600
        val Corners = 0..28
        val Gap = 1..20
    }
}

/** Dark enough for the light text on all of them. */
val BubbleColors: List<Pair<String, Color>> = listOf(
    "Garnet" to Color(0xFFC2183A),
    "Plum" to Color(0xFF6E2C66),
    "Indigo" to Color(0xFF3B3F94),
    "Teal" to Color(0xFF0E6468),
    "Forest" to Color(0xFF2B6640),
    "Graphite" to Color(0xFF4C4347),
)

/** The tabs in the person's [order], without the [hidden] ones. The main list is 0; folders not in the order go last. */
fun List<FolderTab>.arranged(order: List<Int>, hidden: Set<Int>): List<FolderTab> {
    val sorted = sortedBy { tab -> order.indexOf(tab.key).let { if (it < 0) Int.MAX_VALUE else it } }
    return sorted.filter { it.key !in hidden }.ifEmpty { sorted }
}

val FolderTab.key: Int get() = id ?: 0
