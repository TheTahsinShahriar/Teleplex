package dev.teleplex.app.ui.setup

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.R
import dev.teleplex.app.hub.Hub
import dev.teleplex.app.hub.HubServer
import dev.teleplex.app.library.LibraryCore
import dev.teleplex.app.library.Sort
import dev.teleplex.app.library.SourceChat
import dev.teleplex.app.library.sortedBy
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.telegram.TeleplexSettings.Key
import dev.teleplex.app.ui.chat.FolderTab
import dev.teleplex.app.ui.chat.key
import dev.teleplex.app.ui.common.Art
import dev.teleplex.app.ui.common.LampSurface
import dev.teleplex.app.ui.common.PillButton
import dev.teleplex.app.ui.common.QrImage
import dev.teleplex.app.ui.common.Spinner
import dev.teleplex.app.ui.common.quiet
import dev.teleplex.app.ui.settings.SwitchMark
import dev.teleplex.app.ui.stream.LocalLibrary
import dev.teleplex.app.ui.theme.TvColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Opens the "set up from your phone" screen, which outlives a change of mode. */
val LocalPhoneSetup = staticCompositionLocalOf<() -> Unit> { {} }

val LocalHub = staticCompositionLocalOf<Hub> { error("No hub") }

/** First run after signing in: what the app is for, and for streaming, where to look. */
@Composable
fun SetupScreen() {
    val library = LocalLibrary.current
    val settings = library.settings
    val phone = LocalPhoneSetup.current
    var askSources by rememberSaveable { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    LaunchedEffect(askSources) {
        delay(50)
        runCatching { first.requestFocus() }
    }
    BackHandler(enabled = askSources) { askSources = false }
    fun finish(streaming: Boolean) {
        settings[Key.STREAMING] = streaming
        settings[Key.SETUP_DONE] = true
    }

    Row(
        Modifier.fillMaxSize().padding(horizontal = 72.dp),
        horizontalArrangement = Arrangement.spacedBy(56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(0.8f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Art(if (askSources) R.drawable.art_sources else R.drawable.art_multiplex, 224.dp, Modifier.padding(bottom = 12.dp))
            Text(
                if (askSources) "Where should Teleplex look?" else "What would you like on this TV?",
                style = MaterialTheme.typography.headlineLarge,
            )
            Text("You can change this later in Settings.", style = MaterialTheme.typography.bodyLarge, color = TvColors.TextQuiet)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (askSources) {
                Choice("My whole account", "Finds movies and series in every chat", Modifier.focusRequester(first)) {
                    library.setSources(null)
                    finish(true)
                }
                Choice("Only chats I choose", "Pick folders, channels and groups") { picking = true }
            } else {
                Choice("Plex mode", "Movies and series from your Telegram as a streaming home. Chats stay hidden.", Modifier.focusRequester(first)) {
                    askSources = true
                }
                Choice("Tele mode", "Your chats, photos, videos and files") { finish(false) }
            }
            Choice("Set it up on my phone or laptop", "Scan a code and use a bigger keyboard", onClick = phone)
        }
    }
    if (picking) SourcePicker(library) { chosen ->
        picking = false
        if (chosen) finish(true)
    }
}

@Composable
private fun Choice(title: String, detail: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    LampSurface(onClick, modifier.fillMaxWidth(), RoundedCornerShape(16.dp), TvColors.Dusk) {
        Column(Modifier.padding(horizontal = 22.dp, vertical = 16.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = quiet())
        }
    }
}

@Composable
private fun FullScreen(onClose: () -> Unit, content: @Composable () -> Unit) =
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(TvColors.Night)) { content() }
    }

private class PickRow(val id: String, val name: String, val detail: String, val on: Boolean)

/** Chooses the chats to look in. [onClose] says whether the choice was kept. */
@Composable
fun SourcePicker(library: LibraryCore, onClose: (Boolean) -> Unit) {
    val chats by produceState<List<SourceChat>?>(null) { value = library.chats() }
    val folders by library.folders.collectAsStateWithLifecycle()
    var chosen by remember { mutableStateOf(library.state.value.sources.orEmpty()) }
    PickList(
        "Choose where to look",
        if (chosen.isEmpty()) "Pick at least one chat" else if (chosen.size == 1) "1 chat chosen" else "${chosen.size} chats chosen",
        chats?.let { all ->
            folders.map {
                PickRow("folder ${it.id}", it.name, if (it.chats.size == 1) "Folder | 1 chat" else "Folder | ${it.chats.size} chats", chosen.containsAll(it.chats))
            } + all.map {
            val kind = it.kind.name.lowercase().replaceFirstChar(Char::uppercase)
            PickRow(it.id.toString(), it.title, if (it.videos > 0) "$kind | ${it.videos} videos found" else kind, it.id in chosen)
            }
        },
        canFinish = chosen.isNotEmpty(),
        onToggle = { id ->
            val picked = folders.firstOrNull { "folder ${it.id}" == id }?.chats ?: setOf(id.toLong())
            chosen = if (chosen.containsAll(picked)) chosen - picked else chosen + picked
        },
        onDone = {
            library.setSources(chosen)
            onClose(true)
        },
        onClose = { onClose(false) },
    )
}

/** Chooses titles: the ones to show when only picked titles are, or else the ones to hide. */
@Composable
fun TitlePicker(library: LibraryCore, onClose: () -> Unit) {
    val state by library.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val onlyPicked = library.settings[Key.ONLY_PICKED]
    val titles = remember(state.all) { state.all.sortedBy(Sort.NAME) }
    PickList(
        "Choose titles to show",
        if (onlyPicked) "Switch on the ones you want. Everything shows until you pick one." else "Switch off the ones you don't want to see",
        titles.map {
            val kind = if (it.isSeries) "Series | ${it.episodes.size} episodes" else if (it.other) "Long video" else "Movie"
            PickRow(it.key, it.name, if (it.year > 0) "$kind | ${it.year}" else kind, if (onlyPicked) it.picked && !it.hidden else !it.hidden)
        },
        canFinish = true,
        onToggle = { key ->
            scope.launch {
                library.edit(key) {
                    if (onlyPicked) { val on = it.picked && !it.hidden; it.copy(picked = !on, hidden = false) } else it.copy(hidden = !it.hidden)
                }
            }
        },
        onDone = onClose,
        onClose = onClose,
    )
}

/** Chooses the folder tabs above the chat list. */
@Composable
fun FolderPicker(folders: List<FolderTab>, settings: TeleplexSettings, onClose: () -> Unit) {
    val revision by settings.revision.collectAsState()
    val hidden = remember(revision) { settings.hiddenFolders }
    val shown = folders.count { it.key !in hidden }
    PickList(
        "Folders to show", if (shown == 0) "Keep at least one" else "$shown of ${folders.size} shown",
        folders.map { PickRow(it.key.toString(), it.title, "", it.key !in hidden) },
        canFinish = shown > 0,
        onToggle = { id -> id.toInt().let { settings.hiddenFolders = if (it in hidden) hidden - it else hidden + it } },
        onDone = onClose, onClose = onClose,
    )
}

/** Chooses the shows for Today's shows. They're added in the order they're switched on. */
@Composable
fun DailyPicker(library: LibraryCore, onClose: () -> Unit) {
    val state by library.state.collectAsStateWithLifecycle()
    val revision by library.settings.revision.collectAsState()
    val rows = remember(state.all, revision) {
        val order = library.daily.shows(state.all).map { it.title.key }
        library.visible(state.all).filter { it.isSeries }.sortedBy(Sort.NAME).map {
            val at = order.indexOf(it.key)
            PickRow(it.key, it.name, if (at >= 0) "Number ${at + 1}" else "${it.episodes.size} episodes", at >= 0)
        }
    }
    PickList(
        "Today's shows",
        if (rows.isEmpty()) "No series found yet" else "Switch them on in the order you watch them",
        rows,
        canFinish = true,
        onToggle = { key -> state.all.firstOrNull { it.key == key }?.let(library.daily::toggle) },
        onDone = onClose,
        onClose = onClose,
    )
}

@Composable
private fun PickList(
    title: String,
    detail: String,
    rows: List<PickRow>?,
    canFinish: Boolean,
    onToggle: (String) -> Unit,
    onDone: () -> Unit,
    onClose: () -> Unit,
) = FullScreen(onClose) {
    Row(Modifier.fillMaxSize().padding(horizontal = 56.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
        Column(Modifier.width(280.dp).padding(top = 48.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.headlineMedium)
            Text(detail, style = MaterialTheme.typography.bodyLarge, color = TvColors.TextQuiet)
            PillButton("Done", onDone, Modifier.padding(top = 8.dp), enabled = canFinish, color = TvColors.Garnet)
        }
        if (rows == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner() }
        } else {
            val first = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                delay(50)
                runCatching { first.requestFocus() }
            }
            LazyColumn(
                Modifier.weight(1f).focusRequester(first).focusRestorer(),
                contentPadding = PaddingValues(vertical = 40.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(rows, key = { it.id }) { row ->
                    LampSurface({ onToggle(row.id) }, Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(row.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(row.detail, style = MaterialTheme.typography.bodyMedium, color = quiet(), maxLines = 1)
                            }
                            SwitchMark(row.on)
                        }
                    }
                }
            }
        }
    }
}

/** Lets a phone or laptop connect while it's on screen. */
@Composable
fun PhoneSetup(hub: Hub, onClose: () -> Unit) = FullScreen(onClose) {
    val done by rememberUpdatedState(onClose)
    LaunchedEffect(Unit) { hub.done.collect { done() } }
    Pairing(
        hub, "Connect your phone or laptop",
        "Use it as a remote, or to pick titles and add covers. It needs the same Wi-Fi as this TV.",
        connected = "Connected. You can close this; the page keeps working while Teleplex is open.",
        note = "It's remembered, so you only do this once.",
        onClose = onClose,
    )
}

/** First run without Telegram keys. They're long and secret, so they're entered on another device, never with the remote. */
@Composable
fun KeySetup(hub: Hub, rejected: Boolean) = Pairing(
    hub, if (rejected) "Telegram didn't accept those keys" else "Continue on your phone, tablet or laptop",
    if (rejected) "Check the API ID and hash on the page and send them again."
    else "Teleplex needs your own Telegram API keys. They're free, and the page walks you through getting them. Use the same Wi-Fi as this TV.",
    connected = "Connected. Follow the steps on the other screen.",
    note = "The keys cross your home network unencrypted, so do this on Wi-Fi you trust.",
    onClose = null,
)

@Composable
private fun Pairing(hub: Hub, title: String, detail: String, connected: String, note: String, onClose: (() -> Unit)?) {
    val server by hub.pairing.collectAsStateWithLifecycle()
    val paired by hub.paired.collectAsStateWithLifecycle()
    val before = remember { hub.paired.value }
    val view = LocalView.current
    LifecycleResumeEffect(Unit) {
        hub.openPairing()
        view.keepScreenOn = true
        onPauseOrDispose {
            view.keepScreenOn = false
            hub.closePairing()
        }
    }
    val address by produceState<String?>(HubServer.address()) {
        while (true) {
            value = HubServer.address()
            delay(3_000)
        }
    }
    val close = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(50)
        runCatching { close.requestFocus() }
    }
    val open = server
    val site = if (open == null) null else address?.let { "http://$it:${open.port}" }
    Row(
        Modifier.fillMaxSize().padding(horizontal = 72.dp),
        horizontalArrangement = Arrangement.spacedBy(64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.headlineLarge)
            Text(detail, style = MaterialTheme.typography.bodyLarge, color = TvColors.TextQuiet)
            if (open == null || site == null) {
                Text(
                    "This TV isn't on a home network. Connect it to the same Wi-Fi as your phone.",
                    style = MaterialTheme.typography.bodyLarge, color = TvColors.Rose,
                )
            } else {
                Text("Scan the code, or type this address into a browser:", style = MaterialTheme.typography.bodyLarge)
                Text(site.removePrefix("http://"), style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Code", style = MaterialTheme.typography.bodyLarge, color = TvColors.TextQuiet)
                    Text(open.code, style = MaterialTheme.typography.headlineMedium.copy(letterSpacing = 4.sp))
                }
                Text(
                    if (paired > before) connected else note, Modifier.widthIn(max = 420.dp),
                    style = MaterialTheme.typography.bodyMedium, color = if (paired > before) TvColors.Text else TvColors.TextQuiet,
                )
            }
            if (onClose != null) PillButton("Close", onClose, Modifier.padding(top = 8.dp).focusRequester(close))
        }
        // The code sits after #, which browsers never send over the network.
        if (open != null && site != null) QrImage("$site/#${open.code}", 280.dp, Modifier.clip(RoundedCornerShape(20.dp)))
        else Art(R.drawable.art_phone, 280.dp)
    }
}
