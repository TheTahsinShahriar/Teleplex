package dev.teleplex.app.library

import android.util.Log
import dev.teleplex.app.telegram.StreamProfile
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.telegram.TeleplexSettings.Key
import dev.teleplex.app.ui.chat.ChatKind
import dev.teleplex.app.ui.media.MediaItem
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class LibraryState(
    /** Everything found, hidden titles included. */
    val all: List<Title> = emptyList(),
    val scanning: Boolean = false,
    val problem: String? = null,
    /** Chats to look in; null means the whole account. */
    val sources: Set<Long>? = null,
)

/** One of the account's own Telegram folders, with the chats in it. */
data class Folder(val id: Int, val name: String, val chats: Set<Long>)

data class SourceChat(val id: Long, val title: String, val kind: ChatKind, val videos: Int)

/** Titles, edits and covers. [Library] fills it from Telegram; the debug preview from made-up names. */
abstract class LibraryCore(private val dir: File, val settings: TeleplexSettings, scope: CoroutineScope) {

    val covers = Covers(File(dir, "covers"))
    val downloads = Downloads(File(dir, "downloads"), scope, ::fetch, ::discard)
    private val store = LibraryFile(File(dir, "library.bin"))
    private val lock = Mutex()

    @Volatile
    protected var saved = Saved()
        private set

    protected val _state = MutableStateFlow(LibraryState(sources = settings.sources))
    val state: StateFlow<LibraryState> = _state

    protected val _folders = MutableStateFlow<List<Folder>>(emptyList())
    val folders: StateFlow<List<Folder>> = _folders

    val frames by lazy { Frames(File(dir, "frames"), scope, downloads.playing, ::localFile, ::openForFrame) }

    val daily by lazy { Daily(this, scope) }

    /** Chats that can be chosen as sources. */
    abstract suspend fun chats(): List<SourceChat>
    abstract fun rescan()
    /** A quick look for files that arrived since the last one. */
    open fun checkNew() {}
    /** Made-up content, without an account. */
    open val preview: Boolean get() = false

    /** The message behind a file or picture, with file ids that work in this session. */
    abstract suspend fun resolve(chatId: Long, messageId: Long): MediaItem?

    /** Downloads one video completely; see [Downloads]. */
    protected abstract suspend fun fetch(key: String, progress: (Float) -> Unit): File
    protected open suspend fun discard(key: String) {}

    /** The video's bytes, for taking a picture of it. */
    protected open suspend fun openForFrame(video: VideoFile): FrameSource? = null

    /** The show with every episode found so far, whatever the 7-day limit leaves out elsewhere. */
    suspend fun whole(title: Title): Title = withContext(Dispatchers.Default) {
        val now = saved
        buildCatalog(now.files, now.edits, now.art).firstOrNull { it.isSeries && it.detected.any(title.detected::contains) } ?: title
    }

    /** Looks for a show's older episodes, which the 7-day limit keeps the scan from reaching. */
    open suspend fun findOlder(title: Title) {}

    fun visible(titles: List<Title>, settings: TeleplexSettings = this.settings): List<Title> {
        // Until something is picked, everything shows: an empty home helps nobody.
        val onlyPicked = settings[Key.ONLY_PICKED] && titles.any { it.picked && !it.hidden }
        return titles.filter { !it.hidden && (!onlyPicked || it.picked) }
    }

    /** What a profile sees, also one that isn't in use. */
    fun visibleTo(view: TeleplexSettings): List<Title> = visible(_state.value.all.map { flagged(it, view, saved.edits) }, view)

    /** The first profile hides and picks in the edits themselves, the others in their own settings. */
    private fun flagged(title: Title, view: TeleplexSettings, edits: Map<String, Edit>): Title =
        if (view.profile.id == StreamProfile.FIRST) {
            title.copy(hidden = title.detected.any { edits[it]?.hidden == true }, picked = title.detected.any { edits[it]?.picked == true })
        } else {
            title.copy(hidden = title.detected.any(view.hiddenTitles::contains), picked = title.detected.any(view.pickedTitles::contains))
        }

    suspend fun switchTo(profile: StreamProfile) {
        settings.use(profile)
        refresh()
        settings.door.value = TeleplexSettings.Door.OPEN
    }

    suspend fun deleteProfile(profile: StreamProfile) {
        val inUse = settings.profile.id == profile.id
        downloads.remove(settings.of(profile).dailyFiles - settings.profiles.filter { it.id != profile.id }.flatMapTo(HashSet()) { settings.of(it).dailyFiles })
        settings.removeProfile(profile)
        if (!inUse) return
        settings.use(settings.profiles.first())
        refresh()
        if (settings.profiles.size > 1 || settings.lock(settings.profile).isSet) settings.door.value = TeleplexSettings.Door.CHOOSING
    }

    /** The video on this TV, if it was downloaded. */
    open fun localFile(key: String): File? = downloads.file(key)

    protected suspend fun load() = change(write = false) { store.read() }

    /** Regroups the titles after a setting changed or time passed. */
    protected suspend fun refresh() = change(write = false) { it }

    /** Files from before this, in seconds, are left out while [Key.RECENT_ONLY] is on. */
    protected fun recentSince(): Int = (System.currentTimeMillis() / 1000 - RECENT_SECONDS).toInt()

    /** Downloaded or partly watched, so it stays however old it is. */
    protected fun inUse(file: VideoFile): Boolean = file.key in downloads.all.value || settings.started(file.key)

    private fun counts(file: VideoFile): Boolean = !settings[Key.RECENT_ONLY] || file.dateSec >= recentSince() || inUse(file)

    /** Changes what's saved, one caller at a time, then regroups the titles. */
    protected suspend fun change(write: Boolean = true, block: (Saved) -> Saved) = withContext(Dispatchers.IO) {
        lock.withLock {
            val now = block(saved)
            saved = now
            val titles = buildCatalog(now.files.filter(::counts), now.edits, now.art).let { all -> if (settings.profile.id == StreamProfile.FIRST) all else all.map { flagged(it, settings, now.edits) } }
            _state.update { it.copy(all = titles) }
            if (write) try {
                dir.mkdirs()
                store.write(now)
            } catch (e: IOException) {
                Log.w("Teleplex", "Couldn't save the library", e)
            }
        }
    }

    suspend fun edit(key: String, block: (Edit) -> Edit) {
        val title = _state.value.all.firstOrNull { it.key == key } ?: return
        change { now ->
            val edits = now.edits.toMutableMap()
            val first = settings.profile.id == StreamProfile.FIRST
            title.detected.forEach { name ->
                val before = edits[name] ?: Edit()
                edits[name] = if (first) block(before) else {
                    val after = block(before.copy(hidden = title.hidden, picked = title.picked))
                    settings.mark(title.detected, after.hidden, after.picked)
                    after.copy(hidden = before.hidden, picked = before.picked)
                }
            }
            covers.keepOnly(used(edits))
            now.copy(edits = edits)
        }
    }

    private fun used(edits: Map<String, Edit>): Set<String> =
        edits.values.flatMapTo(mutableSetOf()) { listOf(it.cover, it.logo) } + settings.profiles.map { it.photo }

    /** Gives a profile a photo, or its icon back without one. Throws [IOException] with a message fit to show. */
    suspend fun setPhoto(id: String, image: ByteArray?) {
        val name = if (image == null) "" else withContext(Dispatchers.IO) { covers.storePhoto(image) }
        settings.profiles.firstOrNull { it.id == id }?.let { settings.update(it.copy(photo = name)) }
        change { now -> now.also { covers.keepOnly(used(it.edits)) } }
    }

    /** Brings back every title, hidden and unpicked ones too. */
    suspend fun showAll() {
        settings[Key.ONLY_PICKED] = false
        settings.unhideAll()
        if (settings.profile.id != StreamProfile.FIRST) return refresh()
        change { now -> now.copy(edits = now.edits.mapValues { it.value.copy(hidden = false) }) }
    }

    /** Stores an image as a title's cover or [logo]. Throws [IOException] with a message fit to show. */
    suspend fun setCover(key: String, logo: Boolean = false, image: () -> ByteArray) {
        val name = withContext(Dispatchers.IO) {
            try {
                if (logo) covers.storeLogo(image()) else covers.store(image(), settings[Key.SHARP_COVERS])
            } catch (e: OutOfMemoryError) {
                throw IOException("That image is too large for this TV.")
            }
        }
        edit(key) { if (logo) it.copy(logo = name) else it.copy(cover = name) }
    }

    open fun setSources(chats: Set<Long>?) {
        settings.sources = chats
        _state.update { it.copy(sources = chats) }
    }

    protected fun wipe() {
        settings.forgetProfiles()
        settings.sources = null
        settings[Key.STREAMING] = true
        settings[Key.SETUP_DONE] = false
        settings[Key.PHONE_REMOTE] = false
        settings.phones = emptyList()
        settings.daily = emptyList()
        settings.dailyFiles = emptySet()
        store.delete()
        downloads.clear()
        covers.keepOnly(emptySet())
        frames.clear()
    }

    private companion object {
        const val RECENT_SECONDS = 15 * 24 * 3600L
    }
}
