package dev.teleplex.app.telegram

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.teleplex.app.ui.chat.ChatItem
import dev.teleplex.app.ui.chat.ChatKind
import dev.teleplex.app.ui.chat.ConversationState
import dev.teleplex.app.ui.chat.FolderTab
import dev.teleplex.app.ui.chat.arranged
import java.util.Collections
import java.util.TreeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi

/** A new message shown as a banner over whatever is on screen. */
data class Alert(val chat: ChatItem, val text: String)

/** What the chat screens read and do. Implemented live below and by the debug preview. */
interface ChatsSource {
    val folders: StateFlow<List<FolderTab>>
    val folder: StateFlow<FolderTab>
    /** Null until the first page of chats has arrived. */
    val chats: StateFlow<List<ChatItem>?>
    val conversation: StateFlow<ConversationState?>
    val alert: StateFlow<Alert?>
    val online: StateFlow<Boolean>
    fun selectFolder(tab: FolderTab)
    fun openConversation(chatId: Long)
    fun closeConversation()
    fun loadOlder()
    fun send(text: String)
    fun dismissAlert()
}

class ChatsViewModel(private val telegram: Telegram) : ViewModel(), ChatsSource {

    private val client = telegram.client
    private val store = telegram.chats

    private val _folders = MutableStateFlow(listOf(MAIN_FOLDER))
    override val folders: StateFlow<List<FolderTab>> = _folders

    private val _folder = MutableStateFlow(MAIN_FOLDER)
    override val folder: StateFlow<FolderTab> = _folder

    private val _chats = MutableStateFlow<List<ChatItem>?>(null)
    override val chats: StateFlow<List<ChatItem>?> = _chats

    private val _conversation = MutableStateFlow<ConversationState?>(null)
    override val conversation: StateFlow<ConversationState?> = _conversation

    private val _alert = MutableStateFlow<Alert?>(null)
    override val alert: StateFlow<Alert?> = _alert

    override val online: StateFlow<Boolean> = client.online

    /** Messages of the open chat by id. Guarded by itself. */
    private val messages = TreeMap<Long, TdApi.Message>()
    @Volatile private var openId = 0L
    private var openJob: Job? = null
    private var olderJob: Job? = null
    private var reachedStart = false

    private val loadedLists = Collections.synchronizedMap(HashMap<Int?, Boolean>())
    private val listener: (TdApi.Object) -> Unit = ::onUpdate

    init {
        client.addListener(listener)
        viewModelScope.launch {
            client.authState.collect { state ->
                if (state is AuthState.Ready) {
                    loadList(_folder.value.id)
                } else {
                    loadedLists.clear()
                    closeConversation()
                    _folder.value = MAIN_FOLDER
                    _chats.value = null
                }
            }
        }
        viewModelScope.launch {
            val settings = telegram.settings.local
            var landed = false
            combine(store.folders, settings.revision) { infos, _ -> infos }.collect { infos ->
                val tabs = (listOf(MAIN_FOLDER) + infos.map { FolderTab(it.id, it.title) }).arranged(settings.folderOrder, settings.hiddenFolders)
                _folders.value = tabs
                // The first folder opens, once the folders are known; after that it stays where it is.
                val at = tabs.firstOrNull { it.id == _folder.value.id }.takeIf { landed || infos.isEmpty() } ?: tabs.first()
                landed = infos.isNotEmpty()
                if (at.id != _folder.value.id) selectFolder(at) else _folder.value = at
            }
        }
        // Updates arrive in bursts of hundreds; redraw at most a few times a second.
        viewModelScope.launch(Dispatchers.Default) {
            combine(store.revision, _folder) { revision, folder -> revision to folder }
                .conflate()
                .collect {
                    publishChats()
                    delay(REDRAW_MS)
                }
        }
    }

    private fun publishChats() {
        val folder = _folder.value
        val list = store.list(folder.id).map { it.toItem(store, folder.id) }
        if (list.isNotEmpty() || loadedLists[folder.id] == true) _chats.value = list
        if (openId != 0L) publishConversation()
    }

    override fun selectFolder(tab: FolderTab) {
        if (tab == _folder.value) return
        _chats.value = null
        _folder.value = tab
        loadList(tab.id)
    }

    /** Fetches one page of a list; positions then arrive as updates. */
    private fun loadList(folderId: Int?) {
        if (loadedLists.containsKey(folderId)) return
        loadedLists[folderId] = false
        viewModelScope.launch {
            val list = folderId?.let { TdApi.ChatListFolder(it) } ?: TdApi.ChatListMain()
            // LoadChats answers with an error once everything is loaded.
            repeat(MAX_LIST_PAGES) {
                try {
                    client.call(TdApi.LoadChats(list, 100))
                } catch (e: TdException) {
                    loadedLists[folderId] = true
                    publishChats()
                    return@launch
                }
            }
            loadedLists[folderId] = true
            publishChats()
        }
    }

    override fun openConversation(chatId: Long) {
        if (openId == chatId) return
        closeConversation()
        openId = chatId
        reachedStart = false
        openJob = viewModelScope.launch(Dispatchers.Default) {
            val chat = store.chat(chatId) ?: client.callOrNull(TdApi.GetChat(chatId))?.also(store::put) ?: return@launch
            _conversation.value = ConversationState(chat.toItem(store), canWrite = store.canWrite(chat))
            client.callOrNull(TdApi.OpenChat(chatId))
            // The first call often returns only what's cached, sometimes a single message.
            var loaded = true
            while (loaded && size() < FIRST_PAGE) loaded = fetchOlder(chatId)
            if (openId != chatId) return@launch
            _conversation.update { it?.copy(loading = false) }
            publishConversation()
            markRead(chatId)
        }
    }

    override fun closeConversation() {
        val id = openId
        openId = 0L
        openJob?.cancel()
        olderJob?.cancel()
        synchronized(messages) { messages.clear() }
        _conversation.value = null
        if (id != 0L && client.authState.value is AuthState.Ready) {
            viewModelScope.launch { client.callOrNull(TdApi.CloseChat(id)) }
        }
    }

    override fun loadOlder() {
        val id = openId
        if (id == 0L || reachedStart || olderJob?.isActive == true || openJob?.isActive == true) return
        olderJob = viewModelScope.launch(Dispatchers.Default) {
            fetchOlder(id)
            publishConversation()
        }
    }

    /** Adds one page of history. Returns false at the start of the chat, or on failure. */
    private suspend fun fetchOlder(chatId: Long): Boolean {
        val from = synchronized(messages) { messages.keys.firstOrNull() } ?: 0L
        val result = try {
            client.call(TdApi.GetChatHistory(chatId, from, 0, 50, false))
        } catch (e: TdException) {
            if (openId == chatId) {
                _conversation.update { it?.copy(error = "Couldn't load messages. Check your connection and open the chat again.") }
            }
            return false
        }
        if (openId != chatId) return false
        val added = synchronized(messages) {
            val before = messages.size
            result.messages.orEmpty().filterNotNull().forEach { messages[it.id] = it }
            messages.size - before
        }
        if (added == 0) reachedStart = true
        publishConversation()
        return added > 0
    }

    private fun size() = synchronized(messages) { messages.size }

    override fun send(text: String) {
        val chatId = openId
        val body = text.trim()
        if (chatId == 0L || body.isEmpty()) return
        viewModelScope.launch {
            _conversation.update { it?.copy(error = null) }
            val content = TdApi.InputMessageText(TdApi.FormattedText(body, emptyArray()), null, true)
            try {
                // The pending message comes back here and as an update; both land on the same id.
                val message = client.call(TdApi.SendMessage(chatId, 0, null, null, null, content))
                edit(chatId) { if (message.id !in this) put(message.id, message) }
            } catch (e: TdException) {
                _conversation.update { it?.copy(error = "Message not sent. ${e.message}") }
            }
        }
    }

    private fun markRead(chatId: Long) {
        val newest = synchronized(messages) { messages.keys.lastOrNull() } ?: return
        viewModelScope.launch {
            client.callOrNull(
                TdApi.ViewMessages(chatId, longArrayOf(newest), TdApi.MessageSourceChatHistory(), true),
            )
        }
    }

    override fun dismissAlert() {
        _alert.value = null
    }

    private inline fun edit(chatId: Long, block: TreeMap<Long, TdApi.Message>.() -> Unit) {
        if (chatId != openId) return
        synchronized(messages) { messages.block() }
        publishConversation()
    }

    private fun publishConversation() {
        val id = openId
        val chat = store.chat(id) ?: return
        val items = synchronized(messages) { messages.values.toList() }.map { it.toItem(chat, store) }
        _conversation.update { state ->
            if (state == null || state.chat.id != id || openId != id) state
            else state.copy(chat = chat.toItem(store), messages = items, canWrite = store.canWrite(chat))
        }
    }

    private fun onUpdate(update: TdApi.Object) {
        when (update) {
            is TdApi.UpdateNewMessage -> {
                val message = update.message
                if (message.chatId == openId) {
                    edit(message.chatId) { put(message.id, message) }
                    if (!message.isOutgoing) markRead(message.chatId)
                } else {
                    maybeAlert(message)
                }
            }
            is TdApi.UpdateMessageSendSucceeded -> edit(update.message.chatId) {
                remove(update.oldMessageId)
                put(update.message.id, update.message)
            }
            is TdApi.UpdateMessageSendFailed -> edit(update.message.chatId) {
                remove(update.oldMessageId)
                put(update.message.id, update.message)
            }
            is TdApi.UpdateMessageContent -> edit(update.chatId) {
                get(update.messageId)?.content = update.newContent
            }
            is TdApi.UpdateDeleteMessages ->
                if (update.isPermanent && !update.fromCache) {
                    edit(update.chatId) { update.messageIds.forEach(::remove) }
                }
        }
    }

    private fun maybeAlert(message: TdApi.Message) {
        if (message.isOutgoing || message.content.isService()) return
        if (!telegram.settings.local[TeleplexSettings.Key.IN_APP_ALERTS]) return
        // Catching up after being offline isn't news.
        if (System.currentTimeMillis() / 1000 - message.date > ALERT_MAX_AGE_SEC) return
        val chat = store.chat(message.chatId) ?: return
        if (store.isMuted(chat)) return
        val item = chat.toItem(store)
        val sender = if (item.kind == ChatKind.GROUP) store.senderName(message.senderId) else ""
        val text = message.content.summary().replace('\n', ' ')
        _alert.value = Alert(item, if (sender.isEmpty()) text else "$sender: $text")
    }

    override fun onCleared() = client.removeListener(listener)

    companion object {
        val MAIN_FOLDER = FolderTab(null, "All chats")
        private const val REDRAW_MS = 100L
        private const val FIRST_PAGE = 30
        private const val MAX_LIST_PAGES = 5
        private const val ALERT_MAX_AGE_SEC = 60
    }
}
