package dev.teleplex.app.ui.common

import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.draw.clip
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.teleplex.app.hub.RemoteLink
import dev.teleplex.app.ui.theme.TvColors
import kotlinx.coroutines.delay

/** Every button and row in the app: it fills with [TvColors.Spot] while focused. Pictures use [SpotCard]. */
@Composable
fun LampSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
    color: Color = Color.Transparent,
    contentColor: Color = TvColors.Text,
    enabled: Boolean = true,
    focusedScale: Float = 1f,
    interaction: MutableInteractionSource = remember { MutableInteractionSource() },
    onHold: (() -> Unit)? = null,
    /** For cards that are mostly a picture, where a fill would hardly show. */
    ring: Boolean = false,
    focusedColor: Color = if (ring) TvColors.Focus else TvColors.Spot,
    content: @Composable BoxScope.() -> Unit,
) = Surface(
    onClick = onClick,
    onLongClick = onHold,
    modifier = modifier,
    enabled = enabled,
    shape = ClickableSurfaceDefaults.shape(shape = shape),
    colors = ClickableSurfaceDefaults.colors(
        containerColor = color,
        contentColor = contentColor,
        focusedContainerColor = focusedColor,
        focusedContentColor = if (focusedColor == TvColors.Spot) TvColors.Ink else TvColors.Text,
        pressedContainerColor = focusedColor,
        pressedContentColor = if (focusedColor == TvColors.Spot) TvColors.Ink else TvColors.Text,
        disabledContainerColor = color,
        disabledContentColor = contentColor.copy(alpha = 0.4f),
    ),
    border = ClickableSurfaceDefaults.border(
        focusedBorder = if (ring) Border(BorderStroke(3.dp, TvColors.Spot), shape = shape) else Border.None,
        pressedBorder = if (ring) Border(BorderStroke(3.dp, TvColors.Spot), shape = shape) else Border.None,
    ),
    scale = ClickableSurfaceDefaults.scale(focusedScale = focusedScale, pressedScale = 0.98f),
    interactionSource = interaction,
    content = content,
)

/** The room [SpotCard] keeps around its picture for the ring. */
val Ring = 4.dp

/** A picture the remote can land on: the ring is the surface showing around it. */
@Composable
fun SpotCard(
    onClick: () -> Unit,
    onHold: (() -> Unit)?,
    modifier: Modifier = Modifier,
    interaction: MutableInteractionSource = remember { MutableInteractionSource() },
    round: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) = Surface(
    onClick = onClick,
    onLongClick = onHold,
    modifier = modifier,
    shape = ClickableSurfaceDefaults.shape(if (round) CircleShape else RoundedCornerShape(14.dp)),
    colors = ClickableSurfaceDefaults.colors(
        containerColor = Color.Transparent, contentColor = TvColors.Text,
        focusedContainerColor = TvColors.Spot, focusedContentColor = TvColors.Text,
        pressedContainerColor = TvColors.Spot, pressedContentColor = TvColors.Text,
    ),
    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f, pressedScale = 0.98f),
    interactionSource = interaction,
) { Box(Modifier.padding(Ring).clip(if (round) CircleShape else RoundedCornerShape(10.dp)), content = content) }

/** An illustration, sized by its width. It repeats what the text says, so screen readers skip it. */
@Composable
fun Art(@DrawableRes id: Int, width: Dp, modifier: Modifier = Modifier) =
    Image(painterResource(id), null, modifier.width(width), contentScale = ContentScale.FillWidth)

/** Quieter version of whatever the current text color is, so it works lit and unlit. */
@Composable
fun quiet(): Color = LocalContentColor.current.copy(alpha = 0.7f)

@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    color: Color = TvColors.Haze,
) {
    LampSurface(onClick, modifier, RoundedCornerShape(50), color, enabled = enabled) {
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) TvIcon(icon, 18.dp)
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

/** Calls [onRest] once the remote has settled here, so running past costs nothing. */
@Composable
fun OnRest(interaction: MutableInteractionSource, onRest: () -> Unit) {
    val focused by interaction.collectIsFocusedAsState()
    val now by rememberUpdatedState(onRest)
    LaunchedEffect(focused) {
        if (focused) {
            delay(180)
            now()
        }
    }
}

/** Makes the remote enter a group at [chosen]. Put it before the group. */
fun Modifier.enterAt(chosen: FocusRequester): Modifier = focusProperties { onEnter = { runCatching { chosen.requestFocus() } } }

/** A tab in a row of them, chosen by moving to it. The row needs [enterAt] with the same [chosen], or passing through would switch. */
@Composable
fun Tab(text: String, selected: Boolean, chosen: FocusRequester, onSelect: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    OnRest(interaction) { if (!selected) onSelect() }
    LampSurface(
        onSelect, if (selected) Modifier.focusRequester(chosen) else Modifier, RoundedCornerShape(50), interaction = interaction,
        color = if (selected) TvColors.Garnet else TvColors.Dusk,
        contentColor = if (selected) TvColors.Text else TvColors.TextQuiet,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

@Composable
fun TvIcon(@DrawableRes icon: Int, size: Dp, tint: Color = LocalContentColor.current, label: String? = null) =
    Icon(painterResource(icon), label, Modifier.size(size), tint)

/**
 * Single-line input. Focus alone never opens the on-screen keyboard, so the D-pad can pass
 * over it; OK starts editing, unless [editAtOnce].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    type: KeyboardType = KeyboardType.Text,
    action: ImeAction = ImeAction.Done,
    editAtOnce: Boolean = false,
    onAction: () -> Unit = {},
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val soft = if (focused) TvColors.Ink.copy(alpha = 0.7f) else TvColors.TextQuiet
    val shape = RoundedCornerShape(12.dp)
    val focus = LocalFocusManager.current
    var editing by remember { mutableStateOf(editAtOnce) }
    var hadFocus by remember { mutableStateOf(false) }
    val keyboardOpen = WindowInsets.isImeVisible
    // Closing the keyboard with Back ends editing; the first run is before it has opened.
    var keyboardSeen by remember { mutableStateOf(false) }
    LaunchedEffect(keyboardOpen) {
        if (!keyboardOpen && keyboardSeen) editing = false
        keyboardSeen = keyboardOpen
    }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(editing) {
        if (editing) {
            // The input session starts a moment after the field takes focus.
            delay(150)
            keyboard?.show()
        }
    }
    // Text typed on a paired phone. Passwords stay out of it: the phone page isn't encrypted.
    val change by rememberUpdatedState(onValueChange)
    val submit by rememberUpdatedState(onAction)
    if (focused && type != KeyboardType.Password) {
        DisposableEffect(Unit) {
            RemoteLink.textBoxFocused = true
            onDispose { RemoteLink.textBoxFocused = false }
        }
        LaunchedEffect(Unit) {
            RemoteLink.typed.collect {
                change(it)
                delay(50)
                submit()
            }
        }
    }
    fun onKey(event: KeyEvent): Boolean {
        if (editing && !keyboardOpen && event.key == Key.DirectionCenter) {
            if (event.type == KeyEventType.KeyDown) keyboard?.show()
            return true
        }
        val direction = when (event.key) {
            Key.DirectionUp -> FocusDirection.Up
            Key.DirectionDown -> FocusDirection.Down
            Key.DirectionLeft -> FocusDirection.Left
            Key.DirectionRight -> FocusDirection.Right
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> null
            else -> return false
        }
        val down = event.type == KeyEventType.KeyDown
        return when {
            direction == null -> !editing.also { if (down) editing = true }
            editing && (direction == FocusDirection.Left || direction == FocusDirection.Right) -> false
            else -> true.also { if (down) focus.moveFocus(direction) }
        }
    }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .onFocusChanged { if (it.isFocused) hadFocus = true else if (hadFocus) editing = false }
            .onPreviewKeyEvent(::onKey),
        readOnly = !editing,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = if (focused) TvColors.Ink else TvColors.Text),
        cursorBrush = SolidColor(TvColors.Garnet),
        interactionSource = interaction,
        visualTransformation = if (type == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = action),
        keyboardActions = KeyboardActions(onAny = { editing = false; onAction() }),
        decorationBox = { field ->
            Row(
                Modifier
                    .background(if (focused) TvColors.Spot else TvColors.Haze, shape)
                    .heightIn(min = 46.dp)
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) TvIcon(icon, 20.dp, soft)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(hint, style = MaterialTheme.typography.bodyLarge, color = soft, maxLines = 1)
                    }
                    field()
                }
            }
        },
    )
}

@Composable
fun Spinner(modifier: Modifier = Modifier, size: Dp = 32.dp) {
    val angle by rememberInfiniteTransition(label = "spinner").animateFloat(
        0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "angle",
    )
    Canvas(modifier.size(size)) {
        val stroke = Stroke(this.size.width * 0.11f, cap = StrokeCap.Round)
        drawArc(TvColors.Haze, 0f, 360f, false, style = stroke)
        drawArc(TvColors.Lamp, angle, 90f, false, style = stroke)
    }
}

@Composable
fun ProgressLine(fraction: Float, modifier: Modifier = Modifier, color: Color = TvColors.Lamp) {
    Box(modifier.fillMaxWidth().heightIn(min = 4.dp).background(TvColors.Text.copy(alpha = 0.25f), RoundedCornerShape(50))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).heightIn(min = 4.dp).background(color, RoundedCornerShape(50)))
    }
}
