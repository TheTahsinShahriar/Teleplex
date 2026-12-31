package dev.teleplex.app.telegram

import android.content.Context
import android.os.Build
import android.util.Log
import dev.teleplex.app.BuildConfig
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi

/** A TDLib request that came back as an error. */
class TdException(val code: Int, message: String) : Exception(message)

/** Sends requests to TDLib; separate from [TelegramClient] so it can be faked in tests. */
interface TdRequests {
    /** Sends a request and returns its result, or throws [TdException]. */
    suspend fun <T : TdApi.Object> call(function: TdApi.Function<T>): T
}

/** Where the sign-in flow currently is. */
sealed interface AuthState {
    data object Starting : AuthState
    /** TDLib's native library can't load on this device. */
    data object Unsupported : AuthState
    /** No Telegram API id and hash yet; [rejected] when Telegram refused the ones entered. */
    data class MissingCredentials(val rejected: Boolean) : AuthState
    data object WaitPhone : AuthState
    data class WaitQrScan(val link: String) : AuthState
    data class WaitCode(val phone: String, val viaTelegram: Boolean) : AuthState
    data class WaitPassword(val hint: String) : AuthState
    data object WaitEmail : AuthState
    data class WaitEmailCode(val pattern: String) : AuthState
    data object WaitRegistration : AuthState
    data object SigningOut : AuthState
    data object Ready : AuthState
}

/**
 * Owns the TDLib client. TDLib clients are single-use: once closed (after a sign-out)
 * a fresh one is created, so signing in again works without restarting the app.
 *
 * Update listeners run on TDLib's own thread, in order, and nothing is dropped.
 * Register them before calling [start]: folders and chats arrive right away.
 */
class TelegramClient(context: Context) : TdRequests {

    val filesPath: String = context.filesDir.absolutePath
    private val listeners = CopyOnWriteArrayList<(TdApi.Object) -> Unit>()
    private val lock = Any()

    private class ApiKeys(val id: Int, val hash: String)

    private val keyStore = context.getSharedPreferences("telegram_keys", Context.MODE_PRIVATE)
    @Volatile private var keys: ApiKeys? = when {
        keyStore.getInt("id", 0) != 0 -> ApiKeys(keyStore.getInt("id", 0), keyStore.getString("hash", null).orEmpty())
        BuildConfig.TELEGRAM_API_ID != 0 -> ApiKeys(BuildConfig.TELEGRAM_API_ID, BuildConfig.TELEGRAM_API_HASH)
        else -> null
    }

    @Volatile private var client: Client? = null

    private val _authState = MutableStateFlow<AuthState>(AuthState.Starting)
    val authState: StateFlow<AuthState> = _authState

    private val _online = MutableStateFlow(false)
    /** True once TDLib is connected to Telegram and caught up. */
    val online: StateFlow<Boolean> = _online

    /** Set while closing for a backup: nothing else hears of it, and no new client is made. */
    @Volatile private var closing: CompletableDeferred<Unit>? = null

    /** Closes TDLib so its files hold still. Only a restart of the app brings it back. */
    suspend fun shutdown() {
        val current = synchronized(lock) { client } ?: return
        val closed = CompletableDeferred<Unit>()
        closing = closed
        current.send(TdApi.Close()) {}
        withTimeout(30_000) { closed.await() }
    }

    fun addListener(listener: (TdApi.Object) -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: (TdApi.Object) -> Unit) {
        listeners -= listener
    }

    fun start() {
        try {
            Client.setLogMessageHandler(0) { _, message -> Log.e(TAG, message) }
            Client.execute(TdApi.SetLogVerbosityLevel(1))
            createOrAsk(rejected = false)
        } catch (e: UnsatisfiedLinkError) {
            Log.e(TAG, "TDLib native library is not available on this device", e)
            _authState.value = AuthState.Unsupported
        } catch (e: Client.ExecutionException) {
            Log.w(TAG, "TDLib log setup failed", e)
            createOrAsk(rejected = false)
        }
    }

    private fun createOrAsk(rejected: Boolean) = synchronized(lock) {
        if (keys == null) {
            client = null
            _authState.value = AuthState.MissingCredentials(rejected)
        } else {
            _authState.value = AuthState.Starting
            client = Client.create(::onUpdate, { Log.e(TAG, "update handler failed", it) }, null)
        }
    }

    /** Uses the id and hash someone created at my.telegram.org. They stay on this TV. */
    fun setKeys(id: Int, hash: String) = synchronized(lock) {
        if (_authState.value !is AuthState.MissingCredentials) return@synchronized
        keyStore.edit().putInt("id", id).putString("hash", hash).apply()
        keys = ApiKeys(id, hash)
        createOrAsk(rejected = false)
    }

    /** Telegram refused the keys, so ask for them again. */
    fun rejectKeys() {
        keyStore.edit().clear().apply()
        keys = null
        client?.send(TdApi.Close()) {}
    }

    private fun onUpdate(update: TdApi.Object) {
        closing?.let { closed ->
            if (update is TdApi.UpdateAuthorizationState && update.authorizationState is TdApi.AuthorizationStateClosed) closed.complete(Unit)
            return
        }
        when (update) {
            is TdApi.UpdateAuthorizationState -> onAuthState(update.authorizationState)
            is TdApi.UpdateConnectionState ->
                _online.value = update.state is TdApi.ConnectionStateReady
        }
        for (listener in listeners) {
            try {
                listener(update)
            } catch (e: Exception) {
                Log.e(TAG, "listener failed on ${update.javaClass.simpleName}", e)
            }
        }
    }

    private fun onAuthState(state: TdApi.AuthorizationState) {
        if (state is TdApi.AuthorizationStateClosed) {
            _online.value = false
            return createOrAsk(rejected = true)
        }
        _authState.value = when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                sendParameters()
                AuthState.Starting
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> AuthState.WaitPhone
            is TdApi.AuthorizationStateWaitOtherDeviceConfirmation -> AuthState.WaitQrScan(state.link)
            is TdApi.AuthorizationStateWaitCode -> AuthState.WaitCode(
                phone = state.codeInfo?.phoneNumber.orEmpty(),
                viaTelegram = state.codeInfo?.type is TdApi.AuthenticationCodeTypeTelegramMessage,
            )
            is TdApi.AuthorizationStateWaitPassword -> AuthState.WaitPassword(state.passwordHint.orEmpty())
            is TdApi.AuthorizationStateWaitEmailAddress -> AuthState.WaitEmail
            is TdApi.AuthorizationStateWaitEmailCode ->
                AuthState.WaitEmailCode(state.codeInfo?.emailAddressPattern.orEmpty())
            is TdApi.AuthorizationStateWaitRegistration -> AuthState.WaitRegistration
            is TdApi.AuthorizationStateReady -> AuthState.Ready
            is TdApi.AuthorizationStateLoggingOut, is TdApi.AuthorizationStateClosing -> AuthState.SigningOut
            else -> AuthState.Starting
        }
    }

    private fun sendParameters() {
        val keys = keys ?: return
        val dir = "$filesPath/tdlib"
        val request = TdApi.SetTdlibParameters(
            /* useTestDc = */ false,
            /* databaseDirectory = */ dir,
            /* filesDirectory = */ dir,
            /* databaseEncryptionKey = */ ByteArray(0),
            /* useFileDatabase = */ true,
            /* useChatInfoDatabase = */ true,
            /* useMessageDatabase = */ true,
            /* useSecretChats = */ false,
            /* apiId = */ keys.id,
            /* apiHash = */ keys.hash,
            /* systemLanguageCode = */ Locale.getDefault().language.ifEmpty { "en" },
            /* deviceModel = */ Build.MODEL,
            /* systemVersion = */ Build.VERSION.RELEASE,
            /* applicationVersion = */ BuildConfig.VERSION_NAME,
        )
        synchronized(lock) { client }?.send(request) { result ->
            if (result is TdApi.Error) Log.e(TAG, "TDLib setup failed: ${result.code} ${result.message}")
        }
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : TdApi.Object> call(function: TdApi.Function<T>): T =
        suspendCancellableCoroutine { cont ->
            val current = client
            if (current == null) {
                cont.resumeWithException(TdException(400, "Telegram isn't running"))
                return@suspendCancellableCoroutine
            }
            current.send(function) { result ->
                if (!cont.isActive) return@send
                if (result is TdApi.Error) {
                    cont.resumeWithException(TdException(result.code, result.message.orEmpty()))
                } else {
                    cont.resume(result as T)
                }
            }
        }

    /** Like [call], but logs the error and returns null. */
    suspend fun <T : TdApi.Object> callOrNull(function: TdApi.Function<T>): T? = try {
        call(function)
    } catch (e: TdException) {
        Log.w(TAG, "${function.javaClass.simpleName} failed: ${e.code} ${e.message}")
        null
    }

    private companion object {
        const val TAG = "Teleplex"
    }
}
