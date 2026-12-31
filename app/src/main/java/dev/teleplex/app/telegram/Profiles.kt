package dev.teleplex.app.telegram

import android.content.SharedPreferences
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** One of the people, or evenings, Plex mode is set up for. [picture] is a number the UI turns into an icon, [photo] a file that takes its place. */
data class StreamProfile(val id: String, val name: String, val picture: Int = 0, val photo: String = "") {
    companion object {
        /** The profile everything belonged to before there were others. It can't be deleted. */
        const val FIRST = "first"
        val Main = StreamProfile(FIRST, "")
    }
}

/** One profile a line: id, picture, name, photo. */
internal fun List<StreamProfile>.write(): String =
    joinToString("\n") { "${it.id}\t${it.picture}\t${it.name.replace(Regex("[\\t\\n\\r]"), " ")}\t${it.photo}" }

internal fun readProfiles(text: String): List<StreamProfile> {
    val read = text.split('\n').mapNotNull { line ->
        val parts = line.split('\t', limit = 4)
        if (parts.size < 3 || parts[0].isEmpty()) null else StreamProfile(parts[0], parts[2], parts[1].toIntOrNull() ?: 0, parts.getOrElse(3) { "" })
    }.distinctBy { it.id }
    return if (read.any { it.id == StreamProfile.FIRST }) read else listOf(StreamProfile.Main) + read
}

/**
 * A four-digit PIN. Only a salted hash is kept, and after [FREE_TRIES] wrong ones each further
 * try has to wait, also after a restart.
 */
class PinLock(private val prefs: SharedPreferences, private val id: String, private val now: () -> Long = System::currentTimeMillis) {
    val isSet: Boolean get() = prefs.contains("pin_$id")

    fun set(pin: String) {
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        prefs.edit().putString("pin_$id", "${salt.hex()}:${hash(pin, salt).hex()}").remove("pin_wrong_$id").remove("pin_wait_$id").apply()
    }

    fun clear() = prefs.edit().remove("pin_$id").remove("pin_wrong_$id").remove("pin_wait_$id").apply()

    /** Milliseconds before another try counts. */
    fun waitMs(): Long = (prefs.getLong("pin_wait_$id", 0L) - now()).coerceIn(0L, LONGEST_WAIT)

    /** Slow on purpose, so not for the main thread. */
    @Synchronized
    fun check(pin: String): Boolean {
        val (salt, expected) = prefs.getString("pin_$id", null)?.split(':')?.takeIf { it.size == 2 } ?: return false
        if (waitMs() > 0) return false
        if (MessageDigest.isEqual(hash(pin, salt.bytes()), expected.bytes())) {
            prefs.edit().remove("pin_wrong_$id").remove("pin_wait_$id").apply()
            return true
        }
        val wrong = prefs.getInt("pin_wrong_$id", 0) + 1
        prefs.edit().apply {
            putInt("pin_wrong_$id", wrong)
            if (wrong >= FREE_TRIES) putLong("pin_wait_$id", now() + (FIRST_WAIT shl (wrong - FREE_TRIES).coerceAtMost(5)).coerceAtMost(LONGEST_WAIT))
        }.apply()
        return false
    }

    private fun hash(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(PBEKeySpec(pin.toCharArray(), salt, ROUNDS, 160)).encoded

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private fun String.bytes() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    companion object {
        const val LENGTH = 4
        const val FREE_TRIES = 5
        private const val FIRST_WAIT = 30_000L
        private const val LONGEST_WAIT = 15 * 60_000L
        private const val ROUNDS = 10_000
    }
}
