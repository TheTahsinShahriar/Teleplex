package dev.teleplex.app.home

import android.annotation.SuppressLint
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.media.tv.TvContract
import android.media.tv.TvContract.PreviewPrograms
import android.media.tv.TvContract.WatchNextPrograms
import android.net.Uri
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.createBitmap
import dev.teleplex.app.MainActivity
import dev.teleplex.app.R
import dev.teleplex.app.TeleplexApplication
import dev.teleplex.app.library.LibraryCore
import dev.teleplex.app.telegram.AuthState
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.telegram.TeleplexSettings.Key
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Puts episodes on the TV's own home screen: in the row all apps share, and in one of its own. The Android TV
 * home screen shows both. Google TV shows our own under the app's name, and the shared one only for apps
 * Google has certified.
 */
class TvHome(
    private val context: Context,
    private val settings: TeleplexSettings,
    private val auth: StateFlow<AuthState>,
    private val scope: CoroutineScope,
) {
    private val pictures = File(context.filesDir, "home")
    private val source = MutableStateFlow<LibraryCore?>(null)
    private val lock = Mutex()
    private var logoDrawn = false
    private val supported = Build.VERSION.SDK_INT >= 26 && context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    fun start() {
        if (!supported) return
        schedule()
        scope.launch(Dispatchers.IO) {
            source.filterNotNull().flatMapLatest { library ->
                combine(library.state, settings.revision, library.frames.made, library.downloads.playing, auth) { _, _, _, playing, _ -> library to playing }
            }.debounce(4_000).collect { (library, playing) -> if (playing == null) publish(library) }
        }
    }

    fun attach(library: LibraryCore) {
        source.value = library
    }

    /** From the background: looks for new episodes, then fills the rows. */
    suspend fun refresh() {
        val library = source.value ?: return
        withTimeoutOrNull(60_000) { auth.first { it is AuthState.Ready } } ?: return
        delay(2_000)
        library.checkNew()
        delay(2_000)
        withTimeoutOrNull(120_000) { library.state.first { !it.scanning } }
        publish(library)
        // The pictures of new episodes take a little longer.
        delay(30_000)
        publish(library)
    }

    private suspend fun publish(library: LibraryCore) = lock.withLock {
        if (Build.VERSION.SDK_INT < 26) return@withLock
        try {
            // The default profile's, whoever is watching now.
            val profile = settings.homeProfile
            val view = settings.of(profile)
            val titles = library.visibleTo(view)
            val signedOut = auth.value.let { it is AuthState.WaitPhone || it is AuthState.WaitQrScan } && !library.preview
            val on = view[Key.HOME_ROW] && settings[Key.STREAMING] && !signedOut &&
                // A PIN keeps a profile to itself, unless it was made the default.
                (settings.defaultProfile != null || !settings.lock(profile).isSet)
            // Still loading, which is no reason to empty the rows.
            if (on && titles.isEmpty()) return@withLock
            val daily = if (on) library.daily.shows(titles, view) else emptyList()
            val next = if (on) watchNext(titles, daily, view) else emptyList()
            val own = if (on) ownRow(titles, daily, view) else emptyList()
            val used = HashSet<String>()
            fillShared(next.map { it to picture(it, library, used) })
            fillOwn(own.map { it to picture(it, library, used) }, if (daily.isEmpty()) "Latest" else "Today's shows")
            pictures.listFiles()?.filter { it.name !in used }?.forEach { it.delete() }
        } catch (e: SecurityException) {
            Log.w(TAG, "The home screen doesn't take episodes: ${e.message}")
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "The home screen doesn't take episodes: ${e.message}")
        } catch (e: SQLiteException) {
            Log.w(TAG, "The home screen doesn't take episodes: ${e.message}")
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't store a picture for the home screen: ${e.message}")
        }
    }

    /** The row every app shares. */
    @RequiresApi(26)
    private fun fillShared(entries: List<Pair<HomeEntry, Uri>>) {
        val there = existing(WatchNextPrograms.CONTENT_URI, WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, WatchNextPrograms.COLUMN_BROWSABLE)
        sync(WatchNextPrograms.CONTENT_URI, there, entries) { entry ->
            put(
                WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
                when (entry.kind) {
                    HomeEntry.Kind.NEW -> WatchNextPrograms.WATCH_NEXT_TYPE_NEW
                    HomeEntry.Kind.CONTINUE -> WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE
                    HomeEntry.Kind.NEXT -> WatchNextPrograms.WATCH_NEXT_TYPE_NEXT
                },
            )
            put(WatchNextPrograms.COLUMN_CONTENT_ID, entry.file.key)
            put(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, entry.atMs)
        }
    }

    /** Teleplex's own row. */
    @RequiresApi(26)
    private fun fillOwn(entries: List<Pair<HomeEntry, Uri>>, name: String) {
        val channel = channel(name, create = entries.isNotEmpty()) ?: return
        val there = existing(TvContract.buildPreviewProgramsUriForChannel(channel), PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, PreviewPrograms.COLUMN_BROWSABLE)
        val order = entries.withIndex().associate { it.value.first.title.key to entries.size - it.index }
        sync(PreviewPrograms.CONTENT_URI, there, entries) { entry ->
            put(PreviewPrograms.COLUMN_CHANNEL_ID, channel)
            put(PreviewPrograms.COLUMN_WEIGHT, order.getValue(entry.title.key))
        }
    }

    private class Row(val id: Long, val browsable: Boolean)

    @RequiresApi(26)
    private fun existing(table: Uri, key: String, browsable: String): Map<String, Row> = buildMap {
        context.contentResolver.query(table, arrayOf(TvContract.Programs._ID, key, browsable), null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) put(cursor.getString(1).orEmpty(), Row(cursor.getLong(0), cursor.getInt(2) != 0))
        }
    }

    /** Changes only what's different. A card the person removed stays away until there's another episode. */
    @RequiresApi(26)
    private fun sync(table: Uri, there: Map<String, Row>, entries: List<Pair<HomeEntry, Uri>>, more: ContentValues.(HomeEntry) -> Unit) {
        val resolver = context.contentResolver
        val wanted = entries.associateBy { (entry, _) -> entry.file.key }
        there.filterKeys { it !in wanted }.values.forEach { resolver.delete(ContentUris.withAppendedId(table, it.id), null, null) }
        for ((key, pair) in wanted) {
            val (entry, picture) = pair
            val row = there[key]
            if (row != null && !row.browsable) continue
            val values = values(entry, picture).apply { more(entry) }
            if (row == null) resolver.insert(table, values) else resolver.update(ContentUris.withAppendedId(table, row.id), values, null, null)
        }
    }

    /** Both tables name these columns the same. */
    @RequiresApi(26)
    private fun values(entry: HomeEntry, picture: Uri) = ContentValues().apply {
        val episode = entry.what.episode
        put(PreviewPrograms.COLUMN_TYPE, if (episode != null) PreviewPrograms.TYPE_TV_EPISODE else PreviewPrograms.TYPE_MOVIE)
        put(PreviewPrograms.COLUMN_TITLE, entry.title.name)
        put(PreviewPrograms.COLUMN_SHORT_DESCRIPTION, entry.what.detail)
        if (episode != null) {
            put(PreviewPrograms.COLUMN_SEASON_DISPLAY_NUMBER, episode.season.toString())
            put(PreviewPrograms.COLUMN_EPISODE_DISPLAY_NUMBER, episode.number.toString())
            put(PreviewPrograms.COLUMN_EPISODE_TITLE, episode.name)
        }
        put(PreviewPrograms.COLUMN_POSTER_ART_URI, picture.toString())
        put(PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, PreviewPrograms.ASPECT_RATIO_16_9)
        put(PreviewPrograms.COLUMN_INTENT_URI, open(entry.file.key).toUri(Intent.URI_INTENT_SCHEME))
        put(PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, entry.file.key)
        put(PreviewPrograms.COLUMN_DURATION_MILLIS, entry.file.durationSec * 1000)
        put(PreviewPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, entry.positionMs.toInt())
    }

    private fun open(key: String) = Intent(Intent.ACTION_VIEW, Uri.Builder().scheme(SCHEME).authority("play").appendQueryParameter("file", key).build())
        .setClass(context, MainActivity::class.java)

    @RequiresApi(26)
    @SuppressLint("RestrictedApi")
    private fun channel(name: String, create: Boolean): Long? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(TvContract.Channels.COLUMN_TYPE, TvContract.Channels.TYPE_PREVIEW)
            put(TvContract.Channels.COLUMN_DISPLAY_NAME, name)
            put(TvContract.Channels.COLUMN_APP_LINK_INTENT_URI, Intent(context, MainActivity::class.java).toUri(Intent.URI_INTENT_SCHEME))
        }
        resolver.query(TvContract.Channels.CONTENT_URI, arrayOf(TvContract.Channels._ID), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getLong(0).also {
                resolver.update(TvContract.buildChannelUri(it), values, null, null)
                drawLogo(it)
            }
        }
        if (!create) return null
        val id = ContentUris.parseId(resolver.insert(TvContract.Channels.CONTENT_URI, values) ?: return null)
        drawLogo(id)
        // The home screen shows an app's first row without asking.
        TvContract.requestChannelBrowsable(context, id)
        return id
    }

    /** Once each time the app starts, so an update that changes the icon changes it here too. */
    @RequiresApi(26)
    private fun drawLogo(channel: Long) {
        if (logoDrawn) return
        val icon = ContextCompat.getDrawable(context, R.mipmap.ic_launcher) ?: return
        val logo = createBitmap(160, 160)
        icon.setBounds(0, 0, 160, 160)
        icon.draw(Canvas(logo))
        context.contentResolver.openOutputStream(TvContract.buildChannelLogoUri(channel))?.use { logo.compress(Bitmap.CompressFormat.PNG, 100, it) }
        logoDrawn = true
    }

    /** The title's cover as Home shows it, or a frame of the video without one, under a name nobody can guess, since the home screen reads it through [PictureProvider]. */
    private fun picture(entry: HomeEntry, library: LibraryCore, used: MutableSet<String>): Uri {
        val cover = entry.title.cover.takeIf { it.isNotEmpty() }?.let(library.covers::file)?.takeIf { it.isFile }
        val standing = cover != null && library.covers.portrait(entry.title.cover)
        val ready = if ((cover == null || standing) && settings[Key.SHARP_STILLS]) library.frames.get(entry.file) else null
        val name = sha256("${settings.homeSecret}|${entry.file.key}|${entry.title.name}|${ready != null}|${entry.title.cover}|${entry.title.logo}") + ".jpg"
        used += name
        val file = File(pictures, name)
        if (!file.isFile) {
            pictures.mkdirs()
            val part = File(pictures, "part")
            val logo = entry.title.logo.takeIf { it.isNotEmpty() }?.let(library.covers::file)?.takeIf { it.isFile }
            val covered = cover?.let { covered(it, standing, ready, logo) }
            if (covered != null) part.outputStream().use { covered.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            else if (ready != null) ready.copyTo(part, overwrite = true)
            else part.outputStream().use { card(entry.title.name).compress(Bitmap.CompressFormat.JPEG, 88, it) }
            if (!part.renameTo(file)) throw IOException("rename")
        }
        return Uri.Builder().scheme("content").authority("${context.packageName}.pictures").appendPath(name).build()
    }

    /** A flat cover fills the card with the logo in its corner; a standing one stays whole over a dimmed frame. */
    private fun covered(cover: File, standing: Boolean, frame: File?, logo: File?): Bitmap? {
        val art = BitmapFactory.decodeFile(cover.path) ?: return null
        val bitmap = createBitmap(640, 360)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        fun draw(picture: Bitmap, scale: Float, x: Float, y: Float) =
            canvas.drawBitmap(picture, null, RectF(x, y, x + picture.width * scale, y + picture.height * scale), paint)
        fun fill(picture: Bitmap) = maxOf(640f / picture.width, 360f / picture.height).let { draw(picture, it, (640 - picture.width * it) / 2, (360 - picture.height * it) / 2) }
        if (!standing) {
            fill(art)
            logo?.let { BitmapFactory.decodeFile(it.path) }?.let { name ->
                paint.shader = LinearGradient(0f, 150f, 0f, 360f, 0, 0xB3000000.toInt(), Shader.TileMode.CLAMP)
                canvas.drawRect(0f, 150f, 640f, 360f, paint)
                paint.shader = null
                val scale = minOf(290f / name.width, 110f / name.height)
                draw(name, scale, 26f, 336f - name.height * scale)
            }
        } else {
            frame?.let { BitmapFactory.decodeFile(it.path) }?.let(::fill)
            canvas.drawColor(0x99000000.toInt())
            val scale = 360f / art.height
            draw(art, scale, (640 - art.width * scale) / 2, 0f)
        }
        return bitmap
    }

    /** The title on garnet, while there's no picture. */
    private fun card(name: String): Bitmap {
        val bitmap = createBitmap(640, 360)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFF4A0F1C.toInt())
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF6EFF0.toInt()
            textSize = 58f
            typeface = ResourcesCompat.getFont(context, R.font.teleplex_sans_bold)
        }
        @Suppress("DEPRECATION")
        val text = StaticLayout(name, paint, 560, Layout.Alignment.ALIGN_CENTER, 1f, 0f, false)
        canvas.translate(40f, maxOf(20f, (360 - text.height) / 2f))
        text.draw(canvas)
        return bitmap
    }

    private fun sha256(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    /** New episodes should turn up while Teleplex is closed too. */
    private fun schedule() {
        val jobs = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        if (jobs.allPendingJobs.any { it.id == JOB }) return
        jobs.schedule(
            JobInfo.Builder(JOB, ComponentName(context, HomeRowJob::class.java)).setPeriodic(EVERY_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build(),
        )
    }

    companion object {
        const val SCHEME = "teleplex"
        private const val TAG = "Teleplex"
        private const val JOB = 1
        private const val EVERY_MS = 2 * 3600_000L

        /** The file a home screen card asks to play. */
        fun fileOf(intent: Intent?): String? =
            intent?.data?.takeIf { it.scheme == SCHEME && it.authority == "play" && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 }?.getQueryParameter("file")
    }
}

/** Wakes the app now and then to look for new episodes. */
class HomeRowJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as TeleplexApplication
        val settings = app.telegram.settings.local
        if (!settings.of(settings.homeProfile)[Key.HOME_ROW] || !settings[Key.STREAMING] || !settings[Key.SETUP_DONE]) return false
        work = app.scope.launch {
            app.home.refresh()
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }
}
