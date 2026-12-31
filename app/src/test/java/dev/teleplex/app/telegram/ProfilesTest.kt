package dev.teleplex.app.telegram

import android.content.SharedPreferences
import dev.teleplex.app.ui.chat.FolderTab
import dev.teleplex.app.ui.chat.arranged
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProfilesTest {
    private val prefs = MemoryPrefs()
    private var time = 1_000_000L
    private val lock = PinLock(prefs, "mode") { time }

    @Test
    fun onlyTheRightPinOpens() {
        assertFalse(lock.check("1234"))
        lock.set("0420")
        assertTrue(lock.isSet)
        assertFalse(lock.check("0421"))
        assertFalse(lock.check(""))
        assertTrue(lock.check("0420"))
        assertFalse(prefs.values.values.any { "0420" == it }, "the PIN itself isn't stored")
        lock.clear()
        assertFalse(lock.isSet)
        assertFalse(lock.check("0420"))
    }

    @Test
    fun guessingHasToWait() {
        lock.set("0420")
        repeat(PinLock.FREE_TRIES) { assertFalse(lock.check("9999")) }
        assertEquals(30_000L, lock.waitMs())
        assertFalse(lock.check("0420"), "even the right one waits")
        // Restarting the app doesn't help.
        assertEquals(30_000L, PinLock(prefs, "mode") { time }.waitMs())
        time += 30_000
        assertFalse(lock.check("9999"))
        assertEquals(60_000L, lock.waitMs())
        time += 60_000
        assertTrue(lock.check("0420"))
        assertEquals(0L, lock.waitMs())
    }

    @Test
    fun settingTheClockBackCannotLockForever() {
        lock.set("0420")
        repeat(PinLock.FREE_TRIES) { lock.check("9999") }
        time -= 500_000_000
        assertTrue(lock.waitMs() <= 15 * 60_000L)
    }

    @Test
    fun locksAreSeparate() {
        val kids = PinLock(prefs, "profile_kids") { time }
        lock.set("0420")
        kids.set("1111")
        assertFalse(kids.check("0420"))
        assertTrue(kids.check("1111"))
        kids.clear()
        assertTrue(lock.check("0420"))
    }

    @Test
    fun profilesSurviveSaving() {
        val all = listOf(StreamProfile.Main, StreamProfile("a1", "Movie\tnight\n", 3), StreamProfile("b2", "ছোটরা", 1))
        val withPhoto = listOf(StreamProfile(StreamProfile.FIRST, "Asha", 4, "ab12.jpg"))
        assertEquals(withPhoto, readProfiles(withPhoto.write()))
        assertEquals(listOf(StreamProfile(StreamProfile.FIRST, "Asha", 4)), readProfiles("first\t4\tAsha"), "written before there were photos")
        assertEquals(listOf(StreamProfile.Main, StreamProfile("a1", "Movie night ", 3), StreamProfile("b2", "ছোটরা", 1)), readProfiles(all.write()))
    }

    @Test
    fun thereIsAlwaysAFirstProfile() {
        assertEquals(listOf(StreamProfile.Main), readProfiles(""))
        assertEquals(listOf(StreamProfile.FIRST, "x"), readProfiles("x\t0\tKids\nbroken").map { it.id })
    }

    @Test
    fun foldersFollowTheirOrder() {
        val tabs = listOf(FolderTab(null, "All"), FolderTab(1, "Family"), FolderTab(2, "Work"), FolderTab(3, "New"))
        fun names(order: List<Int>, hidden: Set<Int>) = tabs.arranged(order, hidden).map { it.title }
        assertEquals(listOf("All", "Family", "Work", "New"), names(emptyList(), emptySet()))
        assertEquals(listOf("Work", "All", "Family", "New"), names(listOf(2, 0, 1), emptySet()))
        assertEquals(listOf("Work", "New"), names(listOf(2, 0, 1), setOf(0, 1)))
        assertEquals(4, names(emptyList(), setOf(0, 1, 2, 3)).size, "hiding all of them shows all of them")
    }
}

private class MemoryPrefs : SharedPreferences {
    val values = HashMap<String, Any?>()
    @Suppress("UNCHECKED_CAST")
    private fun <T> read(key: String?, default: T): T = if (key in values) values[key] as T else default
    override fun getAll(): MutableMap<String, *> = values
    override fun getString(key: String?, defValue: String?) = read(key, defValue)
    override fun getStringSet(key: String?, defValues: MutableSet<String>?) = read(key, defValues)
    override fun getInt(key: String?, defValue: Int) = read(key, defValue)
    override fun getLong(key: String?, defValue: Long) = read(key, defValue)
    override fun getFloat(key: String?, defValue: Float) = read(key, defValue)
    override fun getBoolean(key: String?, defValue: Boolean) = read(key, defValue)
    override fun contains(key: String?) = key in values
    override fun edit(): SharedPreferences.Editor = Editing()
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    private inner class Editing : SharedPreferences.Editor {
        private fun put(key: String?, value: Any?): SharedPreferences.Editor {
            values[key!!] = value
            return this
        }
        override fun putString(key: String?, value: String?) = put(key, value)
        override fun putStringSet(key: String?, value: MutableSet<String>?) = put(key, value)
        override fun putInt(key: String?, value: Int) = put(key, value)
        override fun putLong(key: String?, value: Long) = put(key, value)
        override fun putFloat(key: String?, value: Float) = put(key, value)
        override fun putBoolean(key: String?, value: Boolean) = put(key, value)
        override fun remove(key: String?): SharedPreferences.Editor {
            values.remove(key)
            return this
        }
        override fun clear(): SharedPreferences.Editor {
            values.clear()
            return this
        }
        override fun commit() = true
        override fun apply() = Unit
    }
}
