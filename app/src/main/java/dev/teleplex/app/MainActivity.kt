package dev.teleplex.app

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.teleplex.app.home.TvHome
import dev.teleplex.app.hub.RemoteLink
import dev.teleplex.app.library.LibraryCore
import dev.teleplex.app.telegram.AuthViewModel
import dev.teleplex.app.telegram.ChatsViewModel
import dev.teleplex.app.telegram.MediaViewModel
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.ui.AppRoot
import java.io.File

class MainActivity : ComponentActivity() {

    private val app get() = application as TeleplexApplication

    private val factory by lazy {
        viewModelFactory {
            initializer { AuthViewModel(app.telegram.client) }
            initializer { ChatsViewModel(app.telegram) }
            initializer { MediaViewModel(app, app.telegram) }
        }
    }
    private val auth: AuthViewModel by viewModels { factory }
    private val chats: ChatsViewModel by viewModels { factory }
    private val media: MediaViewModel by viewModels { factory }

    private lateinit var library: LibraryCore
    private var leftAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // adb shell am start -n dev.teleplex.app/.MainActivity --ez preview true [--es section media]
        val preview = BuildConfig.DEBUG && intent.getBooleanExtra("preview", false)
        // Add --ez streaming true for streaming mode, or --ez setup true for the first-run screen.
        if (preview) app.library.enabled = false
        app.hub.preview = preview
        if (preview && savedInstanceState == null) {
            val settings = app.telegram.settings.local
            settings[TeleplexSettings.Key.SETUP_DONE] = !intent.getBooleanExtra("setup", false)
            settings[TeleplexSettings.Key.STREAMING] = intent.getBooleanExtra("streaming", false)
        }
        val section = if (preview) intent.getStringExtra("section") else null
        library = if (preview) DemoLibrary(File(cacheDir, "demo"), app.telegram.settings.local, app.scope) else app.library
        app.home.attach(library)
        if (savedInstanceState == null) RemoteLink.open.value = TvHome.fileOf(intent)
        val chatSource = if (preview) DemoChats() else chats
        val mediaSource = if (preview) DemoMedia() else media
        setContent {
            AppRoot(app.telegram, auth, chatSource, mediaSource, preview, section, library, app.hub)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        TvHome.fileOf(intent)?.let { RemoteLink.open.value = it }
    }

    override fun onStart() {
        super.onStart()
        val settings = app.telegram.settings.local
        val away = SystemClock.elapsedRealtime() - leftAt
        if (leftAt > 0 && away > SHORT_AWAY) settings.returned(away)
        leftAt = 0
        app.hub.attach(library)
        app.updater.onFront()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) leftAt = SystemClock.elapsedRealtime()
        app.hub.detach()
        if (!isChangingConfigurations) {
            app.updater.onAway()
            app.onAppLeft()
        }
    }

    private companion object {
        /** Long enough for a voice search or a system question to come and go. */
        const val SHORT_AWAY = 60_000L
    }
}
