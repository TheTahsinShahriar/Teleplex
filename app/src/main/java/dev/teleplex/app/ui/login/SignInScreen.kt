package dev.teleplex.app.ui.login

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.telegram.AuthState
import dev.teleplex.app.telegram.AuthViewModel
import dev.teleplex.app.ui.common.PillButton
import dev.teleplex.app.ui.common.QrImage
import dev.teleplex.app.ui.common.Spinner
import dev.teleplex.app.ui.common.TvTextField
import dev.teleplex.app.ui.setup.KeySetup
import dev.teleplex.app.ui.setup.LocalHub
import dev.teleplex.app.ui.theme.TvColors
import kotlinx.coroutines.delay

@Composable
fun SignInScreen(state: AuthState, auth: AuthViewModel) {
    val usePhone by auth.usePhone.collectAsStateWithLifecycle()
    val busy by auth.busy.collectAsStateWithLifecycle()
    val error by auth.error.collectAsStateWithLifecycle()
    BackHandler(enabled = state !is AuthState.WaitQrScan && (usePhone || state !is AuthState.WaitPhone)) { auth.chooseQr() }

    // One call site for both states, so focus survives the code arriving.
    if (state is AuthState.WaitQrScan || (state is AuthState.WaitPhone && !usePhone)) {
        QrStep((state as? AuthState.WaitQrScan)?.link, error, auth)
        return
    }
    when (state) {
        is AuthState.WaitPhone -> Step(
            "Sign in with your phone number", "Include the country code. Telegram will send you a code.",
            "+44 7700 900123", KeyboardType.Phone, "Send code", busy, error,
            clean = { text -> text.filter { it.isDigit() || it == '+' || it == ' ' } },
            onSubmit = { auth.submitPhone(it.replace(" ", "")) },
            other = "Use a QR code instead", onOther = auth::chooseQr,
        )
        is AuthState.WaitCode -> Step(
            "Enter your code",
            if (state.viaTelegram) "Telegram sent it to the app on your other devices."
            else "Telegram sent it to ${state.phone.ifEmpty { "your phone" }.let { if (it[0].isDigit()) "+$it" else it }}.",
            "Code", KeyboardType.Number, "Sign in", busy, error,
            clean = { text -> text.filter(Char::isLetterOrDigit) }, onSubmit = auth::submitCode,
            other = "Send a new code", onOther = auth::resendCode,
        )
        is AuthState.WaitPassword -> Step(
            "Enter your password",
            if (state.hint.isEmpty()) "Your account has two-step verification." else "Your account has two-step verification. Hint: ${state.hint}",
            "Password", KeyboardType.Password, "Sign in", busy, error, onSubmit = auth::submitPassword,
            other = "Start over", onOther = auth::chooseQr,
        )
        is AuthState.WaitEmail -> Step(
            "Add an email address", "Telegram asks for one to send your sign-in codes to.",
            "Email", KeyboardType.Email, "Send code", busy, error, onSubmit = auth::submitEmail,
            other = "Start over", onOther = auth::chooseQr,
        )
        is AuthState.WaitEmailCode -> Step(
            "Enter your code", "Telegram sent it to ${state.pattern.ifEmpty { "your email" }}.",
            "Code", KeyboardType.Number, "Sign in", busy, error, onSubmit = auth::submitEmailCode,
            other = "Start over", onOther = auth::chooseQr,
        )
        is AuthState.WaitRegistration -> Problem(
            "This number has no Telegram account",
            "Create one in the Telegram app on your phone, then come back and sign in here.",
            "Start over", auth::chooseQr,
        )
        is AuthState.Unsupported -> Problem(
            "Teleplex can't run on this device",
            "It needs Telegram's library for ARM processors, which didn't load here. Most Android TV boxes and sticks are supported.",
        )
        is AuthState.MissingCredentials -> KeySetup(LocalHub.current, state.rejected)
        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner(size = 44.dp) }
    }
}

@Composable
private fun QrStep(link: String?, error: String?, auth: AuthViewModel) {
    val button = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // The first tries can be lost while the phone screen and its keyboard are closing.
        repeat(20) {
            if (!focused) runCatching { button.requestFocus() }
            delay(100)
        }
    }
    Row(
        Modifier.fillMaxSize().padding(horizontal = 72.dp),
        horizontalArrangement = Arrangement.spacedBy(64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Your Telegram chats and videos, on the big screen", style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(4.dp))
            listOf(
                "Open Telegram on your phone",
                "Go to Settings, then Devices, then Link Desktop Device",
                "Point your phone at this code",
            ).forEachIndexed { index, step ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("${index + 1}", style = MaterialTheme.typography.titleMedium, color = TvColors.Rose)
                    Text(step, style = MaterialTheme.typography.bodyLarge)
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Use a phone number", auth::choosePhone, Modifier.focusRequester(button).onFocusChanged { focused = it.isFocused })
                if (error != null && link == null) PillButton("Try again", auth::requestQr)
            }
            if (error != null) Text(error, style = MaterialTheme.typography.bodyMedium, color = TvColors.Rose)
        }
        Box(
            Modifier.size(292.dp).clip(RoundedCornerShape(24.dp)).background(if (link != null) Color.White else TvColors.Dusk),
            contentAlignment = Alignment.Center,
        ) {
            if (link != null) QrImage(link, 280.dp) else if (error == null) Spinner()
        }
    }
}

@Composable
private fun Step(
    title: String,
    detail: String,
    hint: String,
    type: KeyboardType,
    submit: String,
    busy: Boolean,
    error: String?,
    onSubmit: (String) -> Unit,
    other: String,
    onOther: () -> Unit,
    clean: (String) -> String = { it },
) {
    var value by remember(title) { mutableStateOf("") }
    val field = remember { FocusRequester() }
    LaunchedEffect(title) { field.requestFocus() }
    val send = { if (value.isNotBlank() && !busy) onSubmit(value) }
    Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.headlineMedium)
            Text(detail, style = MaterialTheme.typography.bodyLarge, color = TvColors.TextQuiet)
            Spacer(Modifier.height(6.dp))
            TvTextField(value, { value = clean(it) }, hint, Modifier.fillMaxWidth().focusRequester(field), type = type, editAtOnce = true, onAction = send)
            if (error != null) Text(error, style = MaterialTheme.typography.bodyMedium, color = TvColors.Rose)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                PillButton(submit, send, color = TvColors.Garnet)
                PillButton(other, onOther)
                if (busy) Spinner(size = 24.dp)
            }
        }
    }
}

@Composable
private fun Problem(title: String, detail: String, action: String? = null, onAction: () -> Unit = {}) {
    val button = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (action != null) button.requestFocus() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.headlineMedium)
            Text(detail, style = MaterialTheme.typography.bodyLarge, color = TvColors.TextQuiet)
            if (action != null) PillButton(action, onAction, Modifier.focusRequester(button))
        }
    }
}
