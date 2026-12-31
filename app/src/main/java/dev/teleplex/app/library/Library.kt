package dev.teleplex.app.library

import android.content.Context
import android.util.Log
import dev.teleplex.app.telegram.AuthState
import dev.teleplex.app.telegram.TdException
import dev.teleplex.app.telegram.Telegram
import dev.teleplex.app.telegram.TeleplexSettings.Key
import dev.teleplex.app.telegram.bodyText
import dev.teleplex.app.telegram.kind
import dev.teleplex.app.telegram.toMedia
import dev.teleplex.app.ui.chat.ChatKind
import dev.teleplex.app.ui.media.MediaItem
import dev.teleplex.app.player.TelegramFrameSource
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi

/** Finds films and shows in the account. Runs only in streaming mode. */
class Library(context: Context, private val telegram: Telegram, private val scope: CoroutineScope) :
    LibraryCore(File(context.filesDir, "library"), telegram.settings.local, scope) {

    private val client = telegram.client
    private val resolved = ConcurrentHashMap<Pair<Long, Long>, MediaItem>()
    private var scan: Job? = null

    /** Off in the debug preview, which has its own library. */
    @Volatile var enabled = true

    init {
        scope.launch {
            settings.revision.map { settings[Key.RECENT_ONLY] }.distinctUntilChanged().drop(1).collect { recent ->
                if (!enabled) return@collect
                refresh()
                // Older files may never have been looked at.
                if (!recent && settings[Key.STREAMING]) startScan(full = true)
            }
        }
        scope.launch {
            while (true) {
                delay(3_600_000L)
                if (enabled && settings[Key.STREAMING]) refresh()
            }
        }
        scope.launch {
            combine(client.authState, settings.revision) { auth, _ -> auth to settings[Key.STREAMING] }
                .distinctUntilChanged { a, b -> a.first::class == b.first::class && a.second == b.second }
                .collect { (auth, streaming) -> onState(auth, streaming) }
        }
        scope.launch {
            combine(telegram.chats.folders, client.authState, settings.revision) { folders, auth, _ ->
                if (auth is AuthState.Ready && settings[Key.STREAMING]) folders else emptyList()
            }.distinctUntilChanged().collectLatest { infos ->
                for (info in infos) {
                    for (page in 0 until 10) client.callOrNull(TdApi.LoadChats(TdApi.ChatListFolder(info.id), 100)) ?: break
                }
                // Chats move between folders now and then.
                telegram.chats.revision.collect {
                    _folders.value = infos.map { info -> Folder(info.id, info.title, telegram.chats.list(info.id).mapTo(LinkedHashSet()) { it.id }) }
                        .filter { it.chats.isNotEmpty() }
                    delay(2_000)
                }
            }
        }
        client.addListener { update ->
            if (update is TdApi.UpdateNewMessage) onNewMessage(update.message)
            if (update is TdApi.UpdateDeleteMessages && update.isPermanent && !update.fromCache) onDeleted(update)
        }
    }

    private suspend fun onState(auth: AuthState, streaming: Boolean) {
        if (!enabled) return
        when (auth) {
            is AuthState.Ready -> if (streaming) {
                if (saved.files.isEmpty()) load()
                startScan(full = System.currentTimeMillis() - saved.scannedAt > FULL_SCAN_MS)
            } else {
                stopScan()
            }
            // Signed out: nothing about the account may stay behind.
            is AuthState.WaitPhone, is AuthState.WaitQrScan -> {
                stopScan()
                resolved.clear()
                searched.clear()
                if (settings[Key.SETUP_DONE]) {
                    change(write = false) { Saved() }
                    wipe()
                    _state.value = LibraryState()
                }
            }
            else -> stopScan()
        }
    }

    private suspend fun stopScan() {
        scan?.cancel()
        scan?.join()
        _state.update { it.copy(scanning = false) }
    }

    override fun rescan() = startScan(full = true)

    override fun checkNew() {
        if (enabled && settings[Key.STREAMING] && !_state.value.scanning) startScan(full = false)
    }

    override fun setSources(chats: Set<Long>?) {
        super.setSources(chats)
        if (settings[Key.STREAMING]) startScan(full = true)
    }

    @Synchronized
    private fun startScan(full: Boolean) {
        val previous = scan
        previous?.cancel()
        if (client.authState.value !is AuthState.Ready) return
        scan = scope.launch {
            previous?.join()
            _state.update { it.copy(scanning = true, problem = null) }
            try {
                scan(full)
                _state.update { it.copy(scanning = false) }
            } catch (e: TdException) {
                Log.w("Teleplex", "Library scan stopped: ${e.code} ${e.message}")
                _state.update {
                    it.copy(scanning = false, problem = "Couldn't finish looking for titles. Check your connection and try again.")
                }
            }
        }
    }

    private suspend fun scan(full: Boolean) {
        val sources = settings.sources
        val known = saved.files.mapTo(HashSet()) { it.key }
        val found = LinkedHashMap<String, VideoFile>()
        suspend fun publish() = change { now ->
            val kept = now.files.filter { sources == null || it.chatId in sources }.associateBy { it.key }
            now.copy(files = (kept + found).values.toList())
        }
        publish()
        for (chatId in sources ?: setOf(null)) {
            // Films arrive both as videos and as plain files.
            for (filter in listOf(TdApi.SearchMessagesFilterVideo(), TdApi.SearchMessagesFilterDocument())) {
                var pages = 0
                messages(chatId, filter) { page ->
                    val items = page.mapNotNull { it.toMedia(titleOf(it.chatId))?.also(::remember)?.toVideoFile() }
                        .filter { it.belongs() }
                    items.forEach { found[it.key] = it }
                    pages++
                    if (pages % 5 == 1 && items.isNotEmpty()) publish()
                    // Results come newest first, so nothing after a page of old files counts either.
                    if (settings[Key.RECENT_ONLY] && page.isNotEmpty() && page.none { it.date >= recentSince() }) return@messages false
                    // A quick scan stops at the first page of titles it already has.
                    full || (items.isEmpty() && pages < QUICK_PAGES) || items.any { it.key !in known }
                }
            }
        }
        if (full) {
            searched.clear()
            change { now ->
                // Too old to be found again, but still downloaded or half watched.
                val older = now.files.filter { settings[Key.RECENT_ONLY] && it.dateSec < recentSince() && inUse(it) && (sources == null || it.chatId in sources) }
                now.copy(files = (older.associateBy { it.key } + found).values.toList(), scannedAt = System.currentTimeMillis())
            }
        } else {
            publish()
        }
        findPosters()
    }

    /** Channels often post a poster with the title in its caption, next to the files. */
    private suspend fun findPosters() {
        val titles = _state.value.all
        // The poster's caption can spell the title differently from the files.
        val wanted = titles.filter { it.art == null && !it.other }.associate { Stem(it.name).key to titleKey(it.name) }
        if (wanted.isEmpty()) return
        val art = HashMap<String, Art>()
        val chats = titles.flatMap { it.allFiles }.groupingBy { it.chatId }.eachCount()
            .entries.sortedByDescending { it.value }.take(POSTER_CHATS).map { it.key }
        for (chatId in chats) {
            var pages = 0
            messages(chatId, TdApi.SearchMessagesFilterPhoto()) { page ->
                for (message in page) {
                    val key = message.content.bodyText().lineSequence().filter { it.isNotBlank() }.take(3)
                        .map { Stem(TitleParser.read(it).title).key }
                        .firstOrNull { it.length > 2 && it in wanted }?.let(wanted::get) ?: continue
                    val photo = message.toMedia("") ?: continue
                    val portrait = photo.height > photo.width
                    if (art[key] == null || portrait && art[key]?.portrait == false) {
                        art[key] = Art(message.chatId, message.id, photo.miniThumb, portrait)
                    }
                }
                ++pages < POSTER_PAGES && art.size < wanted.size
            }
        }
        if (art.isNotEmpty()) change { it.copy(art = it.art + art) }
    }

    /** Pages through matching messages, newest first, until [use] returns false. A null chat means all of them. */
    private suspend fun messages(
        chatId: Long?,
        filter: TdApi.SearchMessagesFilter,
        query: String = "",
        use: suspend (List<TdApi.Message>) -> Boolean,
    ) {
        var offset = ""
        var from = 0L
        while (true) {
            val page: List<TdApi.Message>
            val more: Boolean
            if (chatId == null) {
                val request = TdApi.SearchMessages()
                request.query = ""
                request.offset = offset
                request.limit = 100
                request.filter = filter
                val result = patient(request)
                page = result.messages.orEmpty().filterNotNull()
                offset = result.nextOffset.orEmpty()
                more = offset.isNotEmpty()
            } else {
                // A chat the account has left since it was chosen is skipped.
                client.callOrNull(TdApi.GetChat(chatId)) ?: return
                val request = TdApi.SearchChatMessages()
                request.chatId = chatId
                request.query = query
                request.fromMessageId = from
                request.limit = 100
                request.filter = filter
                val result = patient(request)
                page = result.messages.orEmpty().filterNotNull()
                from = result.nextFromMessageId
                more = from != 0L
            }
            if (!use(page) || !more) return
        }
    }

    /** Waits out Telegram's rate limits instead of failing. */
    private suspend fun <T : TdApi.Object> patient(request: TdApi.Function<T>): T {
        while (true) {
            try {
                return client.call(request)
            } catch (e: TdException) {
                if (e.code != 429) throw e
                val seconds = Regex("\\d+").find(e.message.orEmpty())?.value?.toLongOrNull() ?: 5
                delay((seconds + 1) * 1000)
            }
        }
    }

    private suspend fun titleOf(chatId: Long): String =
        (telegram.chats.chat(chatId) ?: client.callOrNull(TdApi.GetChat(chatId)))?.title.orEmpty()

    private fun remember(item: MediaItem) {
        resolved[item.chatId to item.messageId] = item
    }

    private fun onNewMessage(message: TdApi.Message) {
        val sources = settings.sources
        if (!settings[Key.STREAMING] || sources != null && message.chatId !in sources) return
        val item = message.toMedia(telegram.chats.chat(message.chatId)?.title.orEmpty()) ?: return
        val file = item.toVideoFile()?.takeIf { it.belongs() } ?: return
        remember(item)
        scope.launch { change { now -> now.copy(files = now.files.filter { it.key != file.key } + file) } }
    }

    private fun onDeleted(update: TdApi.UpdateDeleteMessages) {
        val gone = update.messageIds.mapTo(HashSet()) { "${update.chatId}:$it" }
        if (saved.files.none { it.key in gone }) return
        scope.launch { change { now -> now.copy(files = now.files.filter { it.key !in gone }) } }
    }

    override suspend fun resolve(chatId: Long, messageId: Long): MediaItem? {
        resolved[chatId to messageId]?.let { return it }
        client.callOrNull(TdApi.GetChat(chatId)) ?: return null
        return client.callOrNull(TdApi.GetMessage(chatId, messageId))?.toMedia(titleOf(chatId))?.also(::remember)
    }

    private suspend fun find(key: String): MediaItem? =
        resolve(key.substringBefore(':').toLong(), key.substringAfter(':').toLong())

    override suspend fun fetch(key: String, progress: (Float) -> Unit): File = coroutineScope {
        client.authState.first { it is AuthState.Ready }
        val item = find(key) ?: throw IOException("This video isn't available any more.")
        if (downloads.freeBytes() < item.sizeBytes + SPARE_BYTES) throw IOException("Not enough space on this TV.")
        val watch = launch {
            telegram.files.updates(item.fileId).collect { file ->
                progress(file.local.downloadedSize.toFloat() / maxOf(file.size, file.expectedSize, 1L))
            }
        }
        try {
            // Playing the same video takes over its download, so that comes first.
            var attempt = 0
            while (attempt < 5) {
                telegram.files.path(item.fileId, priority = 4)?.let { return@coroutineScope File(it) }
                if (downloads.playing.value == key) {
                    downloads.playing.first { it != key }
                    delay(1_000)
                } else {
                    delay(++attempt * 2000L)
                }
            }
            throw IOException("Download failed. Check your connection.")
        } finally {
            watch.cancel()
        }
    }

    override suspend fun discard(key: String) {
        if (downloads.playing.value == key) return
        val fileId = resolved[key.substringBefore(':').toLong() to key.substringAfter(':').toLong()]?.fileId ?: return
        client.callOrNull(TdApi.CancelDownloadFile(fileId, false))
        client.callOrNull(TdApi.DeleteFile(fileId))
    }

    private val searched: MutableSet<String> = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    override suspend fun findOlder(title: Title) {
        if (!settings[Key.RECENT_ONLY] || !searched.add(title.key)) return
        val found = LinkedHashMap<String, VideoFile>()
        // The names the files use, not the one the person gave it.
        val names = title.allFiles.mapNotNull { it.parsed?.title }.distinct().take(3)
        try {
            for (chatId in title.allFiles.map { it.chatId }.distinct().take(5)) for (name in names) {
                for (filter in listOf(TdApi.SearchMessagesFilterVideo(), TdApi.SearchMessagesFilterDocument())) {
                    var pages = 0
                    messages(chatId, filter, name) { page ->
                        page.mapNotNull { it.toMedia(titleOf(it.chatId))?.also(::remember)?.toVideoFile() }
                            .filter { it.belongs() && it.parsed?.isEpisode == true }.forEach { found[it.key] = it }
                        ++pages < OLDER_PAGES
                    }
                }
            }
        } catch (e: TdException) {
            searched -= title.key
            Log.w("Teleplex", "Couldn't look for older episodes: ${e.code} ${e.message}")
        }
        if (found.isNotEmpty()) change { now -> now.copy(files = (now.files.associateBy { it.key } + found).values.toList()) }
    }

    override suspend fun openForFrame(video: VideoFile): FrameSource? {
        val item = resolve(video.chatId, video.messageId) ?: return null
        val busy = { downloads.playing.value == video.key || downloads.all.value[video.key]?.pending == true }
        if (busy() || downloads.freeBytes() < SPARE_BYTES) return null
        return TelegramFrameSource(client, item.fileId, busy, stop = { downloads.playing.value != null })
    }

    override suspend fun chats(): List<SourceChat> {
        for (list in listOf(TdApi.ChatListMain(), TdApi.ChatListArchive())) {
            // Answers with an error once everything is loaded.
            for (page in 0 until 20) client.callOrNull(TdApi.LoadChats(list, 100)) ?: break
        }
        val counts = saved.files.groupingBy { it.chatId }.eachCount()
        return telegram.chats.everything()
            .map { SourceChat(it.id, it.title.orEmpty().ifBlank { "Deleted account" }, it.type.kind(), counts[it.id] ?: 0) }
            .sortedWith(
                compareByDescending<SourceChat> { it.videos }.thenBy { it.kind == ChatKind.PERSON }.thenBy { it.title.lowercase() },
            )
    }

    private companion object {
        const val SPARE_BYTES = 300L shl 20
        const val FULL_SCAN_MS = 3 * 24 * 3_600_000L
        const val QUICK_PAGES = 3
        const val OLDER_PAGES = 5
        const val POSTER_CHATS = 25
        const val POSTER_PAGES = 8
    }
}
