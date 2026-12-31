package dev.teleplex.app.ui.settings

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.BuildConfig
import dev.teleplex.app.R
import dev.teleplex.app.library.piped
import dev.teleplex.app.player.TvPower
import dev.teleplex.app.telegram.AlertScope
import dev.teleplex.app.telegram.Telegram
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.telegram.TeleplexSettings.Key
import dev.teleplex.app.telegram.fullName
import dev.teleplex.app.ui.common.Avatar
import dev.teleplex.app.ui.common.LampSurface
import dev.teleplex.app.ui.common.PillButton
import dev.teleplex.app.ui.common.PinGate
import dev.teleplex.app.ui.common.TvIcon
import dev.teleplex.app.ui.common.arrive
import dev.teleplex.app.ui.common.quiet
import dev.teleplex.app.ui.common.rememberPinGate
import dev.teleplex.app.ui.media.formatSize
import dev.teleplex.app.ui.setup.DailyPicker
import dev.teleplex.app.ui.setup.LocalHub
import dev.teleplex.app.ui.setup.LocalPhoneSetup
import dev.teleplex.app.ui.setup.SourcePicker
import dev.teleplex.app.ui.setup.TitlePicker
import dev.teleplex.app.ui.stream.LocalLibrary
import dev.teleplex.app.ui.stream.label
import dev.teleplex.app.ui.theme.TvColors
import dev.teleplex.app.update.UpdateState
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi

private enum class Page(val title: String) {
    MODE("Mode"),
    PROFILES("Profiles"),
    CHATS("Chats"),
    LIBRARY("Library"),
    DAILY("Today's shows"),
    PLAYBACK("Playback"),
    DISPLAY("Display"),
    NOTIFICATIONS("Notifications"),
    STORAGE("Storage"),
    ACCOUNT("Account"),
    ABOUT("Updates and about"),
}

private val PlexPages = setOf(Page.PROFILES, Page.DAILY)
/** Plex mode shows no chats, so nothing about them is there to set either. */
private val TelePages = setOf(Page.CHATS, Page.NOTIFICATIONS)
private val OwnPages = setOf(Page.LIBRARY, Page.DAILY, Page.PLAYBACK, Page.DISPLAY)

/** Settings, behind the Plex mode PIN in profiles that ask for it. It locks again when the tab is left. */
@Composable
fun LockedSettings(settings: TeleplexSettings, content: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val gate = rememberPinGate()
    // Only what was true on the way in counts: switching the lock on inside shouldn't shut the page.
    val locked = remember { settings[Key.LOCK_SETTINGS] && settings.modeLock.isSet }
    if (open || !locked) return content()
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        TvIcon(R.drawable.ic_lock, 40.dp, TvColors.TextQuiet)
        Text("Settings are locked", style = MaterialTheme.typography.titleLarge)
        PillButton("Enter the PIN", { gate.pass(settings.modeLock, "PIN for Plex mode") { open = true } }, color = TvColors.Garnet)
    }
}

/** Pages on the left follow focus; their settings are on the right. */
@Composable
fun SettingsScreen(telegram: Telegram, onSignOut: () -> Unit, modifier: Modifier = Modifier) {
    var page by rememberSaveable { mutableStateOf(Page.MODE) }
    var inPage by remember { mutableStateOf(false) }
    val current = remember { FocusRequester() }
    val gate = rememberPinGate()
    val streams = telegram.settings.local[Key.STREAMING]
    BackHandler(enabled = inPage) { current.requestFocus() }

    Row(modifier.fillMaxSize()) {
        Column(
            Modifier.width(230.dp).fillMaxHeight().padding(start = 12.dp, end = 12.dp, top = 28.dp).focusRestorer(current).focusGroup(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text("Settings", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 14.dp, bottom = 12.dp))
            Page.entries.filter { it !in if (streams) TelePages else PlexPages }.forEach { entry ->
                LampSurface(
                    { page = entry },
                    Modifier.fillMaxWidth()
                        .then(if (entry == page) Modifier.focusRequester(current) else Modifier)
                        .onFocusChanged { if (it.isFocused) page = entry },
                    color = if (entry == page) TvColors.Haze else androidx.compose.ui.graphics.Color.Transparent,
                ) {
                    Text(entry.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp))
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            // Stays in view while the sliders below it move.
            if (page == Page.CHATS) Column(Modifier.padding(top = 28.dp)) { ChatPreview(telegram.settings.local) }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(TvColors.Panel)
                    .onFocusChanged { inPage = it.hasFocus }
                    .verticalScroll(rememberScrollState())
                    .arrive(page, y = 12.dp, millis = 200)
                    .padding(start = 24.dp, end = 40.dp, top = 28.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val local = telegram.settings.local
                val revision by local.revision.collectAsState()
                // Says whose settings these are, where that makes a difference.
                val whose = remember(revision, page) { local.profile.label.takeIf { page in OwnPages && local[Key.STREAMING] && local.profiles.size > 1 } }
                Text(piped(page.title, whose), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 16.dp, bottom = 10.dp))
                val streaming = local[Key.STREAMING]
                when (page) {
                    Page.MODE -> ModePage(local, gate)
                    Page.PROFILES -> ProfilesPage(local, gate)
                    Page.CHATS -> ChatsPage(telegram)
                    Page.LIBRARY -> LibraryPage(local, gate)
                    Page.DAILY -> DailyPage(local)
                    Page.PLAYBACK -> {
                        Toggle(local, Key.RESUME_PLAYBACK, "Resume where you stopped", "Longer videos and audio pick up from the last position")
                        if (streaming) Toggle(local, Key.AUTO_NEXT, "Play the next episode", "Starts by itself when an episode ends")
                        Toggle(local, Key.EVEN_SOUND, "Even out the volume", "Quiet videos get louder and sudden loud parts softer. Not for sound sent on to a receiver")
                        TurnTvOff()
                        if (!streaming) Toggle(local, Key.AUTOPLAY_VIDEOS, "Play videos right away", "Skip the details screen when you open a video")
                    }
                    Page.DISPLAY -> {
                        Toggle(local, Key.LARGE_TEXT, "Larger text", if (streaming) "Easier to read from across the room" else "Menus and lists. Chats have their own text size under Chats")
                        if (streaming) {
                            Toggle(local, Key.SHARP_STILLS, "Sharp card pictures", "Taken from the videos, a few MB for each new one. Off uses Telegram's small ones")
                            if (Build.VERSION.SDK_INT >= 26) Toggle(local, Key.HOME_ROW, "Episodes on the TV's home screen", "Today's shows, in your order. On Google TV the row is called Teleplex, near the bottom")
                            Toggle(local, Key.FIT_COVERS, "Fit whole covers", "In the Series and Movies tabs. Off fills the poster and crops the edges")
                            Heading("Rows on Home")
                            Toggle(local, Key.ROW_TODAY, "Today's shows", "")
                            Toggle(local, Key.ROW_CONTINUE, "Continue watching", "")
                            Toggle(local, Key.ROW_LATEST, "Latest", "")
                            Heading("Tabs in the sidebar")
                            Toggle(local, Key.TAB_SERIES, "Series", "")
                            Toggle(local, Key.TAB_MOVIES, "Movies", "Also other long videos")
                            Toggle(local, Key.TAB_FOLDERS, "Folders", "Your Telegram folders")
                            Toggle(local, Key.TAB_DOWNLOADS, "Downloads", "")
                        }
                        if (!streaming) Toggle(local, Key.SHARP_PREVIEWS, "Sharper previews", "Uses more data and storage in Media")
                        if (!streaming) Toggle(local, Key.START_ON_MEDIA, "Start on Media", "Open the app on Media instead of Chats")
                    }
                    Page.NOTIFICATIONS -> Notifications(telegram)
                    Page.STORAGE -> Storage(telegram)
                    Page.ACCOUNT -> Account(telegram, onSignOut)
                    Page.ABOUT -> About(local)
                }
        }
        }
    }
}

@Composable
internal fun SettingRow(
    title: String,
    detail: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    trailing: @Composable () -> Unit = {},
) {
    LampSurface(onClick, modifier.fillMaxWidth(), enabled = enabled) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = quiet())
            }
            Spacer(Modifier.width(16.dp))
            trailing()
        }
    }
}

/** On/off mark that stays readable on both the dark and the lit background. */
@Composable
fun SwitchMark(on: Boolean) {
    val shift by animateDpAsState(if (on) 18.dp else 0.dp, label = "switch")
    Box(
        Modifier.size(42.dp, 24.dp)
            .background(if (on) TvColors.Garnet else LocalContentColor.current.copy(alpha = 0.25f), CircleShape)
            .padding(3.dp),
    ) {
        Box(Modifier.offset(x = shift).size(18.dp).background(TvColors.Lamp, CircleShape))
    }
}

@Composable
internal fun Toggle(settings: TeleplexSettings, key: Key, title: String, detail: String) {
    val revision by settings.revision.collectAsState()
    val on = remember(revision) { settings[key] }
    SettingRow(title, detail, { settings[key] = !on }) { SwitchMark(on) }
}

/** Android asks, so what counts is Android's answer and not a setting of ours. */
@Composable
private fun TurnTvOff() {
    val context = LocalContext.current
    var on by remember { mutableStateOf(TvPower.allowed(context)) }
    var missing by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        on = TvPower.allowed(context)
        onPauseOrDispose { }
    }
    SettingRow(
        "Let Teleplex turn the TV off",
        when {
            missing -> "This TV doesn't allow it. The video stops, and the TV goes off by its own idle time"
            on -> "Turn this off before you uninstall Teleplex, or Android won't let you"
            else -> "For the sleep timer and the phone remote. Android asks you to allow it"
        },
        {
            if (on) {
                TvPower.forbid(context)
                on = false
            } else {
                missing = !TvPower.ask(context)
            }
        },
    ) { SwitchMark(on) }
}

@Composable
private fun LibraryPage(local: TeleplexSettings, gate: PinGate) {
    val library = LocalLibrary.current
    val state by library.state.collectAsState()
    val work = rememberCoroutineScope()
    var pickingChats by remember { mutableStateOf(false) }
    var pickingTitles by remember { mutableStateOf(false) }
    val hub = LocalHub.current
    val remote = local[Key.PHONE_REMOTE]
    SettingRow("Phone and laptop", if (remote) "Connect another one" else "Use one as a remote, or to pick titles and add covers", LocalPhoneSetup.current)
    if (remote) SettingRow("Disconnect all phones", "They'll need a new code to connect again", { hub.setRemote(false) })
    if (local[Key.STREAMING]) {
        val sources = state.sources
        SettingRow(
            "Where to look",
            if (sources == null) "Your whole account. Open to choose chats instead."
            else if (sources.size == 1) "1 chat" else "${sources.size} chats",
            { gate.pass(local.modeLock, "PIN for Plex mode") { pickingChats = true } },
        )
        if (sources != null) SettingRow("Look in my whole account", "Every chat, group and channel", { library.setSources(null) })
        Toggle(local, Key.RECENT_ONLY, "Ignore files older than 15 days", "Downloads and half-watched titles stay")
        val wide = local[Key.WIDE_POSTERS]
        SettingRow("Poster shape", if (wide) "Horizontal in the Series and Movies tabs" else "Vertical in the Series and Movies tabs", { local[Key.WIDE_POSTERS] = !wide })
        Toggle(local, Key.ONLY_PICKED, "Only show titles I pick", "Everything shows until you pick the first one")
        if (library.visible(state.all).size < state.all.size) {
            SettingRow("Show every title", "Brings back hidden and unpicked ones", { work.launch { library.showAll() } })
        }
        SettingRow("Choose titles to show", "${library.visible(state.all).size} of ${state.all.size} shown", { pickingTitles = true })
        SettingRow(
            "Look for new titles",
            when {
                state.scanning -> "Looking now. ${state.all.size} titles so far."
                state.problem != null -> state.problem.orEmpty()
                else -> "New videos are added on their own; this checks everything again"
            },
            { if (!state.scanning) library.rescan() },
        )
    }
    if (pickingChats) SourcePicker(library) { pickingChats = false }
    if (pickingTitles) TitlePicker(library) { pickingTitles = false }
}

private val Leads = listOf(0, 5, 10, 20)

@Composable
private fun DailyPage(local: TeleplexSettings) {
    val library = LocalLibrary.current
    val state by library.state.collectAsState()
    val revision by local.revision.collectAsState()
    var picking by remember { mutableStateOf(false) }
    val shows = remember(state.all, revision) { library.daily.shows(state.all).map { it.title } }
    SettingRow("Choose shows", if (shows.isEmpty()) "They appear at the top of Home, newest episode ready to play" else "${shows.size} chosen", { picking = true })
    MovableRows(shows, { it.key }, { index, show -> "${index + 1}. ${show.name}" }, library.daily::set)
    Toggle(local, Key.DAILY_DOWNLOAD, "Download new episodes", "Off plays them straight from Telegram. On keeps the next show's newest episode on this TV")
    if (local[Key.DAILY_DOWNLOAD]) {
        val lead = local.dailyLead
        SettingRow(
            "Get the next show",
            if (lead == 0) "As soon as the current one starts" else "$lead minutes before the current one ends",
            { local.dailyLead = Leads[(Leads.indexOf(lead) + 1) % Leads.size] },
        )
        Toggle(local, Key.DAILY_DELETE, "Delete after watching", "Only episodes this list downloaded. Unwatched ones go when a newer episode arrives")
    }
    Toggle(local, Key.AUTO_NEXT, "Play the next show", "Starts by itself when an episode ends")
    if (picking) DailyPicker(library) { picking = false }
}

@Composable
private fun Notifications(telegram: Telegram) {
    Toggle(telegram.settings.local, Key.IN_APP_ALERTS, "Show new messages", "A banner appears while you're using the app")
    Text(
        "These apply to your whole Telegram account",
        style = MaterialTheme.typography.bodyMedium,
        color = TvColors.TextQuiet,
        modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 2.dp),
    )
    ScopeToggle(telegram, AlertScope.PRIVATE, "Private chats")
    ScopeToggle(telegram, AlertScope.GROUPS, "Groups")
    ScopeToggle(telegram, AlertScope.CHANNELS, "Channels")
}

@Composable
private fun ScopeToggle(telegram: Telegram, scope: AlertScope, title: String) {
    val work = rememberCoroutineScope()
    var on by remember { mutableStateOf<Boolean?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(scope) { on = telegram.settings.scopeEnabled(scope) }
    val value = on
    SettingRow(
        title,
        if (failed) "Couldn't change this. Check your connection." else "",
        {
            if (value != null) work.launch {
                on = !value
                failed = !telegram.settings.setScopeEnabled(scope, !value)
                if (failed) on = value
            }
        },
    ) { if (value != null) SwitchMark(value) }
}

@Composable
private fun Storage(telegram: Telegram) {
    val work = rememberCoroutineScope()
    var used by remember { mutableStateOf<Long?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { used = telegram.settings.cacheSize() }
    SettingRow(
        "Clear downloaded files",
        when {
            busy -> "Clearing…"
            status.isNotEmpty() -> status
            else -> used?.let { "${formatSize(it).ifEmpty { "Nothing" }} stored. Files download again when you open them." }.orEmpty()
        },
        {
            if (!busy) work.launch {
                busy = true
                val before = used ?: 0
                val done = telegram.settings.clearCache()
                used = telegram.settings.cacheSize()
                val freed = before - (used ?: before)
                status = when {
                    !done -> "Couldn't clear files. Try again."
                    freed > 0 -> "Freed ${formatSize(freed)}"
                    else -> "Nothing to clear"
                }
                busy = false
            }
        },
    )
    Toggle(telegram.settings.local, Key.CLEAR_CACHE_ON_EXIT, "Clear files when you leave", "Files saved to Downloads are kept")
}

@Composable
private fun Account(telegram: Telegram, onSignOut: () -> Unit) {
    val me by produceState<TdApi.User?>(null) { value = telegram.client.callOrNull(TdApi.GetMe()) }
    var confirming by remember { mutableStateOf(false) }
    me?.let { user ->
        Row(
            Modifier.padding(start = 16.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(user.fullName(), user.id, user.profilePhoto?.small?.id ?: 0, null, 56.dp)
            Column {
                Text(user.fullName(), style = MaterialTheme.typography.titleMedium)
                user.usernames?.editableUsername?.takeIf { it.isNotEmpty() }?.let {
                    Text("@$it", style = MaterialTheme.typography.bodyMedium, color = TvColors.TextQuiet)
                }
            }
        }
    }
    SettingRow("Sign out", "Removes this account and its files from the TV", { confirming = true })
    if (confirming) {
        Dialog({ confirming = false }) {
            val stay = remember { FocusRequester() }
            LaunchedEffect(Unit) { stay.requestFocus() }
            Column(
                Modifier.widthIn(max = 420.dp).background(TvColors.Haze, RoundedCornerShape(20.dp)).padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Sign out of this TV?", style = MaterialTheme.typography.titleLarge)
                Text("Your chats stay on Telegram. You'll need your phone to sign in again.", style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton("Stay signed in", { confirming = false }, Modifier.focusRequester(stay), color = TvColors.Dusk)
                    PillButton("Sign out", { confirming = false; onSignOut() }, color = TvColors.Dusk)
                }
            }
        }
    }
}

@Composable
private fun About(local: TeleplexSettings) {
    val updater = LocalHub.current.updater
    val update by updater.state.collectAsState()
    val version = update.release?.version
    SettingRow(
        when (update.step) {
            UpdateState.Step.AVAILABLE, UpdateState.Step.READY -> "Update to $version"
            UpdateState.Step.DOWNLOADING -> "Downloading $version"
            UpdateState.Step.INSTALLING -> "Installing $version"
            else -> "Check for updates"
        },
        update.problem ?: when (update.step) {
            UpdateState.Step.CHECKING -> "Checking"
            UpdateState.Step.DOWNLOADING -> "${(update.progress * 100).toInt()}%"
            UpdateState.Step.INSTALLING -> "Teleplex closes when it's done. Open it again afterwards."
            UpdateState.Step.AVAILABLE, UpdateState.Step.READY -> update.release?.notes.orEmpty().ifEmpty { "Takes about a minute" }
            UpdateState.Step.NONE -> if (update.checked) "You have the latest version" else "From the app's GitHub page"
        },
        { if (update.step == UpdateState.Step.NONE) updater.check() else updater.install() },
    )
    Toggle(local, Key.AUTO_UPDATE, "Update by itself", "Downloads when nothing is playing, and installs after you leave the app when Android allows it. When off, it only tells you")
    Spacer(Modifier.height(14.dp))
    Column(Modifier.padding(start = 16.dp).widthIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Teleplex ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium)
        Text(
            "An unofficial Telegram client for Android TV. No ads, no analytics. It talks only to Telegram, and to GitHub for updates.",
            style = MaterialTheme.typography.bodyLarge,
        )
        Text("Built with TDLib, Telegram's open-source client library.", style = MaterialTheme.typography.bodyMedium, color = TvColors.TextQuiet)
    }
}
