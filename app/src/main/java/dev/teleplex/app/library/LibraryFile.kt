package dev.teleplex.app.library

import dev.teleplex.app.ui.media.MiniThumb
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

/** Everything the library remembers between launches. */
data class Saved(
    val files: List<VideoFile> = emptyList(),
    val art: Map<String, Art> = emptyMap(),
    val edits: Map<String, Edit> = emptyMap(),
    /** When the last complete scan finished, 0 if none has. */
    val scannedAt: Long = 0,
)

/** Reads and writes [Saved] in a small binary file. A file it can't read counts as empty. */
class LibraryFile(private val file: File) {

    fun read(): Saved = try {
        if (!file.exists()) Saved() else DataInputStream(file.inputStream().buffered()).use { it.saved() }
    } catch (e: IOException) {
        Saved()
    }

    /** Writes beside the old file and swaps, so a power cut can't leave half a library. */
    fun write(saved: Saved) {
        val next = File(file.path + ".new")
        DataOutputStream(next.outputStream().buffered()).use { it.saved(saved) }
        if (!next.renameTo(file)) {
            file.delete()
            if (!next.renameTo(file)) throw IOException("Couldn't replace ${file.name}")
        }
    }

    fun delete() {
        file.delete()
    }

    private fun DataOutputStream.saved(saved: Saved) {
        writeInt(VERSION)
        writeLong(saved.scannedAt)
        writeInt(saved.files.size)
        saved.files.forEach {
            writeLong(it.chatId); writeLong(it.messageId)
            writeUTF(it.chatTitle); writeUTF(it.fileName); writeUTF(it.caption)
            writeInt(it.durationSec); writeLong(it.sizeBytes); writeInt(it.dateSec); writeInt(it.height)
            mini(it.mini)
        }
        writeInt(saved.art.size)
        saved.art.forEach { (key, art) ->
            writeUTF(key); writeLong(art.chatId); writeLong(art.messageId); writeBoolean(art.portrait); mini(art.mini)
        }
        writeInt(saved.edits.size)
        saved.edits.forEach { (key, edit) -> writeUTF(key)
            writeUTF(edit.name); writeBoolean(edit.hidden); writeBoolean(edit.picked); writeUTF(edit.cover); writeUTF(edit.logo)
        }
    }

    private fun DataInputStream.saved(): Saved {
        val version = readInt()
        if (version !in 1..VERSION) return Saved()
        val scannedAt = readLong()
        val files = List(readInt()) {
            VideoFile(
                readLong(), readLong(), readUTF(), readUTF(), readUTF(),
                readInt(), readLong(), readInt(), readInt(), mini(),
            )
        }
        val art = (0 until readInt()).associate {
            readUTF() to Art(readLong(), readLong(), portrait = readBoolean(), mini = mini())
        }
        val edits = (0 until readInt()).associate { readUTF() to Edit(readUTF(), readBoolean(), readBoolean(), readUTF(), if (version >= 2) readUTF() else "") }
        return Saved(files, art, edits, scannedAt)
    }

    private fun DataOutputStream.mini(mini: MiniThumb?) {
        writeInt(mini?.bytes?.size ?: 0)
        mini?.let { write(it.bytes) }
    }

    private fun DataInputStream.mini(): MiniThumb? {
        val size = readInt()
        if (size !in 0..100_000) throw IOException("Damaged library file")
        return if (size == 0) null else MiniThumb(ByteArray(size).also(::readFully))
    }

    private companion object {
        /** 2 added logos. */
        const val VERSION = 2
    }
}
