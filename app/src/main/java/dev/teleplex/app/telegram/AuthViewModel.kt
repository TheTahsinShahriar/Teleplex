package dev.teleplex.app.telegram

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi

/** Drives sign-in. QR is the default on a TV; the phone number is the fallback. */
class AuthViewModel(private val client: TelegramClient) : ViewModel() {

    val state: StateFlow<AuthState> = client.authState

    private val _usePhone = MutableStateFlow(false)
    val usePhone: StateFlow<Boolean> = _usePhone

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    init {
        viewModelScope.launch {
            client.authState.collect { state ->
                _busy.value = false
                if (state !is AuthState.WaitQrScan) _error.value = null
                if (state is AuthState.Ready) _usePhone.value = false
                if (state is AuthState.WaitPhone && !_usePhone.value) requestQr()
            }
        }
    }

    fun requestQr() = submit(TdApi.RequestQrCodeAuthentication(LongArray(0)))

    fun choosePhone() {
        _usePhone.value = true
        // A pending QR login has to be dropped before TDLib accepts a phone number.
        if (state.value is AuthState.WaitQrScan) submit(TdApi.LogOut())
    }

    fun chooseQr() {
        _usePhone.value = false
        restart()
    }

    /** Drops a half-finished sign-in and goes back to the first step. */
    fun restart() {
        if (state.value is AuthState.WaitPhone) {
            if (!_usePhone.value) requestQr()
        } else {
            submit(TdApi.LogOut())
        }
    }

    fun submitPhone(phone: String) = submit(TdApi.SetAuthenticationPhoneNumber(phone, null))
    fun submitCode(code: String) = submit(TdApi.CheckAuthenticationCode(code))
    fun submitPassword(password: String) = submit(TdApi.CheckAuthenticationPassword(password))
    fun submitEmail(email: String) = submit(TdApi.SetAuthenticationEmailAddress(email.trim()))
    fun submitEmailCode(code: String) =
        submit(TdApi.CheckAuthenticationEmailCode(TdApi.EmailAddressAuthenticationCode(code)))
    fun resendCode() = submit(TdApi.ResendAuthenticationCode(TdApi.ResendCodeReasonUserRequest()))
    fun signOut() = submit(TdApi.LogOut())

    private fun submit(function: TdApi.Function<TdApi.Ok>) {
        viewModelScope.launch {
            _busy.value = true
            _error.value = null
            try {
                client.call(function)
            } catch (e: TdException) {
                if (e.message.orEmpty().startsWith("API_ID_")) client.rejectKeys()
                _error.value = authMessage(e.code, e.message.orEmpty())
            } finally {
                _busy.value = false
            }
        }
    }
}

/** Turns Telegram's error codes into something a person can act on. */
internal fun authMessage(code: Int, message: String): String = when {
    message.startsWith("PHONE_NUMBER_INVALID") -> "That number isn't valid. Include the country code, like +44."
    message.startsWith("PHONE_NUMBER_BANNED") -> "Telegram has banned this phone number."
    message.startsWith("PHONE_CODE_INVALID") -> "That code isn't right. Check it and try again."
    message.startsWith("PHONE_CODE_EXPIRED") -> "That code has expired. Send a new one."
    message.startsWith("PASSWORD_HASH_INVALID") -> "That password isn't right. Try again."
    message.startsWith("EMAIL_") || message.startsWith("CODE_INVALID") -> "Telegram didn't accept that. Check it and try again."
    message.startsWith("API_ID_") -> "Telegram didn't accept the API keys."
    code == 429 -> {
        val seconds = Regex("\\d+").find(message)?.value?.toIntOrNull()
        if (seconds != null) "Too many tries. Wait ${waitText(seconds)} and try again."
        else "Too many tries. Wait a while and try again."
    }
    else -> "Telegram returned an error: $message"
}

private fun waitText(seconds: Int): String = when {
    seconds < 90 -> "$seconds seconds"
    seconds < 5400 -> "${(seconds + 59) / 60} minutes"
    else -> "${(seconds + 3599) / 3600} hours"
}
