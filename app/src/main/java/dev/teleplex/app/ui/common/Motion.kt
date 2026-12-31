package dev.teleplex.app.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Quick to start and slow to settle, so a page never keeps the remote waiting. */
val Settle = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

/**
 * Fades something in from a little way off, when it first appears and each time [key] changes.
 * Only the finished layer moves, which even a slow TV can do. Android's own setting turns it off.
 */
@Composable
fun Modifier.arrive(key: Any? = Unit, x: Dp = 0.dp, y: Dp = 0.dp, scale: Float = 1f, millis: Int = 260): Modifier {
    val at = remember(key) { Animatable(0f) }
    LaunchedEffect(at) { at.animateTo(1f, tween(millis, easing = Settle)) }
    return graphicsLayer {
        val left = 1f - at.value
        alpha = at.value
        translationX = x.toPx() * left
        translationY = y.toPx() * left
        scaleX = 1f - (1f - scale) * left
        scaleY = scaleX
    }
}
