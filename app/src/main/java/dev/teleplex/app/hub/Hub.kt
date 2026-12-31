package dev.teleplex.app.hub

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inspector.WindowInspector
import dev.teleplex.app.R
import dev.teleplex.app.backup.Backup
import dev.teleplex.app.library.LibraryCore
import dev.teleplex.app.player.IntroMark
import dev.teleplex.app.player.TvPower
import dev.teleplex.app.telegram.TelegramClient
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.telegram.TeleplexSettings.Key
import dev.teleplex.app.update.Updater
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking

data class NowPlaying(val title: String, val detail: String, val positionMs: Long, val durationMs: Long, val playing: Boolean, val speed: Float, /** Null when it isn't a show. */ val intro: IntroState? = null)

enum class IntroState { NONE, STARTED, SET }

/** What the phone asks the screens to do, and what they tell it. */
object RemoteLink {
    sealed interface Command {
        data class Play(val titleKey: String) : Command
        data class Search(val text: String) : Command
        data object Home : Command
    }

    /** For the streaming home. */
    val commands = MutableSharedFlow<Command>(extraBufferCapacity = 4)
    /** For whichever text box has focus. */
    val typed = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** For the player, in milliseconds. */
    val seeks = MutableSharedFlow<Long>(extraBufferCapacity = 4)
    val speeds = MutableSharedFlow<Float>(extraBufferCapacity = 4)
    /** For the player: marks a show's opening at the current position. */
    val intros = MutableSharedFlow<IntroMark>(extraBufferCapacity = 4)
    /** A file picked on the TV's home screen, until the streaming home has it playing. */
    val open = MutableStateFlow<String?>(null)
    val nowPlaying = MutableStateFlow<NowPlaying?>(null)
    @Volatile var textBoxFocused = false
}

/**
 * Keeps the phone page running while the app is on screen. A phone pairs once, with the code
 * from the TV, and is then remembered until the remote is switched off in Settings.
 */
class Hub(private val context: Context, private val settings: TeleplexSettings, val client: TelegramClient, val updater: Updater) {

    /** The debug preview has content without an account. */
    @Volatile var preview = false

    private var server: HubServer? = null
    private var library: LibraryCore? = null

    /** The code on the TV's pairing screen, null while that screen is closed. */
    private val _pairing = MutableStateFlow<HubServer?>(null)
    val pairing: StateFlow<HubServer?> = _pairing

    /** Counts phones paired since launch, so the pairing screen can say it worked. */
    val paired = MutableStateFlow(0)
    /** Fires when the person presses Done on the page. */
    val done = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private val access = object : HubAccess {
        override fun allows(token: String) = settings.phones.any { sameText(it, token) }
        override fun pair(): String {
            val token = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
            // The oldest phone makes room.
            settings.phones = (settings.phones + token).takeLast(8)
            settings[Key.PHONE_REMOTE] = true
            paired.value++
            return token
        }
    }

    @Synchronized
    fun attach(library: LibraryCore) {
        this.library = library
        if (settings[Key.PHONE_REMOTE] && settings.phones.isNotEmpty()) start()
    }

    @Synchronized
    fun detach() {
        library = null
        closePairing()
        stop()
    }

    @Synchronized
    fun openPairing() {
        start()
        server?.newCode()
        _pairing.value = server
    }

    @Synchronized
    fun closePairing() {
        _pairing.value = null
        server?.clearCode()
        if (!settings[Key.PHONE_REMOTE] || settings.phones.isEmpty()) stop()
    }

    /** Off also forgets every phone, so turning it back on needs a new code. */
    fun setRemote(on: Boolean) {
        settings[Key.PHONE_REMOTE] = on
        if (!on) {
            settings.phones = emptyList()
            synchronized(this) { stop() }
        }
    }

    private fun start() {
        val library = library ?: return
        if (server != null) return
        server = try {
            HubServer(::page, HubApi(library, this), access)
        } catch (e: IOException) {
            Log.w("Teleplex", "Phone page couldn't start", e)
            null
        }
    }

    private fun stop() {
        server?.close()
        server = null
    }

    private fun page(path: String): HubResponse? = when (path) {
        "/" -> HubResponse(200, "text/html; charset=utf-8", asset("hub.html"))
        "/icon.png" -> HubResponse(200, "image/png", asset("icon.png"))
        "/icon-512.png" -> HubResponse(200, "image/png", asset("icon-512.png"))
        "/app.webmanifest" -> HubResponse(200, "application/manifest+json", asset("app.webmanifest"))
        "/medium.ttf" -> HubResponse(200, "font/ttf", font(R.font.teleplex_sans_medium))
        "/bold.ttf" -> HubResponse(200, "font/ttf", font(R.font.teleplex_sans_bold))
        else -> null
    }

    private fun asset(name: String) = context.assets.open(name).use { it.readBytes() }
    private fun font(id: Int) = context.resources.openRawResource(id).use { it.readBytes() }

    /** Presses a remote button [times] times, or keeps it down for a moment. False when another app is in front, which Android doesn't allow. */
    fun press(button: String, times: Int = 1, hold: Boolean = false): Boolean {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        fun volume(direction: Int) = repeat(times) { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI) }
        val code = when (button) {
            "up" -> KeyEvent.KEYCODE_DPAD_UP
            "down" -> KeyEvent.KEYCODE_DPAD_DOWN
            "left" -> KeyEvent.KEYCODE_DPAD_LEFT
            "right" -> KeyEvent.KEYCODE_DPAD_RIGHT
            "ok" -> KeyEvent.KEYCODE_DPAD_CENTER
            "back" -> KeyEvent.KEYCODE_BACK
            "playpause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "forward" -> KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
            "rewind" -> KeyEvent.KEYCODE_MEDIA_REWIND
            "louder" -> { volume(AudioManager.ADJUST_RAISE); return true }
            "mute" -> { volume(AudioManager.ADJUST_TOGGLE_MUTE); return true }
            "home" -> { RemoteLink.commands.tryEmit(RemoteLink.Command.Home); return true }
            "quieter" -> { volume(AudioManager.ADJUST_LOWER); return true }
            else -> throw IOException("Unknown button")
        }
        return runBlocking(Dispatchers.Main) {
            // Android only lets the system inject keys, so they go to the app's focused window directly.
            repeat(times) { round ->
                // The screen needs a moment to move before the next one.
                if (round > 0) delay(30)
                val window = windows().lastOrNull { it.hasWindowFocus() } ?: return@runBlocking round > 0
                val since = SystemClock.uptimeMillis()
                window.dispatchKeyEvent(KeyEvent(since, since, KeyEvent.ACTION_DOWN, code, 0))
                if (hold) {
                    delay(ViewConfiguration.getLongPressTimeout() + 50L)
                    val held = KeyEvent(since, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, code, 1)
                    window.dispatchKeyEvent(KeyEvent.changeFlags(held, KeyEvent.FLAG_LONG_PRESS))
                    delay(60)
                }
                window.dispatchKeyEvent(KeyEvent(since, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0))
            }
            true
        }
    }

    private val data get() = context.filesDir.parentFile!!

    /** Telegram closes for this, so the app starts again afterwards. */
    fun writeBackup(password: String, out: OutputStream) {
        try {
            runBlocking { client.shutdown() }
            Backup.write(data, password, out)
        } finally {
            restart()
        }
    }

    fun restore(password: String, input: InputStream) {
        Backup.stage(data, password, input)
        restart()
    }

    private fun restart() = Handler(Looper.getMainLooper()).postDelayed({
        val main = context.packageManager.getLeanbackLaunchIntentForPackage(context.packageName)?.component
        if (main != null) context.startActivity(Intent.makeRestartActivityTask(main))
        Runtime.getRuntime().exit(0)
    }, 1500)

    /** False until the person allowed it on the TV. */
    fun turnOff(): Boolean {
        if (!TvPower.allowed(context)) return false
        // The page closes with the TV, so its answer goes out first.
        Handler(Looper.getMainLooper()).postDelayed({ TvPower.off(context) }, 400)
        return true
    }

    /** The activity's window and any dialogs over it. */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun windows(): List<View> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return WindowInspector.getGlobalWindowViews()
        return try {
            val type = Class.forName("android.view.WindowManagerGlobal")
            val field = type.getDeclaredField("mViews").apply { isAccessible = true }
            (field.get(type.getMethod("getInstance").invoke(null)) as List<*>).filterIsInstance<View>()
        } catch (e: ReflectiveOperationException) {
            Log.w("Teleplex", "Can't reach the app's windows", e)
            emptyList()
        }
    }
}
