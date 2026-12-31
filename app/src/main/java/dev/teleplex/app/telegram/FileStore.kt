package dev.teleplex.app.telegram

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import org.drinkless.tdlib.TdApi

/** Downloads Telegram files and remembers where the finished ones are on disk. */
class FileStore(private val client: TelegramClient) {

    private val paths = ConcurrentHashMap<Int, String>()
    private val changes = MutableSharedFlow<TdApi.File>(
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    init {
        client.addListener { update ->
            if (update is TdApi.UpdateFile) {
                remember(update.file)
                changes.tryEmit(update.file)
            }
        }
    }

    /** Download progress for one file. */
    fun updates(fileId: Int): Flow<TdApi.File> = changes.filter { it.id == fileId }

    /** Already-downloaded path, without touching the network. */
    fun cachedPath(fileId: Int): String? = paths[fileId]?.takeIf { File(it).exists() }

    /** Downloads the whole file if needed and returns its path; null when that fails. */
    suspend fun path(fileId: Int, priority: Int = 8): String? {
        if (fileId == 0) return null
        cachedPath(fileId)?.let { return it }
        val file = client.callOrNull(TdApi.DownloadFile(fileId, priority, 0, 0, true)) ?: return null
        remember(file)
        return cachedPath(fileId)
    }

    fun clear() = paths.clear()

    private fun remember(file: TdApi.File) {
        val local = file.local ?: return
        if (local.isDownloadingCompleted && !local.path.isNullOrEmpty()) {
            paths[file.id] = local.path
        } else {
            paths.remove(file.id)
        }
    }
}
