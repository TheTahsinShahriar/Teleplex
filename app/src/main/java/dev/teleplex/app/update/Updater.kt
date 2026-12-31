package dev.teleplex.app.update

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import dev.teleplex.app.BuildConfig
import dev.teleplex.app.TeleplexApplication
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.telegram.TeleplexSettings.Key
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

data class UpdateState(
    val step: Step = Step.NONE,
    val release: Release? = null,
    val progress: Float = 0f,
    val problem: String? = null,
    /** A check has finished, so [Step.NONE] means the app is up to date. */
    val checked: Boolean = false,
    /** Android wants a yes from the person, so it can't happen by itself. */
    val ask: Boolean = false,
) {
    enum class Step { NONE, CHECKING, AVAILABLE, DOWNLOADING, READY, INSTALLING }
}

/**
 * Keeps the app current from its GitHub releases. Android itself refuses an APK that isn't signed with
 * the key of the installed one, so a tampered release can't get in.
 */
class Updater(
    private val context: Context,
    private val settings: TeleplexSettings,
    private val scope: CoroutineScope,
    /** What's playing, if anything. Updates stay out of its way. */
    private val playing: StateFlow<Any?>,
) {
    private val dir = File(context.filesDir, "update")
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state

    private var work: Job? = null
    private var checkedAt = 0L
    @Volatile private var inFront = false
    /** The person pressed Update, so it goes on by itself once nothing is missing. */
    @Volatile private var wanted = false

    fun onFront() {
        inFront = true
        if (wanted && _state.value.step == UpdateState.Step.READY) return install()
        // Test builds are signed with another key and could never be updated.
        if (!BuildConfig.DEBUG && System.currentTimeMillis() - checkedAt > CHECK_EVERY_MS) check()
    }

    /** Nobody is watching now, so a downloaded update can go in without a word. */
    fun onAway() {
        inFront = false
        scope.launch {
            delay(4_000)
            val now = _state.value
            if (!inFront && now.step == UpdateState.Step.READY && !now.ask && settings[Key.AUTO_UPDATE]) commit()
        }
    }

    fun check() {
        if (work?.isActive == true) return
        work = scope.launch(Dispatchers.IO) {
            val before = _state.value
            _state.value = UpdateState(UpdateState.Step.CHECKING, before.release)
            try {
                val release = latest()
                dir.listFiles()?.filterNot { release != null && it.name.startsWith(target(release).name) }?.forEach { it.delete() }
                if (release == null) {
                    _state.value = UpdateState(checked = true)
                    checkedAt = System.currentTimeMillis()
                    return@launch
                }
                _state.value = UpdateState(UpdateState.Step.AVAILABLE, release, checked = true, ask = true)
                if (settings[Key.AUTO_UPDATE]) {
                    fetch(release)
                    // Pressed on the phone while a video was playing.
                    launch { proceed() }
                }
                // Anything that goes wrong is tried again the next time the app opens.
                checkedAt = System.currentTimeMillis()
            } catch (e: IOException) {
                fail(before, if (_state.value.step == UpdateState.Step.DOWNLOADING) "The download stopped. Try again." else "Couldn't reach GitHub. Try again later.", e)
            } catch (e: JSONException) {
                fail(before, "GitHub sent something unexpected. Try again later.", e)
            }
        }
    }

    /** The person asked for the update. */
    fun install() {
        val now = _state.value
        val release = now.release ?: return
        wanted = true
        when (now.step) {
            UpdateState.Step.AVAILABLE -> if (work?.isActive != true) work = scope.launch(Dispatchers.IO) {
                try {
                    fetch(release, wait = false)
                } catch (e: IOException) {
                    wanted = false
                    fail(now, "The download stopped. Try again.", e)
                    return@launch
                }
                launch { proceed() }
            }
            UpdateState.Step.READY -> scope.launch { proceed() }
            else -> Unit
        }
    }

    private suspend fun proceed() {
        if (!wanted) return
        if (allowed()) {
            wanted = false
            commit()
        } else {
            withContext(Dispatchers.Main) { askPermission() }
        }
    }

    private fun fail(before: UpdateState, text: String, e: Exception) {
        Log.w(TAG, "Update: ${e.message}")
        _state.value = before.copy(
            step = if (before.release != null) UpdateState.Step.AVAILABLE else UpdateState.Step.NONE, progress = 0f, problem = text, checked = false,
        )
    }

    private fun latest(): Release? {
        val connection = connect("https://api.github.com/repos/$REPO/releases/latest")
        val json = try {
            // No release yet.
            if (connection.responseCode == 404) return null
            if (connection.responseCode != 200) throw IOException("GitHub answered ${connection.responseCode}")
            JSONObject(connection.inputStream.use { it.readBytes().decodeToString() })
        } finally {
            connection.disconnect()
        }
        val tag = json.getString("tag_name")
        val code = versionCode(tag)
        if (code <= BuildConfig.VERSION_CODE) return null
        val assets = json.getJSONArray("assets")
        val apk = (0 until assets.length()).map(assets::getJSONObject).firstOrNull { it.getString("name").endsWith(".apk") } ?: return null
        val digest = apk.optString("digest").removePrefix("sha256:")
        if (digest.length != 64) throw IOException("The release has no checksum")
        return Release(tag.removePrefix("v"), code, plainNotes(json.optString("body")), apk.getString("browser_download_url"), apk.getLong("size"), digest)
    }

    private fun target(release: Release) = File(dir, "teleplex-${release.code}.apk")

    private suspend fun fetch(release: Release, wait: Boolean = true) {
        val file = target(release)
        if (!(file.isFile && checksum(file) == release.sha256)) {
            if (wait) playing.first { it == null }
            _state.update { it.copy(step = UpdateState.Step.DOWNLOADING, progress = 0f, problem = null) }
            dir.mkdirs()
            if (dir.usableSpace < release.size * 3) throw IOException("Not enough space")
            val part = File(dir, "${file.name}.part")
            var tries = 0
            while (part.length() < release.size) {
                try {
                    download(release, part)
                } catch (e: IOException) {
                    if (++tries == TRIES) throw e
                    delay(tries * 5_000L)
                }
            }
            if (checksum(part) != release.sha256 || !fits(part, release)) {
                part.delete()
                throw IOException("The download is damaged")
            }
            if (!part.renameTo(file)) throw IOException("Couldn't store the update")
        }
        _state.update { it.copy(step = UpdateState.Step.READY, progress = 1f, problem = null, ask = !silent()) }
    }

    /** Carries on from what [part] already has. */
    private suspend fun download(release: Release, part: File) {
        val connection = connect(release.url)
        try {
            var done = part.length()
            if (done > 0) connection.setRequestProperty("Range", "bytes=$done-")
            when (connection.responseCode) {
                206 -> Unit
                200 -> done = 0
                else -> throw IOException("GitHub answered ${connection.responseCode}")
            }
            connection.inputStream.use { from ->
                FileOutputStream(part, done > 0).use { to ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = from.read(buffer)
                        if (read < 0) break
                        to.write(buffer, 0, read)
                        done += read
                        if (done > release.size) {
                            part.delete()
                            throw IOException("Too much data")
                        }
                        _state.update { it.copy(progress = done.toFloat() / release.size) }
                    }
                }
            }
            if (done < release.size) throw IOException("The download stopped early")
        } finally {
            connection.disconnect()
        }
    }

    private fun checksum(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { from ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = from.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun fits(apk: File, release: Release): Boolean {
        val info = context.packageManager.getPackageArchiveInfo(apk.path, 0) ?: return false
        return info.packageName == context.packageName && PackageInfoCompat.getLongVersionCode(info) == release.code.toLong()
    }

    private fun connect(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "Teleplex")
    }

    private fun allowed() = Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    /** From Android 12 an app may update itself without asking, once it may install apps at all. */
    private fun silent() = Build.VERSION.SDK_INT >= 31 && allowed() && settings.updateNeedsYes != BuildConfig.VERSION_CODE

    private fun askPermission() {
        val screens = listOf(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES), Intent(Settings.ACTION_SECURITY_SETTINGS), Intent(Settings.ACTION_SETTINGS),
        )
        for (screen in screens) {
            try {
                return context.startActivity(screen.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: ActivityNotFoundException) {
                continue
            }
        }
    }

    private suspend fun commit() = withContext(Dispatchers.IO) {
        val release = _state.value.release ?: return@withContext
        val file = target(release)
        _state.update { it.copy(step = UpdateState.Step.INSTALLING, problem = null) }
        try {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(file.length())
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                session.openWrite("teleplex", 0, file.length()).use { to ->
                    file.inputStream().use { it.copyTo(to) }
                    session.fsync(to)
                }
                session.commit(answer(id))
            }
        } catch (e: IOException) {
            failed(e.message)
        } catch (e: SecurityException) {
            failed(e.message)
        }
    }

    /** Android fills in how it went, which is why this has to be mutable. */
    private fun answer(id: Int): IntentSender {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), flags).intentSender
    }

    internal fun onAnswer(intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Asking has to wait until the person is back in the app.
                if (!inFront) settings.updateNeedsYes = BuildConfig.VERSION_CODE
                _state.update { it.copy(step = UpdateState.Step.READY, ask = true) }
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (inFront && confirm != null) context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> _state.update { it.copy(step = UpdateState.Step.READY, ask = true) }
            else -> failed("$status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}", status)
        }
    }

    private fun failed(detail: String?, status: Int = PackageInstaller.STATUS_FAILURE) {
        Log.w(TAG, "Update not installed: $detail")
        val text = when (status) {
            PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough space on this TV to update."
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE, PackageInstaller.STATUS_FAILURE_INVALID ->
                "This update doesn't fit the installed app. Install it from GitHub instead."
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "This TV blocked the update."
            else -> "The update wasn't installed. Try again."
        }
        _state.update { it.copy(step = UpdateState.Step.READY, ask = true, problem = text) }
    }

    companion object {
        const val REPO = "TheTahsinShahriar/teleplex"
        private const val TAG = "Teleplex"
        private const val TRIES = 4
        private const val CHECK_EVERY_MS = 6 * 3600_000L
    }
}

/** Hears from Android how an install went. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = (context.applicationContext as TeleplexApplication).updater.onAnswer(intent)
}
