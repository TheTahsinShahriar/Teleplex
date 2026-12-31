package dev.teleplex.app.telegram

import android.content.Context

/** App-wide Telegram objects. Built once by the Application, before TDLib starts. */
class Telegram(context: Context) {
    val client = TelegramClient(context)
    val files = FileStore(client)
    val chats = ChatStore(client)
    val settings = TelegramSettings(context.applicationContext, client, files)
}
