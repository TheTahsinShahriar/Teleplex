package dev.teleplex.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import dev.teleplex.app.backup.Backup
import dev.teleplex.app.home.TvHome
import dev.teleplex.app.hub.Hub
import dev.teleplex.app.hub.RemoteLink
import dev.teleplex.app.library.Library
import dev.teleplex.app.telegram.Telegram
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Starts TDLib with the process, so the sign-in state is usually known by the first frame. */
class TeleplexApplication : Application(), ImageLoaderFactory {

    /** Pictures fade in the first time; ones still in memory are simply there. */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this).crossfade(180).build()

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var telegram: Telegram
        private set

    lateinit var library: Library
        private set

    lateinit var updater: Updater
        private set

    lateinit var home: TvHome
        private set

    lateinit var hub: Hub
        private set

    override fun onCreate() {
        super.onCreate()
        // A restored backup goes in before anything reads what it replaces.
        Backup.apply(filesDir.parentFile!!)
        telegram = Telegram(this)
        library = Library(this, telegram, scope)
        updater = Updater(this, telegram.settings.local, scope, RemoteLink.nowPlaying)
        hub = Hub(this, telegram.settings.local, telegram.client, updater)
        home = TvHome(this, telegram.settings.local, telegram.client.authState, scope)
        home.attach(library)
        home.start()
        telegram.client.start()
    }

    /** Runs when the user leaves the app; outlives the activity on purpose. */
    fun onAppLeft() {
        if (telegram.settings.local[TeleplexSettings.Key.CLEAR_CACHE_ON_EXIT]) {
            scope.launch { telegram.settings.clearCache() }
        }
    }
}
