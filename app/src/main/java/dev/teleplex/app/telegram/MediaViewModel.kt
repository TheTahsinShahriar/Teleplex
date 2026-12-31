package dev.teleplex.app.telegram

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.teleplex.app.ui.media.MediaCategory
import dev.teleplex.app.ui.media.MediaItem
import dev.teleplex.app.ui.media.MediaKind
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi

/** One shelf's worth of results. */
data class Shelf(
    val items: List<MediaItem> = emptyList(),
    val loading: Boolean = false,
    val failed: Boolean = false,
    /** TDLib paging cursor; null once there's nothing more. */
    val next: String? = "",
)

sealed interface SaveState {
    data class Working(val fraction: Float) : SaveState
    data class Done(val where: String) : SaveState
    data class Failed(val reason: String) : SaveState
}

/** What the media screens read and do. */
interface MediaSource {
    val shelves: StateFlow<Map<MediaCategory, Shelf>>
    /** Null while no search is active. */
    val results: StateFlow<Shelf?>
    val saves: StateFlow<Map<String, SaveState>>
    fun load()
    fun loadMore(category: MediaCategory)
    fun search(text: String, category: MediaCategory?)
    fun moreResults()
    fun clearSearch()
    fun save(item: MediaItem)
}

class MediaViewModel(context: Context, private val telegram: Telegram) : ViewModel(), MediaSource {

    private val app = context.applicationContext
    private val client = telegram.client

    private val _shelves = MutableStateFlow<Map<MediaCategory, Shelf>>(emptyMap())
    override val shelves: StateFlow<Map<MediaCategory, Shelf>> = _shelves

    private val _results = MutableStateFlow<Shelf?>(null)
    override val results: StateFlow<Shelf?> = _results

    private val _saves = MutableStateFlow<Map<String, SaveState>>(emptyMap())
    override val saves: StateFlow<Map<String, SaveState>> = _saves

    private var searchJob: Job? = null
    private var query = ""
    private var queryCategory: MediaCategory? = null
    private var loadedAt = 0L

    init {
        viewModelScope.launch {
            client.authState.collect { state ->
                if (state !is AuthState.Ready) {
                    _shelves.value = emptyMap()
                    _saves.value = emptyMap()
                    clearSearch()
                }
            }
        }
    }

    /** Loads the first page of every shelf, again if what's shown is getting old. */
    override fun load() {
        val now = System.currentTimeMillis()
        val stale = now - loadedAt > STALE_MS
        if (stale) loadedAt = now
        MediaCategory.entries.forEach { category ->
            val shelf = _shelves.value[category]
            if (shelf == null || shelf.failed || (stale && !shelf.loading)) {
                setShelf(category, (shelf ?: Shelf()).copy(loading = true, failed = false))
                viewModelScope.launch { fill(category, Shelf()) }
            }
        }
    }

    override fun loadMore(category: MediaCategory) {
        val shelf = _shelves.value[category] ?: return
        if (shelf.loading || shelf.next.isNullOrEmpty()) return
        setShelf(category, shelf.copy(loading = true))
        viewModelScope.launch { fill(category, shelf) }
    }

    private fun setShelf(category: MediaCategory, shelf: Shelf) =
        _shelves.update { it + (category to shelf) }

    private suspend fun fill(category: MediaCategory, start: Shelf) =
        setShelf(category, fetch("", category, start))

    /**
     * Reads pages until there are enough new items. Movies are filtered out of all videos,
     * so a page can contribute nothing; the page cap keeps that bounded.
     */
    private suspend fun fetch(query: String, category: MediaCategory?, start: Shelf): Shelf {
        val items = LinkedHashMap<String, MediaItem>()
        start.items.forEach { items[it.key] = it }
        var next: String? = start.next
        var pages = 0
        while (next != null && pages < MAX_PAGES && items.size - start.items.size < MIN_NEW_ITEMS) {
            val request = TdApi.SearchMessages().apply {
                this.query = query
                offset = next.orEmpty()
                limit = 100
                filter = category?.filter()
            }
            val found = try {
                client.call(request)
            } catch (e: TdException) {
                return start.copy(items = items.values.toList(), loading = false, failed = true, next = next)
            }
            found.messages.orEmpty().forEach { message ->
                val item = message.toMedia(titleOf(message.chatId)) ?: return@forEach
                if (category == null || category.accepts(item)) items[item.key] = item
            }
            next = found.nextOffset?.takeIf { it.isNotEmpty() }
            pages++
        }
        return Shelf(items.values.toList(), loading = false, failed = false, next = next)
    }

    private suspend fun titleOf(chatId: Long): String =
        (telegram.chats.chat(chatId) ?: client.callOrNull(TdApi.GetChat(chatId)))?.title.orEmpty()

    override fun search(text: String, category: MediaCategory?) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return clearSearch()
        query = trimmed
        queryCategory = category
        searchJob?.cancel()
        _results.value = Shelf(loading = true)
        searchJob = viewModelScope.launch { _results.value = fetch(trimmed, category, Shelf()) }
    }

    override fun moreResults() {
        val shelf = _results.value ?: return
        if (shelf.loading || shelf.next.isNullOrEmpty()) return
        _results.value = shelf.copy(loading = true)
        searchJob = viewModelScope.launch { _results.value = fetch(query, queryCategory, shelf) }
    }

    override fun clearSearch() {
        searchJob?.cancel()
        query = ""
        _results.value = null
    }

    /** Downloads the file and copies it to where other apps can reach it. */
    override fun save(item: MediaItem) {
        if (item.fileId == 0 || _saves.value[item.key] is SaveState.Working) return
        setSave(item, SaveState.Working(0f))
        viewModelScope.launch {
            val progress = launch {
                telegram.files.updates(item.fileId).collect { file ->
                    val total = maxOf(file.size, file.expectedSize, 1L)
                    setSave(item, SaveState.Working((file.local.downloadedSize.toFloat() / total).coerceIn(0f, 1f)))
                }
            }
            val path = telegram.files.path(item.fileId, priority = 16)
            progress.cancel()
            val result = if (path == null) {
                SaveState.Failed("Download failed. Check your connection and free space.")
            } else {
                try {
                    withContext(Dispatchers.IO) { SaveState.Done(export(File(path), item)) }
                } catch (e: IOException) {
                    SaveState.Failed("Couldn't save the file. There may not be enough space.")
                }
            }
            setSave(item, result)
        }
    }

    private fun setSave(item: MediaItem, state: SaveState) = _saves.update { it + (item.key to state) }

    private fun export(source: File, item: MediaItem): String {
        val name = exportName(item, source.name)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportToDownloads(source, name, item.mimeType)
            "Saved to Downloads as $name"
        } else {
            val dir = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: throw IOException("no storage")
            source.copyTo(File(dir, name), overwrite = true)
            "Saved to ${File(dir, name).path}"
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun exportToDownloads(source: File, name: String, mime: String) {
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            if (mime.isNotEmpty()) put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("insert failed")
        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("open failed")
            output.use { out -> source.inputStream().use { it.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (e: IOException) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private companion object {
        const val STALE_MS = 5 * 60_000L
        const val MAX_PAGES = 6
        const val MIN_NEW_ITEMS = 12
    }
}

internal const val MOVIE_MIN_SECONDS = 40 * 60

/** Long videos count as movies; a big video sent as a file has no duration, so size decides. */
internal fun MediaCategory.accepts(item: MediaItem): Boolean = when (this) {
    MediaCategory.MOVIES -> item.kind == MediaKind.VIDEO &&
        (item.durationSec >= MOVIE_MIN_SECONDS || (item.durationSec == 0 && item.sizeBytes >= 300L shl 20))
    else -> true
}

private fun MediaCategory.filter(): TdApi.SearchMessagesFilter = when (this) {
    MediaCategory.MOVIES, MediaCategory.VIDEOS -> TdApi.SearchMessagesFilterVideo()
    MediaCategory.PHOTOS -> TdApi.SearchMessagesFilterPhoto()
    MediaCategory.AUDIO -> TdApi.SearchMessagesFilterAudio()
    MediaCategory.FILES -> TdApi.SearchMessagesFilterDocument()
    MediaCategory.LINKS -> TdApi.SearchMessagesFilterUrl()
}

/** A safe file name: no path separators or control characters, always something. */
internal fun exportName(item: MediaItem, fallback: String): String {
    val raw = item.fileName.ifBlank { fallback }
    return raw.map { if (it in "/\\:*?\"<>|" || it.isISOControl()) '_' else it }.joinToString("")
        .trim('.', ' ').take(120).ifEmpty { "telegram-file" }
}
