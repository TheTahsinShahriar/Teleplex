package dev.teleplex.app.player

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.teleplex.app.R
import dev.teleplex.app.ui.common.TvIcon
import dev.teleplex.app.ui.media.formatDuration
import dev.teleplex.app.ui.theme.TvColors

internal fun clock(ms: Long): String = formatDuration((ms / 1000).toInt()).ifEmpty { "0:00" }

/** Over a picture the remote's place is a pale fill: an outline alone gets lost in a bright scene. */
@Composable
internal fun PlayerSurface(onClick: () -> Unit, shape: Shape, color: Color, modifier: Modifier, scale: Float, onHold: (() -> Unit)? = null, content: @Composable () -> Unit) = Surface(
    onClick = onClick,
    onLongClick = onHold,
    modifier = modifier,
    shape = ClickableSurfaceDefaults.shape(shape),
    colors = ClickableSurfaceDefaults.colors(
        containerColor = color,
        contentColor = TvColors.Text,
        focusedContainerColor = TvColors.Spot,
        focusedContentColor = TvColors.Ink,
        pressedContainerColor = TvColors.Spot,
        pressedContentColor = TvColors.Ink,
    ),
    scale = ClickableSurfaceDefaults.scale(focusedScale = scale, pressedScale = 0.96f),
) { content() }

/** A round button in the middle of the controls. */
@Composable
internal fun RoundButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 46.dp) =
    PlayerSurface(onClick, CircleShape, Color.White.copy(alpha = 0.1f), modifier.size(size), 1.12f) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) { TvIcon(icon, size * 0.56f, label = label) }
    }

/** A button at the side that shows what's chosen now and opens a list. */
@Composable
internal fun ChoiceButton(@DrawableRes icon: Int, label: String, value: String, onClick: () -> Unit, modifier: Modifier = Modifier) =
    PlayerSurface(onClick, CircleShape, Color.White.copy(alpha = 0.1f), modifier.height(38.dp), 1.06f) {
        Row(
            Modifier.fillMaxHeight().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvIcon(icon, 20.dp, label = label)
            if (value.isNotEmpty()) {
                Text(value, Modifier.widthIn(max = 92.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }

/** The time bar. Focused, it thickens and Left and Right move through the video. */
@Composable
internal fun Scrubber(
    position: Long,
    buffered: Long,
    duration: Long,
    onStep: (direction: Int, repeats: Int) -> Unit,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val thick by animateDpAsState(if (focused) 7.dp else 4.dp, label = "bar")
    val knob by animateDpAsState(if (focused) 9.dp else 5.dp, label = "knob")
    Canvas(
        modifier.fillMaxWidth().height(22.dp)
            .onKeyEvent { event ->
                val direction = when (event.key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight -> 1
                    Key.DirectionCenter, Key.Enter -> 0
                    else -> return@onKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) {
                    if (direction != 0) onStep(direction, event.nativeKeyEvent.repeatCount)
                    else if (event.nativeKeyEvent.repeatCount == 0) onPress()
                }
                true
            }
            .focusable(interactionSource = interaction),
    ) {
        val length = duration.coerceAtLeast(1).toFloat()
        val line = thick.toPx()
        val top = (size.height - line) / 2
        fun bar(fraction: Float, color: Color) = drawRoundRect(
            color, Offset(0f, top), Size(size.width * fraction.coerceIn(0f, 1f), line), CornerRadius(line / 2),
        )
        bar(1f, Color.White.copy(alpha = 0.22f))
        bar(buffered / length, Color.White.copy(alpha = 0.32f))
        bar(position / length, TvColors.GarnetBright)
        val x = (size.width * (position / length).coerceIn(0f, 1f)).coerceIn(knob.toPx(), size.width - knob.toPx())
        drawCircle(if (focused) TvColors.Spot else TvColors.GarnetBright, knob.toPx(), Offset(x, size.height / 2))
    }
}

/** Says how far Left or Right has gone, at that side of the picture. */
@Composable
internal fun SkipMark(ms: Long, modifier: Modifier = Modifier) {
    val back = ms < 0
    Column(
        modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(24.dp)).padding(horizontal = 22.dp, vertical = 14.dp).widthIn(min = 72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TvIcon(if (back) R.drawable.ic_replay else R.drawable.ic_forward, 38.dp)
        val seconds = kotlin.math.abs(ms) / 1000
        Text(
            (if (back) "−" else "+") + if (seconds < 60) "${seconds}s" else clock(seconds * 1000),
            style = MaterialTheme.typography.titleSmall,
        )
    }
}

internal class MenuRow(val name: String, val detail: String, val chosen: Boolean, val onPick: () -> Unit)

/** The list that slides in from the right for speed, quality, audio and subtitles. */
@Composable
internal fun PlayerMenu(title: String, rows: List<MenuRow>, open: Boolean, modifier: Modifier = Modifier) {
    val start = rows.indexOfFirst { it.chosen }.coerceAtLeast(0)
    val first = remember(title) { FocusRequester() }
    LaunchedEffect(title) {
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    val holds by rememberUpdatedState(open)
    Column(
        modifier.fillMaxHeight().width(316.dp).background(TvColors.Panel.copy(alpha = 0.96f))
            .focusProperties { onExit = { if (holds) cancelFocusChange() } }.focusGroup(),
    ) {
        Text(title, Modifier.padding(start = 28.dp, top = 34.dp, bottom = 10.dp), style = MaterialTheme.typography.titleLarge)
        LazyColumn(
            state = rememberLazyListState((start - 2).coerceAtLeast(0)),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            itemsIndexed(rows) { index, row ->
                PlayerSurface(
                    row.onPick, RoundedCornerShape(12.dp), Color.Transparent,
                    Modifier.fillMaxWidth().then(if (index == start) Modifier.focusRequester(first) else Modifier), 1f,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(20.dp)) { if (row.chosen) TvIcon(R.drawable.ic_check, 20.dp, label = "Chosen") }
                        Column {
                            Text(row.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (row.detail.isNotEmpty()) {
                                Text(row.detail, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Offers the next episode over the last seconds of this one. */
@Composable
internal fun NextCard(next: NextUp, seconds: Int, onPlay: () -> Unit, focus: FocusRequester, modifier: Modifier = Modifier) {
    Column(
        modifier.width(300.dp).background(TvColors.Panel.copy(alpha = 0.94f), RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("Next in $seconds seconds", style = MaterialTheme.typography.labelMedium, color = TvColors.TextQuiet)
        Text(next.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(next.detail, style = MaterialTheme.typography.bodyMedium, color = TvColors.TextQuiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
        PlayerSurface(onPlay, CircleShape, TvColors.Garnet, Modifier.padding(top = 8.dp).focusRequester(focus), 1.04f) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TvIcon(R.drawable.ic_play, 18.dp)
                Text("Play now", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
