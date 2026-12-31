package dev.teleplex.app.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.R
import dev.teleplex.app.telegram.PinLock
import dev.teleplex.app.ui.theme.TvColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Something to do once the PIN of [lock] was given. */
private class Asked(val lock: PinLock, val title: String, val then: () -> Unit)

/** Runs an action right away, or after asking for the PIN when the lock has one. */
class PinGate {
    private var asked by mutableStateOf<Asked?>(null)

    fun pass(lock: PinLock, title: String, then: () -> Unit) {
        if (lock.isSet) asked = Asked(lock, title, then) else then()
    }

    @Composable
    internal fun Show() {
        asked?.let { now -> PinDialog(now.title, now.lock, { asked = null }) { asked = null; now.then() } }
    }
}

@Composable
fun rememberPinGate(): PinGate = remember { PinGate() }.also { it.Show() }

/** Asks for a PIN, or with [create] for a new one twice. The number keys of a remote work too. */
@Composable
fun PinDialog(title: String, lock: PinLock, onClose: () -> Unit, create: Boolean = false, onDone: () -> Unit) {
    var typed by remember { mutableStateOf("") }
    var first by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var wait by remember { mutableLongStateOf(if (create) 0L else lock.waitMs()) }
    val shake = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val start = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { start.requestFocus() } }
    LaunchedEffect(wait > 0) {
        while (wait > 0) {
            delay(500)
            wait = lock.waitMs()
        }
    }

    fun wrong(text: String) {
        problem = text
        typed = ""
        scope.launch { for (x in listOf(14f, -11f, 7f, 0f)) shake.animateTo(x, tween(55)) }
    }

    fun finish(pin: String) {
        if (create) {
            when (first) {
                null -> { first = pin; typed = ""; problem = "" }
                pin -> { checking = true; scope.launch { withContext(Dispatchers.Default) { lock.set(pin) }; onDone() } }
                else -> { first = null; wrong("Those two didn't match. Start again.") }
            }
            return
        }
        checking = true
        scope.launch {
            val right = withContext(Dispatchers.Default) { lock.check(pin) }
            checking = false
            if (right) return@launch onDone()
            wait = lock.waitMs()
            wrong("That PIN isn't right")
        }
    }

    fun type(digit: Char) {
        if (checking || wait > 0 || typed.length >= PinLock.LENGTH) return
        typed += digit
        if (typed.length == PinLock.LENGTH) finish(typed)
    }

    fun erase() {
        if (!checking) typed = typed.dropLast(1)
    }

    Dialog(onClose) {
        Column(
            Modifier.arrive(scale = 0.96f).background(TvColors.Dusk, RoundedCornerShape(24.dp)).padding(horizontal = 36.dp, vertical = 26.dp)
                .onPreviewKeyEvent { event ->
                    val code = event.nativeKeyEvent.keyCode
                    val digit = when (code) {
                        in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9 -> '0' + (code - android.view.KeyEvent.KEYCODE_0)
                        in android.view.KeyEvent.KEYCODE_NUMPAD_0..android.view.KeyEvent.KEYCODE_NUMPAD_9 -> '0' + (code - android.view.KeyEvent.KEYCODE_NUMPAD_0)
                        else -> null
                    }
                    if (digit == null && code != android.view.KeyEvent.KEYCODE_DEL) return@onPreviewKeyEvent false
                    if (event.type == KeyEventType.KeyDown) if (digit != null) type(digit) else erase()
                    true
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                if (first != null) "Type it once more" else title, Modifier.width(260.dp),
                style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center,
            )
            Row(Modifier.padding(vertical = 18.dp).graphicsLayer { translationX = shake.value.dp.toPx() }, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                repeat(PinLock.LENGTH) { Box(Modifier.size(14.dp).background(if (it < typed.length) TvColors.Spot else TvColors.Ash, CircleShape)) }
            }
            Text(
                if (wait > 0) "Too many tries. Wait ${(wait + 999) / 1000} seconds." else problem,
                Modifier.height(24.dp), style = MaterialTheme.typography.bodyMedium, color = TvColors.Rose, maxLines = 1,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("123", "456", "789", " 0<").forEach { line ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        line.forEach { key ->
                            if (key == ' ') Spacer(Modifier.size(54.dp, 46.dp)) else LampSurface(
                                { if (key == '<') erase() else type(key) },
                                Modifier.size(54.dp, 46.dp)
                                    .then(if (key == '1') Modifier.focusRequester(start) else Modifier)
                                    .then(if (key == '<') Modifier.semantics { contentDescription = "Delete" } else Modifier),
                                RoundedCornerShape(14.dp), TvColors.Haze,
                            ) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    if (key == '<') TvIcon(R.drawable.ic_backspace, 22.dp) else Text(key.toString(), style = MaterialTheme.typography.titleLarge)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
