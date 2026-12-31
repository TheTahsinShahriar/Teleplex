package dev.teleplex.app.library

import android.util.Log
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A video kept on the TV, or on its way there. */
data class Download(val key: String, val name: String, val state: State, val bytes: Long = 0) {
    sealed interface State {
        data object Waiting : State
        data class Working(val fraction: Float) : State
        data object Done : State
        data class Failed(val reason: String) : State
    }

    val done: Boolean get() = state == State.Done
    /** Waiting or on its way. */
    val pending: Boolean get() = state == State.Waiting || state is State.Working

    /** "Downloading 40%", for the line under a name. */
    val label: String
        get() = when (state) {
            State.Waiting -> "Waiting to download"
            is State.Working -> "Downloading ${(state.fraction * 100).toInt()}%"
            State.Done -> "Downloaded"
            is State.Failed -> state.reason
        }
}

/**
 * Videos saved for later, one at a time, in a folder of their own so clearing the cache
 * leaves them alone. What was unfinished carries on the next time the app runs.
 */
class Downloads(
    private val dir: File,
    private val scope: CoroutineScope,
    /** Gets the whole file, or throws an [IOException] with a message fit to show. The file is then moved here. */
    private val fetch: suspend (key: String, progress: (Float) -> Unit) -> File,
    /** Stops a transfer and frees what it had so far. */
    private val discard: suspend (key: String) -> Unit,
) {
    private val index = File(dir, "index.txt")
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var current: Pair<String, Job>? = null

    private val _all = MutableStateFlow<Map<String, Download>>(emptyMap())
    /** In the order they were asked for. */
    val all: StateFlow<Map<String, Download>> = _all

    /** The video on screen. Its file stays where it is until it's closed. */
    val playing = MutableStateFlow<String?>(null)

    /** Completes once the saved list is read. */
    val ready = CompletableDeferred<Unit>()

    /** Fully here, but on screen, so not in place yet. */
    private val settling = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    init {
        scope.launch(Dispatchers.IO) {
            restore()
            ready.complete(Unit)
            wake.trySend(Unit)
            for (signal in wake) {
                while (true) {
                    val next = _all.value.values.firstOrNull { it.pending && it.key !in settling } ?: break
                    val job = launch { run(next.key) }
                    current = next.key to job
                    job.join()
                    current = null
                }
            }
        }
    }

    private fun target(key: String) = File(dir, key.replace(':', '_') + ".video")

    /** The finished file, or null. */
    fun file(key: String): File? = if (_all.value[key]?.done == true) target(key).takeIf { it.isFile } else null

    fun freeBytes(): Long = (if (dir.isDirectory) dir else dir.parentFile ?: dir).usableSpace

    fun add(items: List<Pair<String, String>>) {
        _all.update { now ->
            now + items.filter { (key, _) -> now[key].let { it == null || it.state is Download.State.Failed } }
                .map { (key, name) -> key to Download(key, name, Download.State.Waiting) }
        }
        remember()
        wake.trySend(Unit)
    }

    /** Cancels it, or deletes the finished file. */
    fun remove(keys: Collection<String>) {
        _all.update { it - keys.toSet() }
        remember()
        scope.launch(Dispatchers.IO) {
            keys.forEach { key ->
                val running = current?.takeIf { it.first == key }?.second
                running?.cancel()
                running?.join()
                // Asked for again in the meantime.
                if (key in _all.value) return@forEach
                target(key).delete()
                discard(key)
            }
        }
    }

    fun clear() = remove(_all.value.keys)

    private suspend fun run(key: String) {
        set(key, Download.State.Working(0f))
        try {
            val file = fetch(key) { set(key, Download.State.Working(it.coerceIn(0f, 1f))) }
            if (playing.value == key) {
                settling += key
                scope.launch(Dispatchers.IO) {
                    try {
                        playing.first { it != key }
                        if (key in _all.value) keep(key, file) else discard(key)
                    } finally {
                        settling -= key
                    }
                }
            } else {
                keep(key, file)
            }
        } catch (e: IOException) {
            fail(key, e)
        }
    }

    /** Moves a finished file into the folder. */
    private suspend fun keep(key: String, file: File) {
        try {
            dir.mkdirs()
            val target = target(key)
            if (!file.renameTo(target)) {
                file.copyTo(target, overwrite = true)
                file.delete()
            }
            discard(key)
            // Removed while it was moving.
            if (key !in _all.value) target.delete()
            _all.update { now -> now[key]?.let { now + (key to it.copy(state = Download.State.Done, bytes = target.length())) } ?: now }
        } catch (e: IOException) {
            fail(key, e)
        }
        remember()
    }

    private fun fail(key: String, e: IOException) {
        Log.w("Teleplex", "Download failed", e)
        set(key, Download.State.Failed(e.message ?: "Download failed."))
    }

    private fun set(key: String, state: Download.State) =
        _all.update { now -> now[key]?.let { now + (key to it.copy(state = state)) } ?: now }

    @Synchronized
    private fun remember() {
        try {
            dir.mkdirs()
            index.writeText(_all.value.values.joinToString("\n") { "${it.key}\t${it.name.replace(Regex("\\s+"), " ")}" })
        } catch (e: IOException) {
            Log.w("Teleplex", "Couldn't save the download list", e)
        }
    }

    private fun restore() {
        val saved = try {
            if (index.isFile) index.readLines() else emptyList()
        } catch (e: IOException) {
            emptyList()
        }
        val found = saved.filter { '\t' in it }.associate { line ->
            val key = line.substringBefore('\t')
            val file = target(key)
            key to Download(key, line.substringAfter('\t'), if (file.isFile) Download.State.Done else Download.State.Waiting, file.length())
        }
        _all.update { found + it }
    }
}
