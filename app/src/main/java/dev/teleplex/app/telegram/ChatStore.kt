package dev.teleplex.app.telegram

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.drinkless.tdlib.TdApi

/** A Telegram chat folder, as pushed by TDLib. */
data class FolderInfo(val id: Int, val title: String)

/**
 * In-memory mirror of the account's chats, users and folders, kept current by TDLib updates.
 * [revision] changes whenever something visible in a chat list did.
 */
class ChatStore(client: TelegramClient) {

    private val chats = ConcurrentHashMap<Long, TdApi.Chat>()
    private val users = ConcurrentHashMap<Long, TdApi.User>()
    private val supergroups = ConcurrentHashMap<Long, TdApi.Supergroup>()
    private val basicGroups = ConcurrentHashMap<Long, TdApi.BasicGroup>()
    private val scopeMutes = ConcurrentHashMap<Int, Int>()

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision

    private val _folders = MutableStateFlow<List<FolderInfo>>(emptyList())
    val folders: StateFlow<List<FolderInfo>> = _folders

    init {
        client.addListener(::onUpdate)
    }

    fun chat(id: Long): TdApi.Chat? = chats[id]
    /** Every loaded chat that is still in some list. */
    fun everything(): List<TdApi.Chat> = chats.values.filter { chat -> chat.positions.orEmpty().any { it.order != 0L } }
    fun user(id: Long): TdApi.User? = users[id]

    /** Chats that belong to a list (null folder = the main list), in Telegram's order. */
    fun list(folderId: Int?): List<TdApi.Chat> = chats.values
        .mapNotNull { chat -> chat.positionIn(folderId)?.let { chat to it.order } }
        .sortedWith(
            compareByDescending<Pair<TdApi.Chat, Long>> { it.second }
                .thenByDescending { it.first.id },
        )
        .map { it.first }

    fun isMuted(chat: TdApi.Chat): Boolean {
        val settings = chat.notificationSettings ?: return false
        if (!settings.useDefaultMuteFor) return settings.muteFor > 0
        return (scopeMutes[chat.type.scopeConstructor()] ?: 0) > 0
    }

    fun isVerified(chat: TdApi.Chat): Boolean = when (val type = chat.type) {
        is TdApi.ChatTypePrivate -> users[type.userId]?.verificationStatus?.isVerified == true
        is TdApi.ChatTypeSupergroup -> supergroups[type.supergroupId]?.verificationStatus?.isVerified == true
        else -> false
    }

    /** Whether the signed-in user may post a text message here. */
    fun canWrite(chat: TdApi.Chat): Boolean {
        val status = when (val type = chat.type) {
            is TdApi.ChatTypeSupergroup -> {
                val group = supergroups[type.supergroupId] ?: return !type.isChannel
                if (type.isChannel) return group.status.canPost()
                group.status
            }
            is TdApi.ChatTypeBasicGroup -> basicGroups[type.basicGroupId]?.status ?: return true
            is TdApi.ChatTypePrivate -> return users[type.userId]?.type !is TdApi.UserTypeDeleted
            else -> return false
        }
        return when (status) {
            is TdApi.ChatMemberStatusCreator, is TdApi.ChatMemberStatusAdministrator -> true
            is TdApi.ChatMemberStatusMember -> chat.permissions?.canSendBasicMessages != false
            is TdApi.ChatMemberStatusRestricted ->
                status.isMember && status.permissions?.canSendBasicMessages == true
            else -> false
        }
    }

    fun senderName(sender: TdApi.MessageSender?): String = when (sender) {
        is TdApi.MessageSenderUser -> users[sender.userId]?.fullName().orEmpty()
        is TdApi.MessageSenderChat -> chats[sender.chatId]?.title.orEmpty()
        else -> ""
    }

    fun put(chat: TdApi.Chat) {
        chats.putIfAbsent(chat.id, chat)
        touch()
    }

    private fun touch() = _revision.update { it + 1 }

    private inline fun edit(chatId: Long, block: (TdApi.Chat) -> Unit) {
        block(chats[chatId] ?: return)
        touch()
    }

    private fun onUpdate(update: TdApi.Object) {
        when (update) {
            is TdApi.UpdateNewChat -> {
                chats[update.chat.id] = update.chat
                touch()
            }
            is TdApi.UpdateChatTitle -> edit(update.chatId) { it.title = update.title }
            is TdApi.UpdateChatPhoto -> edit(update.chatId) { it.photo = update.photo }
            is TdApi.UpdateChatPermissions -> edit(update.chatId) { it.permissions = update.permissions }
            is TdApi.UpdateChatNotificationSettings ->
                edit(update.chatId) { it.notificationSettings = update.notificationSettings }
            is TdApi.UpdateChatLastMessage -> edit(update.chatId) {
                it.lastMessage = update.lastMessage
                it.positions = update.positions ?: emptyArray()
            }
            is TdApi.UpdateChatPosition -> edit(update.chatId) {
                it.positions = it.positions.withPosition(update.position)
            }
            is TdApi.UpdateChatDraftMessage -> edit(update.chatId) {
                it.positions = update.positions ?: emptyArray()
            }
            is TdApi.UpdateChatReadInbox -> edit(update.chatId) {
                it.unreadCount = update.unreadCount
                it.lastReadInboxMessageId = update.lastReadInboxMessageId
            }
            is TdApi.UpdateChatReadOutbox ->
                edit(update.chatId) { it.lastReadOutboxMessageId = update.lastReadOutboxMessageId }
            is TdApi.UpdateChatIsMarkedAsUnread ->
                edit(update.chatId) { it.isMarkedAsUnread = update.isMarkedAsUnread }
            is TdApi.UpdateUser -> users[update.user.id] = update.user
            is TdApi.UpdateSupergroup -> {
                supergroups[update.supergroup.id] = update.supergroup
                touch()
            }
            is TdApi.UpdateBasicGroup -> {
                basicGroups[update.basicGroup.id] = update.basicGroup
                touch()
            }
            is TdApi.UpdateScopeNotificationSettings -> {
                scopeMutes[update.scope.constructor] = update.notificationSettings.muteFor
                touch()
            }
            is TdApi.UpdateChatFolders -> _folders.value = update.chatFolders.map { info ->
                FolderInfo(info.id, info.name?.text?.text?.takeIf { it.isNotBlank() } ?: "Folder")
            }
            is TdApi.UpdateAuthorizationState ->
                if (update.authorizationState is TdApi.AuthorizationStateClosed) clear()
        }
    }

    private fun clear() {
        chats.clear()
        users.clear()
        supergroups.clear()
        basicGroups.clear()
        scopeMutes.clear()
        _folders.value = emptyList()
        touch()
    }
}

internal fun TdApi.User.fullName(): String =
    listOf(firstName, lastName).filter { !it.isNullOrBlank() }.joinToString(" ").ifEmpty { "Deleted account" }

/** The chat's position in a list, or null when it isn't in it (order 0 means removed). */
internal fun TdApi.Chat.positionIn(folderId: Int?): TdApi.ChatPosition? =
    positions?.firstOrNull { it.order != 0L && it.list.matches(folderId) }

private fun TdApi.ChatList?.matches(folderId: Int?): Boolean =
    if (folderId == null) this is TdApi.ChatListMain
    else this is TdApi.ChatListFolder && chatFolderId == folderId

private fun sameList(a: TdApi.ChatList?, b: TdApi.ChatList?): Boolean =
    a?.constructor == b?.constructor &&
        (a as? TdApi.ChatListFolder)?.chatFolderId == (b as? TdApi.ChatListFolder)?.chatFolderId

/** Replaces the entry for the same list (folders are told apart by id); order 0 removes it. */
internal fun Array<TdApi.ChatPosition>?.withPosition(position: TdApi.ChatPosition): Array<TdApi.ChatPosition> {
    val others = orEmpty().filterNot { sameList(it.list, position.list) }
    return (if (position.order == 0L) others else others + position).toTypedArray()
}

private fun TdApi.ChatMemberStatus?.canPost(): Boolean = when (this) {
    is TdApi.ChatMemberStatusCreator -> true
    is TdApi.ChatMemberStatusAdministrator -> rights?.canPostMessages == true
    else -> false
}

private fun TdApi.ChatType?.scopeConstructor(): Int = when (this) {
    is TdApi.ChatTypePrivate, is TdApi.ChatTypeSecret -> TdApi.NotificationSettingsScopePrivateChats.CONSTRUCTOR
    is TdApi.ChatTypeSupergroup ->
        if (isChannel) TdApi.NotificationSettingsScopeChannelChats.CONSTRUCTOR
        else TdApi.NotificationSettingsScopeGroupChats.CONSTRUCTOR
    else -> TdApi.NotificationSettingsScopeGroupChats.CONSTRUCTOR
}
