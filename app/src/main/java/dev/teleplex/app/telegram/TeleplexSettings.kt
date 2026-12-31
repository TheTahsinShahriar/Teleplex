package dev.teleplex.app.telegram

import android.content.Context
import android.content.SharedPreferences
import dev.teleplex.app.player.Intro
import dev.teleplex.app.ui.chat.ChatLook
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** On-device preferences. Those marked own belong to a Plex mode profile; [of] reads another profile's. */
class TeleplexSettings private constructor(private val context: Context, private val pinned: String?) {
    constructor(context: Context) : this(context.applicationContext, null)

    private val prefs: SharedPreferences =
        context.getSharedPreferences("teleplex", Context.MODE_PRIVATE)

    /** The first profile's file is the shared one, as before there were others. */
    private fun store(id: String): SharedPreferences =
        if (id == StreamProfile.FIRST) prefs else context.getSharedPreferences("teleplex_$id", Context.MODE_PRIVATE)

    @Volatile private var active = pinned ?: StreamProfile.FIRST

    /** Tele mode has no profiles, and uses the first one's. */
    private val own: SharedPreferences get() = if (pinned == null && !prefs.getBoolean(Key.STREAMING.id, true)) prefs else store(active)

    enum class Key(val id: String, val default: Boolean, val own: Boolean = false) {
        AUTOPLAY_VIDEOS("autoplay_videos", false),
        RESUME_PLAYBACK("resume_playback", true),
        SHARP_PREVIEWS("prefer_hd_quality", false),
        LARGE_TEXT("appearance_large_text", false, own = true),
        START_ON_MEDIA("start_on_media", false),
        IN_APP_ALERTS("notif_in_app", true),
        CLEAR_CACHE_ON_EXIT("clear_cache_on_exit", false),
        /** The first-run choice has been made. */
        SETUP_DONE("setup_done", false),
        STREAMING("streaming_mode", true),
        /** Paired phones can control the app while it's open. */
        PHONE_REMOTE("phone_remote", false),
        /** Leaves out files sent more than 15 days ago. */
        RECENT_ONLY("library_recent_only", true),
        ONLY_PICKED("library_only_picked", false, own = true),
        AUTO_NEXT("autoplay_next", true, own = true),
        /** The sleep timer's Auto: stops after a few hours of episodes nobody touched the remote for. */
        ASK_WATCHING("ask_watching", true, own = true),
        AUTO_UPDATE("auto_update", true),
        /** Quiet videos louder, loud moments softer. */
        EVEN_SOUND("even_sound", true),
        /** Episodes on the TV's own home screen. */
        HOME_ROW("home_row", true, own = true),
        /** Sidebar tabs. Home and Settings are always there. */
        TAB_SERIES("tab_series", true, own = true),
        TAB_MOVIES("tab_movies", false, own = true),
        TAB_FOLDERS("tab_folders", false, own = true),
        TAB_DOWNLOADS("tab_downloads", false, own = true),
        /** Rows on Home. */
        ROW_TODAY("row_today", true, own = true),
        ROW_CONTINUE("row_continue", true, own = true),
        ROW_LATEST("row_latest", true, own = true),
        /** Settings asks for the Plex mode PIN, if there is one. */
        LOCK_SETTINGS("lock_settings", false, own = true),
        /** The last message under each name in the chat list. */
        CHAT_PREVIEWS("chat_previews", true),
        CHAT_PHOTOS("chat_photos", true),
        /** Takes card pictures from the videos instead of Telegram's small ones. */
        SHARP_STILLS("stills_sharp", true),
        SHARP_COVERS("covers_sharp", false),
        FIT_COVERS("covers_fit", false, own = true),
        /** Posters lie flat, like a video frame, instead of standing like a film poster. */
        WIDE_POSTERS("posters_wide", false, own = true),
        /** Today's shows download by themselves. */
        DAILY_DOWNLOAD("daily_download", false, own = true),
        /** Only what [DAILY_DOWNLOAD] saved goes once it's watched, so this does nothing without it. */
        DAILY_DELETE("daily_delete", true, own = true),
    }

    operator fun get(key: Key): Boolean = (if (key.own) own else prefs).getBoolean(key.id, key.default)

    operator fun set(key: Key, value: Boolean) {
        (if (key.own) own else prefs).edit().putBoolean(key.id, value).apply()
        _revision.value++
    }

    private val _revision = MutableStateFlow(0)
    /** Changes with every preference change, so the UI can re-read. */
    val revision: StateFlow<Int> = _revision

    /** Saved position for a video, in milliseconds (0 = start). */
    fun position(mediaKey: String): Long = own.getLong("pos_$mediaKey", 0L)

    /** Remembers where a video stopped; [finished] marks it watched and forgets the position. */
    fun savePosition(mediaKey: String, positionMs: Long, lengthMs: Long, finished: Boolean) {
        own.edit().apply {
            if (positionMs <= 0L || finished) remove("pos_$mediaKey") else putLong("pos_$mediaKey", positionMs)
            putLong("len_$mediaKey", lengthMs)
            if (finished) putBoolean("seen_$mediaKey", true)
            if (finished || positionMs > 0L) putLong("at_$mediaKey", System.currentTimeMillis())
        }.apply()
        _revision.value++
    }

    fun seen(mediaKey: String): Boolean = own.getBoolean("seen_$mediaKey", false)

    /** When it was last watched, 0 if never. */
    fun playedAt(mediaKey: String): Long = own.getLong("at_$mediaKey", 0L)

    /** How far in, from 0 to 1. */
    fun progress(mediaKey: String): Float {
        val length = own.getLong("len_$mediaKey", 0L)
        return if (length <= 0) 0f else (position(mediaKey).toFloat() / length).coerceIn(0f, 1f)
    }

    /** Marks episodes watched or not. It leaves [playedAt] alone, so the show doesn't turn up under Continue watching. */
    fun setSeen(mediaKeys: Collection<String>, on: Boolean) {
        own.edit().apply {
            mediaKeys.forEach { key ->
                remove("pos_$key")
                if (on) putBoolean("seen_$key", true) else remove("seen_$key")
            }
        }.apply()
        _revision.value++
    }

    /** When a title was taken out of Continue watching, 0 if never. Playing it again brings it back. */
    fun droppedAt(titleKey: String): Long = own.getLong("drop_$titleKey", 0L)

    fun drop(titleKey: String) {
        own.edit().putLong("drop_$titleKey", System.currentTimeMillis()).apply()
        _revision.value++
    }

    /** The speed last chosen for a film or show. */
    fun speed(title: String): Float = own.getFloat("speed_$title", 1f)

    fun setSpeed(title: String, speed: Float) = own.edit().apply {
        if (speed == 1f) remove("speed_$title") else putFloat("speed_$title", speed)
    }.apply()

    /** Where a show's opening is, if someone marked it. */
    fun intro(title: String): Intro? = prefs.getString("intro_$title", null)?.let(Intro::parse)

    fun setIntro(title: String, intro: Intro?) = prefs.edit().apply {
        if (intro == null) remove("intro_$title") else putString("intro_$title", intro.toString())
    }.apply()

    /** Makes the names of the home screen's pictures impossible to guess. */
    val homeSecret: String
        get() = prefs.getString("home_secret", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("home_secret", it).apply() }

    /** Languages last picked in the player, empty when never. [NO_SUBTITLES] when they were switched off. */
    var audioLanguage: String
        get() = own.getString("lang_audio", null).orEmpty()
        set(value) = own.edit().putString("lang_audio", value).apply()
    var subtitleLanguage: String
        get() = own.getString("lang_subtitles", null).orEmpty()
        set(value) = own.edit().putString("lang_subtitles", value).apply()

    /** The version whose update the person put off. */
    var updateLater: String
        get() = prefs.getString("update_later", null).orEmpty()
        set(value) {
            prefs.edit().putString("update_later", value).apply()
            _revision.value++
        }

    /** The installed version Android wouldn't replace without asking. */
    var updateNeedsYes: Int
        get() = prefs.getInt("update_needs_yes", 0)
        set(value) = prefs.edit().putInt("update_needs_yes", value).apply()

    /** How often "Hold OK for more" has been shown. */
    var holdHints: Int
        get() = prefs.getInt("hold_hints", 0)
        set(value) = prefs.edit().putInt("hold_hints", value).apply()

    /** Tokens of paired phones, oldest first. */
    var phones: List<String>
        get() = prefs.getString("phones", null)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
        set(value) = prefs.edit().putString("phones", value.joinToString(",")).apply()

    /** Shows watched every day, in order, by the names they were detected under. */
    var daily: List<String>
        get() = own.getString("daily_shows", null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()
        set(value) {
            own.edit().putString("daily_shows", value.distinct().joinToString("\n")).apply()
            _revision.value++
        }

    /** Episodes the daily list downloaded, which are the only ones it may delete. */
    var dailyFiles: Set<String>
        get() = own.getStringSet("daily_files", null)?.toSet().orEmpty()
        set(value) = own.edit().putStringSet("daily_files", value).apply()

    /** Minutes before the end of one daily show that the next is downloaded; 0 is as soon as it starts. */
    var dailyLead: Int
        get() = own.getInt("daily_lead", 10)
        set(value) {
            own.edit().putInt("daily_lead", value.coerceIn(0, 60)).apply()
            _revision.value++
        }

    /** Chats the library looks in; null means all of them. */
    var sources: Set<Long>?
        get() = prefs.getStringSet("library_sources", null)?.mapNotNullTo(LinkedHashSet()) { it.toLongOrNull() }
        set(value) = prefs.edit().putStringSet("library_sources", value?.mapTo(HashSet()) { it.toString() }).apply()

    /** Titles hidden and picked in this profile, by detected name. The first profile's are in the library's edits. */
    val hiddenTitles: Set<String> get() = own.getStringSet("titles_hidden", null)?.toSet().orEmpty()
    val pickedTitles: Set<String> get() = own.getStringSet("titles_picked", null)?.toSet().orEmpty()

    fun mark(names: Set<String>, hidden: Boolean, picked: Boolean) = own.edit()
        .putStringSet("titles_hidden", if (hidden) hiddenTitles + names else hiddenTitles - names)
        .putStringSet("titles_picked", if (picked) pickedTitles + names else pickedTitles - names)
        .apply()

    fun unhideAll() = own.edit().remove("titles_hidden").apply()

    var chatLook: ChatLook
        get() = ChatLook(
            // Whoever wanted larger text everywhere had it in chats too.
            prefs.getInt("chat_text", if (prefs.getBoolean(Key.LARGE_TEXT.id, false)) 120 else 100),
            prefs.getInt("chat_list_text", if (prefs.getBoolean(Key.LARGE_TEXT.id, false)) 120 else 100),
            prefs.getInt("chat_width", 380), prefs.getInt("chat_corners", 16), prefs.getInt("chat_gap", 5), prefs.getInt("chat_color", 0),
        )
        set(look) {
            prefs.edit().putInt("chat_text", look.text).putInt("chat_list_text", look.listText).putInt("chat_width", look.width)
                .putInt("chat_corners", look.corners).putInt("chat_gap", look.gap).putInt("chat_color", look.color).apply()
            _revision.value++
        }

    /** Folder tabs in the person's order; 0 is the main list. */
    var folderOrder: List<Int>
        get() = prefs.getString("folder_order", null)?.split(',')?.mapNotNull { it.toIntOrNull() }.orEmpty()
        set(value) {
            prefs.edit().putString("folder_order", value.joinToString(",")).apply()
            _revision.value++
        }
    var hiddenFolders: Set<Int>
        get() = prefs.getStringSet("folders_hidden", null)?.mapNotNullTo(HashSet()) { it.toIntOrNull() }.orEmpty()
        set(value) {
            prefs.edit().putStringSet("folders_hidden", value.mapTo(HashSet()) { it.toString() }).apply()
            _revision.value++
        }

    /** Kept between Plex mode and the chats. */
    val modeLock = PinLock(prefs, "mode")

    fun lock(profile: StreamProfile) = PinLock(prefs, "profile_${profile.id}")

    /** Changes a lock, and lets the UI know. */
    fun changeLock(change: () -> Unit) {
        change()
        _revision.value++
    }

    val profiles: List<StreamProfile> get() = readProfiles(prefs.getString("profiles", null).orEmpty())

    /** The one in use. */
    val profile: StreamProfile get() = find(active) ?: profiles.first()

    /** Opens when the app starts and fills the TV's home screen; null asks who's watching. */
    var defaultProfile: StreamProfile?
        get() = prefs.getString("profile_default", null)?.let(::find)
        set(value) {
            prefs.edit().putString("profile_default", value?.id).apply()
            _revision.value++
        }

    /** Whose episodes are on the TV's home screen. */
    val homeProfile: StreamProfile get() = defaultProfile ?: profile

    /** This profile's settings, whichever one is in use. */
    fun of(profile: StreamProfile) = TeleplexSettings(context, profile.id)

    fun use(profile: StreamProfile) {
        active = profile.id
        prefs.edit().putString("profile_last", profile.id).apply()
        _revision.value++
    }

    fun update(profile: StreamProfile) = saveProfiles(profiles.map { if (it.id == profile.id) profile else it })

    fun addProfile(name: String, picture: Int, start: Map<Key, Boolean>): StreamProfile {
        val made = StreamProfile(UUID.randomUUID().toString().take(8), name, picture)
        store(made.id).edit().apply { start.forEach { (key, value) -> putBoolean(key.id, value) } }.apply()
        saveProfiles(profiles + made)
        return made
    }

    fun removeProfile(profile: StreamProfile) {
        if (profile.id == StreamProfile.FIRST) return
        lock(profile).clear()
        if (defaultProfile?.id == profile.id) defaultProfile = null
        store(profile.id).edit().clear().apply()
        saveProfiles(profiles.filter { it.id != profile.id })
    }

    private fun saveProfiles(all: List<StreamProfile>) {
        prefs.edit().putString("profiles", all.write()).apply()
        _revision.value++
    }

    private fun find(id: String) = profiles.firstOrNull { it.id == id }

    /** For signing out: every profile but the first goes, and every PIN. */
    fun forgetProfiles() {
        profiles.forEach { lock(it).clear(); removeProfile(it) }
        modeLock.clear()
        prefs.edit().remove("profiles").remove("profile_default").remove("profile_last").apply()
        active = StreamProfile.FIRST
        door.value = Door.OPEN
        _revision.value++
    }

    /** In any profile, since they share the files. */
    fun started(mediaKey: String): Boolean = profiles.any { store(it.id).getLong("pos_$mediaKey", 0L) > 0L }

    /** What stands between opening Plex mode and seeing it. */
    enum class Door { OPEN, ARRIVING, CHOOSING }

    val door = MutableStateFlow(Door.OPEN)

    init {
        if (pinned == null) start()
    }

    /** The app opens: with the default profile, or by asking when there's something to ask. */
    fun start() {
        if (modeLock.isSet && !this[Key.STREAMING]) this[Key.STREAMING] = true
        val opens = defaultProfile
        active = (opens ?: prefs.getString("profile_last", null)?.let(::find) ?: profiles.first()).id
        door.value = if (lock(profile).isSet || opens == null && profiles.size > 1) Door.ARRIVING else Door.OPEN
    }

    /** Back after a while: what's locked is locked again. */
    fun returned(awayMs: Long) {
        if (modeLock.isSet && !this[Key.STREAMING]) this[Key.STREAMING] = true
        if (lock(profile).isSet || awayMs > LONG_AWAY && profiles.size > 1) door.value = Door.ARRIVING
    }

    /** Forgets account-specific data; preferences stay. */
    fun clearPositions() = prefs.edit().apply {
        prefs.all.keys.filter { key -> PLAYBACK.any(key::startsWith) }.forEach(::remove)
    }.apply()

    companion object {
        const val NO_SUBTITLES = "off"
        private const val LONG_AWAY = 30 * 60_000L
        private val PLAYBACK = listOf("pos_", "len_", "at_", "seen_", "drop_", "speed_", "intro_")
    }
}
