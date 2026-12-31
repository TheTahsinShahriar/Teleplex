package dev.teleplex.app.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class BackupTest {
    private val big = Random(1).nextBytes(300_000)

    private fun folder() = Files.createTempDirectory("backup").toFile()

    private fun File.put(path: String, bytes: ByteArray) = File(this, path).apply { parentFile!!.mkdirs(); writeBytes(bytes) }

    private fun made(): ByteArray {
        val from = folder()
        from.put("shared_prefs/teleplex.xml", "settings".toByteArray())
        from.put("shared_prefs/teve_ab12.xml", "profile".toByteArray())
        from.put("shared_prefs/other.xml", "no".toByteArray())
        from.put("files/library/downloads/a.video", big)
        from.put("files/update/app.apk", "no".toByteArray())
        return ByteArrayOutputStream().also { Backup.write(from, "secret1", it) }.toByteArray()
    }

    @Test
    fun comesBackAsItWas() {
        val to = folder()
        to.put("files/library/old", "gone".toByteArray())
        Backup.stage(to, "secret1", ByteArrayInputStream(made()))
        Backup.apply(to)
        assertEquals("settings", File(to, "shared_prefs/teleplex.xml").readText())
        assertEquals("profile", File(to, "shared_prefs/teleplex_ab12.xml").readText())
        assertContentEquals(big, File(to, "files/library/downloads/a.video").readBytes())
        assertFalse(File(to, "files/library/old").exists())
        assertFalse(File(to, "files/update").exists())
        assertFalse(File(to, "shared_prefs/other.xml").exists())
    }

    @Test
    fun wrongPasswordOrCutShortChangesNothing() {
        val to = folder()
        val backup = made()
        assertFailsWith<IOException> { Backup.stage(to, "secret2", ByteArrayInputStream(backup)) }
        assertFailsWith<IOException> { Backup.stage(to, "secret1", ByteArrayInputStream(backup.copyOf(backup.size - 100))) }
        Backup.apply(to)
        assertFalse(File(to, "shared_prefs").exists())
    }
}
