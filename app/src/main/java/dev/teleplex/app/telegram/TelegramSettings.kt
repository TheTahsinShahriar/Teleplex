package dev.teleplex.app.telegram

import android.content.Context
import org.drinkless.tdlib.TdApi

/** The three chat groups Telegram keeps separate notification settings for. */
enum class AlertScope(val td: () -> TdApi.NotificationSettingsScope) {
    PRIVATE({ TdApi.NotificationSettingsScopePrivateChats() }),
    GROUPS({ TdApi.NotificationSettingsScopeGroupChats() }),
    CHANNELS({ TdApi.NotificationSettingsScopeChannelChats() }),
}

/** Local preferences plus the settings that live in the Telegram account. */
class TelegramSettings(
    context: Context,
    private val client: TelegramClient,
    private val files: FileStore,
) {
    val local = TeleplexSettings(context)

    suspend fun scopeEnabled(scope: AlertScope): Boolean? =
        client.callOrNull(TdApi.GetScopeNotificationSettings(scope.td()))?.let { it.muteFor == 0 }

    /** Changes only the mute window, so sounds and story settings on the account survive. */
    suspend fun setScopeEnabled(scope: AlertScope, enabled: Boolean): Boolean {
        val current = client.callOrNull(TdApi.GetScopeNotificationSettings(scope.td())) ?: return false
        current.muteFor = if (enabled) 0 else Int.MAX_VALUE
        return client.callOrNull(TdApi.SetScopeNotificationSettings(scope.td(), current)) != null
    }

    /** Bytes used by downloaded files. */
    suspend fun cacheSize(): Long? = client.callOrNull(TdApi.GetStorageStatisticsFast())?.filesSize

    /** Deletes every downloaded file TDLib allows; they download again when needed. */
    suspend fun clearCache(): Boolean {
        val request = TdApi.OptimizeStorage().apply {
            size = 0
            ttl = 0
            count = 0
            immunityDelay = 0
        }
        val done = client.callOrNull(request) != null
        files.clear()
        return done
    }
}
