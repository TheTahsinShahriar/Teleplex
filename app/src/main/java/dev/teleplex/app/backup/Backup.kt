package dev.teleplex.app.backup

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Everything the app keeps, settings and files, in one file locked with a password. It holds the
 * Telegram sign-in, so without the password it's useless.
 *
 * A restore is unpacked to the side and moved into place the next time the app starts, before
 * anything has read what it replaces.
 */
object Backup {
    const val MIN_PASSWORD = 6
    private const val MAGIC = 0x54504231 // "TPB1"
    private const val CHUNK = 64 * 1024
    private const val ROUNDS = 120_000
    private const val STAGE = "restore"
    /** Folders inside files that are worth keeping. An update's APK isn't. */
    private val KEPT = listOf("library", "tdlib", "home")

    /** [data] is the app's private folder, with shared_prefs and files inside. */
    fun write(data: File, password: String, out: OutputStream) {
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val sealed = DataOutputStream(out)
        sealed.writeInt(MAGIC)
        sealed.write(salt)
        ZipOutputStream(Sealing(sealed, key(password, salt))).use { zip ->
            val prefs = File(data, "shared_prefs").listFiles().orEmpty()
                .filter { it.name.endsWith(".xml") && isOurs(it.name) }
                .map { "prefs/${it.name}" to it }
            val files = KEPT.flatMap { File(data, "files/$it").walk().filter(File::isFile).toList() }
                .map { "files/${it.relativeTo(File(data, "files")).invariantSeparatorsPath}" to it }
            (prefs + files).forEach { (name, file) ->
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        out.flush()
    }

    /** Unpacks a backup to the side. Nothing changes unless all of it arrives and opens. */
    fun stage(data: File, password: String, input: InputStream) {
        val part = File(data, "$STAGE.part")
        part.deleteRecursively()
        try {
            val sealed = DataInputStream(input)
            if (sealed.readInt() != MAGIC) throw IOException("That isn't a Teleplex backup.")
            val salt = ByteArray(16).also(sealed::readFully)
            val opened = Opening(sealed, key(password, salt))
            val zip = ZipInputStream(opened)
            while (true) {
                val entry = zip.nextEntry ?: break
                val target = File(part, entry.name)
                if (!target.canonicalPath.startsWith(part.canonicalPath + File.separator)) throw IOException("That backup is damaged.")
                target.parentFile?.mkdirs()
                target.outputStream().use { zip.copyTo(it) }
            }
            // The zip stops before its own end; reading on proves nothing was cut off.
            val rest = ByteArray(8192)
            while (opened.read(rest) >= 0) Unit
            if (!File(part, "prefs").isDirectory) throw IOException("That backup is empty.")
            val ready = File(data, STAGE)
            ready.deleteRecursively()
            if (!part.renameTo(ready)) throw IOException("The TV couldn't keep the backup.")
        } catch (e: java.io.EOFException) {
            throw IOException("That backup is cut short.")
        } finally {
            part.deleteRecursively()
        }
    }

    /** Call before anything reads settings or files. */
    fun apply(data: File) {
        val ready = File(data, STAGE)
        if (!ready.isDirectory) return
        KEPT.forEach { name ->
            val from = File(ready, "files/$name")
            if (!from.isDirectory) return@forEach
            val to = File(data, "files/$name")
            to.deleteRecursively()
            to.parentFile?.mkdirs()
            from.renameTo(to)
        }
        val prefs = File(data, "shared_prefs").apply { mkdirs() }
        File(ready, "prefs").listFiles().orEmpty().filter { isOurs(it.name) }.forEach { from ->
            // Backups from before the rename called the settings "teve".
            val to = File(prefs, from.name.replaceFirst(Regex("^teve(?=[._])"), "teleplex"))
            to.delete()
            File(prefs, "${to.name}.bak").delete()
            from.renameTo(to)
        }
        ready.deleteRecursively()
    }

    private fun isOurs(name: String) = name == "telegram_keys.xml" || Regex("(teleplex|teve)([._].*)?").matches(name)

    private fun key(password: String, salt: ByteArray) = SecretKeySpec(
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(PBEKeySpec(password.toCharArray(), salt, ROUNDS, 256)).encoded,
        "AES",
    )

    private fun cipher(mode: Int, key: SecretKeySpec, number: Long, last: Boolean) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        val nonce = ByteArray(12)
        for (i in 0..7) nonce[i] = (number ushr (8 * i)).toByte()
        if (last) nonce[11] = 1
        init(mode, key, GCMParameterSpec(128, nonce))
    }

    /** Seals in chunks, each numbered and the last one marked, so none can go missing unnoticed. */
    private class Sealing(private val out: DataOutputStream, private val key: SecretKeySpec) : FilterOutputStream(out) {
        private val buffer = ByteArray(CHUNK)
        private var filled = 0
        private var number = 0L

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            var done = 0
            while (done < len) {
                if (filled == CHUNK) seal(last = false)
                val count = minOf(CHUNK - filled, len - done)
                System.arraycopy(b, off + done, buffer, filled, count)
                filled += count
                done += count
            }
        }

        private fun seal(last: Boolean) {
            val sealed = cipher(Cipher.ENCRYPT_MODE, key, number++, last).doFinal(buffer, 0, filled)
            out.writeBoolean(last)
            out.writeInt(sealed.size)
            out.write(sealed)
            filled = 0
        }

        override fun flush() = out.flush()

        override fun close() {
            seal(last = true)
            out.flush()
        }
    }

    private class Opening(private val input: DataInputStream, private val key: SecretKeySpec) : InputStream() {
        private var chunk = ByteArray(0)
        private var at = 0
        private var number = 0L
        private var ended = false

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            while (at == chunk.size) {
                if (ended) return -1
                val last = input.readBoolean()
                val size = input.readInt()
                if (size !in 16..CHUNK + 16) throw IOException("That backup is damaged.")
                val sealed = ByteArray(size).also(input::readFully)
                chunk = try {
                    cipher(Cipher.DECRYPT_MODE, key, number++, last).doFinal(sealed)
                } catch (e: GeneralSecurityException) {
                    throw IOException("Wrong password, or the backup is damaged.")
                }
                at = 0
                ended = last
            }
            val count = minOf(len, chunk.size - at)
            System.arraycopy(chunk, at, b, off, count)
            at += count
            return count
        }
    }
}
