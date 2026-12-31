package dev.teleplex.app

import dev.teleplex.app.library.Folder
import dev.teleplex.app.library.LibraryCore
import dev.teleplex.app.library.SourceChat
import dev.teleplex.app.library.VideoFile
import dev.teleplex.app.library.belongs
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.ui.chat.ChatKind
import dev.teleplex.app.ui.media.MediaItem
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Made-up file names run through the real title detection, for `--ez preview true --ez streaming true`. */
class DemoLibrary(private val dir: File, settings: TeleplexSettings, private val scope: CoroutineScope) : LibraryCore(dir, settings, scope) {

    private val names = listOf(
        "The.Long.Thaw.2019.2160p.BluRay.x265.mkv", "The Long Thaw (2019) 720p.mp4", "Paper.Lanterns.2021.1080p.WEB-DL.mkv",
        "Signal_Decay_2020_1080p.mkv", "Neon Streetlights (2017).mkv", "Grain.Silo.Heist.2022.720p.mkv", "Attic.1994.480p.avi",
        "Salt.and.Cedar.2023.1080p.mkv", "The.Cartographers.Daughter.2015.1080p.mkv", "Northbound (2024) 4K.mkv", "Board meeting.mp4",
    ) + (1..9).map { "Harbour.Lights.S01E0$it.1080p.WEB-DL.mkv" } + (1..6).map { "Harbour.Lights.S02E0$it.1080p.WEB-DL.mkv" } +
        (1..12).map { "[Subs] Moon Courier - %02d [720p].mkv".format(it) } + (1..4).map { "Kitchen Table S01E0$it.mp4" }

    private val files = names.mapIndexed { index, name ->
        val chat = if (index % 3 == 0) 1L to "Film club" else 3L to "Open Air Cinema"
        VideoFile(chat.first, 1000L + index, chat.second, name, "", if ("E0" in name || "Moon" in name) 2520 else 6400 + index * 60, (700L + index * 13) shl 20, (System.currentTimeMillis() / 1000).toInt() - (names.size - index) * 3600)
    }.filter { it.belongs() }

    init {
        _folders.value = listOf(Folder(1, "Family night", setOf(1L)), Folder(2, "Series", setOf(3L)))
        scope.launch {
            load()
            fill()
        }
    }

    private suspend fun fill() = change { now -> now.copy(files = files.filter { settings.sources?.contains(it.chatId) != false }) }

    /** Every video is sample.mp4, if that was put in the demo folder. */
    override fun localFile(key: String): File? = super.localFile(key) ?: File(dir, "sample.mp4").takeIf { it.isFile }

    override val preview get() = true

    override fun rescan() {
        scope.launch {
            _state.update { it.copy(scanning = true) }
            delay(1500)
            fill()
            _state.update { it.copy(scanning = false) }
        }
    }

    override fun setSources(chats: Set<Long>?) {
        super.setSources(chats)
        rescan()
    }

    override suspend fun resolve(chatId: Long, messageId: Long): MediaItem? = null

    /** Copies sample.mp4 from the demo folder, if one was put there. */
    override suspend fun fetch(key: String, progress: (Float) -> Unit): File {
        for (step in 1..20) {
            delay(200)
            progress(step / 20f)
        }
        val sample = File(dir, "sample.mp4")
        if (!sample.isFile) throw IOException("This is a preview, so there's nothing to download.")
        return sample.copyTo(File(dir, "copy.mp4"), overwrite = true)
    }

    override suspend fun chats(): List<SourceChat> = DemoData.chats.map { chat ->
        SourceChat(chat.id, chat.title, chat.kind, files.count { it.chatId == chat.id })
    }.sortedWith(compareByDescending<SourceChat> { it.videos }.thenBy { it.kind == ChatKind.PERSON })
}
