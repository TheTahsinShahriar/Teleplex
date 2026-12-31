package dev.teleplex.app.ui.stream

import dev.teleplex.app.ui.common.enterAt
import android.content.Intent
import android.os.SystemClock
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key as RemoteKey
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.R
import dev.teleplex.app.hub.RemoteLink
import dev.teleplex.app.library.Folder
import dev.teleplex.app.library.LibraryState
import dev.teleplex.app.library.Sort
import dev.teleplex.app.library.Title
import dev.teleplex.app.library.after
import dev.teleplex.app.library.sortedBy
import dev.teleplex.app.library.titleKey
import dev.teleplex.app.player.Media
import dev.teleplex.app.player.NextUp
import dev.teleplex.app.player.PlayerScreen
import dev.teleplex.app.player.SleepTimer
import dev.teleplex.app.player.TvPower
import dev.teleplex.app.player.Version
import dev.teleplex.app.player.Video
import dev.teleplex.app.player.playerVersions
import dev.teleplex.app.telegram.StreamProfile
import dev.teleplex.app.telegram.Telegram
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.telegram.TeleplexSettings.Key
import dev.teleplex.app.ui.RailItem
import dev.teleplex.app.ui.Sidebar
import dev.teleplex.app.ui.common.Art
import dev.teleplex.app.ui.common.LampSurface
import dev.teleplex.app.ui.common.PillButton
import dev.teleplex.app.ui.common.Spinner
import dev.teleplex.app.ui.common.Tab
import dev.teleplex.app.ui.common.TvIcon
import dev.teleplex.app.ui.common.TvTextField
import dev.teleplex.app.ui.common.arrive
import dev.teleplex.app.ui.profile
import dev.teleplex.app.ui.rememberSidebar
import dev.teleplex.app.ui.settings.LockedSettings
import dev.teleplex.app.ui.settings.SettingsScreen
import dev.teleplex.app.ui.sidebarContent
import dev.teleplex.app.ui.theme.TvColors
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class StreamTab(override val label: String, @param:DrawableRes override val icon: Int) : RailItem {
    HOME("Home", R.drawable.ic_home),
    SERIES("Series", R.drawable.ic_series),
    MOVIES("Movies", R.drawable.ic_movie),
    FOLDERS("Folders", R.drawable.ic_folder),
    DOWNLOADS("Downloads", R.drawable.ic_download),
    SEARCH("Search", R.drawable.ic_search),
    SETTINGS("Settings", R.drawable.ic_settings),
    ;

    fun shown(settings: TeleplexSettings, folders: Boolean): Boolean = when (this) {
        HOME, SEARCH, SETTINGS -> true
        SERIES -> settings[Key.TAB_SERIES]
        MOVIES -> settings[Key.TAB_MOVIES]
        FOLDERS -> settings[Key.TAB_FOLDERS] && folders
        DOWNLOADS -> settings[Key.TAB_DOWNLOADS]
    }
}

private data class Playing(val title: Title, val what: Playable, val fromStart: Boolean, val daily: Boolean = false)

/** Streaming mode: the account as a film and series library, with chats out of sight. */
@Composable
fun StreamHome(telegram: Telegram, online: Boolean, start: StreamTab, onSignOut: () -> Unit) {
    val library = LocalLibrary.current
    val settings = library.settings
    val state by library.state.collectAsStateWithLifecycle()
    val revision by settings.revision.collectAsState()
    val titles = remember(state.all, revision) { library.visible(state.all) }
    val folders by library.folders.collectAsStateWithLifecycle()
    val saved by library.downloads.all.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var tab by rememberSaveable { mutableStateOf(start) }
    var openKey by rememberSaveable { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf<Playing?>(null) }
    var returnTo by remember { mutableStateOf<FocusRequester?>(null) }
    val rail = remember { FocusRequester() }
    val content = remember { FocusRequester() }
    val open = titles.firstOrNull { it.key == openKey }

    val current by rememberUpdatedState(titles)
    // Starts on the posters, or in the sidebar when there are none yet.
    LaunchedEffect(Unit) {
        withTimeoutOrNull(4_000) { snapshotFlow { current.isNotEmpty() }.first { it } }
        withFrameNanos { }
        if (!runCatching { content.requestFocus() }.getOrDefault(false)) runCatching { rail.requestFocus() }
    }
    var wasOpen by remember { mutableStateOf(false) }
    val today = remember(state.all, revision, saved) { library.daily.shows(state.all) }
    val sidebar = rememberSidebar()
    var spotlight by remember { mutableStateOf<HomeCard?>(null) }
    // After picking a tab the remote goes straight into it.
    var entered by remember { mutableIntStateOf(0) }
    LaunchedEffect(entered) {
        if (entered == 0) return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        runCatching { content.requestFocus() }
    }
    // Holding OK is easy to miss, so it's pointed out the first few times.
    var hint by remember { mutableStateOf(false) }
    LaunchedEffect(titles.isNotEmpty()) {
        if (titles.isEmpty() || settings.holdHints >= HOLD_HINTS) return@LaunchedEffect
        settings.holdHints++
        delay(1_500)
        hint = true
        delay(9_000)
        hint = false
    }
    /** The next episode, held back until someone says they're still there. */
    var asking by remember { mutableStateOf<Playing?>(null) }
    var lastPress by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(playing == null) { if (playing == null) SleepTimer.clear() else lastPress = SystemClock.elapsedRealtime() }
    /** OK is still down when holding it opens a page, and letting go mustn't press what's there. */
    var holding by remember { mutableStateOf(false) }
    val covered = open != null || playing != null
    LaunchedEffect(covered) {
        if (covered) {
            wasOpen = true
        } else if (wasOpen) {
            wasOpen = false
            openKey = null
            val target = returnTo
            returnTo = null
            withFrameNanos { }
            if (!runCatching { target?.requestFocus() }.getOrNull().let { it == true } &&
                !runCatching { content.requestFocus() }.getOrDefault(false)
            ) runCatching { rail.requestFocus() }
        }
    }
    LaunchedEffect(Unit) {
        RemoteLink.nowPlaying.collect { now ->
            library.daily.left.value = now?.takeIf { it.durationMs > 0 }?.let { it.durationMs - it.positionMs }
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) {
        RemoteLink.commands.collect { command ->
            when (command) {
                is RemoteLink.Command.Play -> current.firstOrNull { it.key == command.titleKey }?.let {
                    openKey = null
                    playing = Playing(it, it.next(settings), false)
                }
                RemoteLink.Command.Home -> {
                    asking = null
                    playing = null
                    openKey = null
                    tab = StreamTab.HOME
                    entered++
                }
                is RemoteLink.Command.Search -> {
                    playing = null
                    openKey = null
                    query = command.text
                    tab = StreamTab.SEARCH
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        RemoteLink.open.filterNotNull().collectLatest { key ->
            // It waits for that profile to open.
            if (settings.homeProfile.id != settings.profile.id) return@collectLatest
            val title = withTimeoutOrNull(30_000) { snapshotFlow { current.firstOrNull { title -> title.allFiles.any { it.key == key } } }.filterNotNull().first() }
            if (title != null) {
                val file = title.allFiles.first { it.key == key }
                val episode = title.episodes.firstOrNull { file in it.files }
                asking = null
                openKey = null
                playing = Playing(title, if (episode != null) title.playable(episode, file) else title.playable(file), false, daily = library.daily.has(title))
            }
            RemoteLink.open.value = null
        }
    }
    val more = { title: Title, from: FocusRequester ->
        returnTo = from
        openKey = title.key
        holding = true
        hint = false
        settings.holdHints = HOLD_HINTS
    }
    val play = { title: Title, from: FocusRequester ->
        returnTo = from
        playing = Playing(title, title.next(settings), false)
    }
    val context = LocalContext.current
    val listen = remember { Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM) }
    val canListen = remember { listen.resolveActivity(context.packageManager) != null }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let {
            query = it
            tab = StreamTab.SEARCH
            entered++
        }
    }

    Box(Modifier.fillMaxSize().background(TvColors.Night)) {
        if (tab == StreamTab.HOME) Spotlight(spotlight.takeIf { titles.isNotEmpty() }, state.scanning, settings, sidebar)
        Row(Modifier.fillMaxSize()) {
            // A tab that was just switched off stays until it's left.
            val tabs = remember(revision, folders, tab) { StreamTab.entries.filter { it.shown(settings, folders.isNotEmpty()) || it == tab } }
            Sidebar(sidebar, tabs, tab, online, profile(telegram), rail, content,
                watching = remember(revision) { settings.profile.takeIf { settings.profiles.size > 1 || it != StreamProfile.Main } },
                onSwitch = { settings.door.value = TeleplexSettings.Door.CHOOSING },
            ) { to, enter ->
                tab = to
                if (enter) entered++
            }
            Box(Modifier.weight(1f).fillMaxHeight().sidebarContent(sidebar, content)) {
                // Back opens the sidebar; from there it leaves the app.
                BackHandler(enabled = !sidebar.open) { runCatching { rail.requestFocus() } }
                Box(Modifier.fillMaxSize().arrive(tab, y = 18.dp)) { when (tab) {
                    StreamTab.HOME -> HomeRows(
                        titles, today, state, settings, revision, library::rescan,
                        onFocus = { spotlight = it },
                        onPlay = { card, from ->
                            returnTo = from
                            playing = Playing(card.title, card.what, false, card.daily)
                        },
                        onMore = more,
                    )
                    StreamTab.FOLDERS -> Folders(titles, folders, state, play, more)
                    StreamTab.MOVIES -> Grid(titles.filter { !it.isSeries }, state, "No movies found yet.", play, more)
                    StreamTab.SERIES -> Grid(titles.filter { it.isSeries }, state, "No series found yet.", play, more)
                    StreamTab.DOWNLOADS -> DownloadsTab(titles, library.downloads, settings) { title, what -> playing = Playing(title, what, false) }
                    StreamTab.SEARCH -> Search(titles, query, { query = it }, if (canListen) ({ runCatching { voice.launch(listen) } }) else null, play, more)
                    StreamTab.SETTINGS -> LockedSettings(settings) { SettingsScreen(telegram, onSignOut) }
                } }
            }
        }

        AnimatedVisibility(
            hint && !covered && tab != StreamTab.SETTINGS, Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp), enter = fadeIn(), exit = fadeOut(),
        ) {
            Text(
                "Hold OK for episodes, downloads and more",
                Modifier.background(TvColors.Haze, RoundedCornerShape(50)).padding(horizontal = 20.dp, vertical = 10.dp),
                style = MaterialTheme.typography.labelLarge,
            )
        }

        asking?.let { next ->
            StillWatching(next) { answer ->
                asking = null
                lastPress = SystemClock.elapsedRealtime()
                if (answer == true) playing = next
                if (answer == null) TvPower.off(context)
            }
        }

        if (open != null || playing != null) {
            Box(
                Modifier.fillMaxSize()
                    .onPreviewKeyEvent { event ->
                        lastPress = SystemClock.elapsedRealtime()
                        if (!holding || event.key !in PressKeys) return@onPreviewKeyEvent false
                        val again = event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0
                        if (again || event.type == KeyEventType.KeyUp) holding = false
                        !again
                    }
                    .focusProperties { onExit = { cancelFocusChange() } }.focusGroup(),
            ) {
                val now = playing
                if (now == null && open != null) {
                    BackHandler { openKey = null }
                    TitlePage(
                        open, settings,
                        onPlay = { what, fromStart -> playing = Playing(open, what, fromStart) },
                        onHide = {
                            openKey = null
                            scope.launch { library.edit(open.key) { it.copy(hidden = true) } }
                        },
                    )
                } else if (now != null) {
                    BackHandler { playing = null }
                    // The player lists and steps through every episode, also the ones Home leaves out for being old.
                    val whole by produceState(now.title, now.title.key) {
                        if (now.title.isSeries) {
                            value = library.whole(now.title)
                            library.findOlder(now.title)
                            value = library.whole(now.title)
                        }
                    }
                    androidx.compose.runtime.key(now.what.file.key) {
                        val next = remember(titles, whole) {
                            if (now.daily) library.daily.shows().after(now.what.file.key)?.let { Playing(it.title, it.title.playable(it.episode, it.file), false, daily = true) }
                            else now.what.episode?.let { whole.after(it) }?.let { Playing(whole, it, false) }
                        }
                        val previous = now.what.episode?.let { whole.before(it) }?.let { Playing(whole, it, false) }
                        Player(
                            now, telegram, next, settings[Key.AUTO_NEXT],
                            onNext = { playing = next },
                            onPrevious = previous?.let { { playing = it } },
                            onFinished = {
                                val stop = SleepTimer.stopsHere()
                                val following = next.takeIf { settings[Key.AUTO_NEXT] && !stop }
                                val alone = SystemClock.elapsedRealtime() - lastPress > ALONE_MS
                                if (following != null && alone && settings[Key.ASK_WATCHING]) asking = following
                                playing = following.takeIf { asking == null }
                                if (stop) TvPower.off(context)
                            },
                            onExit = { playing = null },
                            episodes = if (!whole.isSeries) null else { open, close ->
                                EpisodePanel(whole, now.what.episode, settings, open, close) { playing = Playing(whole, whole.playable(it), false) }
                            },
                        )
                    }
                }
            }
        }
    }
}

private const val HOLD_HINTS = 4
/** Three hours without a press. */
private const val ALONE_MS = 3 * 3600_000L

private const val ANSWER_MS = 2 * 60_000L

/** Episodes would otherwise play all night to an empty room. Null means nobody answered. */
@Composable
private fun StillWatching(next: Playing, onAnswer: (Boolean?) -> Unit) = Dialog({ onAnswer(false) }) {
    val yes = remember { FocusRequester() }
    val turnsOff = TvPower.allowed(LocalContext.current)
    LaunchedEffect(Unit) {
        yes.requestFocus()
        delay(ANSWER_MS)
        onAnswer(null)
    }
    Column(
        Modifier.widthIn(max = 460.dp).arrive(scale = 0.94f).background(TvColors.Haze, RoundedCornerShape(20.dp)).padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Still watching?", style = MaterialTheme.typography.titleLarge)
        Text("Next is ${next.title.name}, ${(next.what.episode?.let(next.title::placeOf) ?: next.what.detail).replaceFirstChar(Char::lowercase)}.", style = MaterialTheme.typography.bodyLarge)
        Text(
            if (turnsOff) "The TV goes off if nobody answers in 2 minutes." else "It stops here if nobody answers in 2 minutes.",
            style = MaterialTheme.typography.bodyMedium, color = TvColors.TextQuiet,
        )
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("Keep watching", { onAnswer(true) }, Modifier.focusRequester(yes), color = TvColors.Garnet)
            PillButton("Stop", { onAnswer(false) }, color = TvColors.Dusk)
        }
    }
}
private val PressKeys = setOf(RemoteKey.DirectionCenter, RemoteKey.Enter, RemoteKey.NumPadEnter)

/** Gathers every copy of what's playing, then hands over to the player. */
@Composable
private fun Player(
    now: Playing,
    telegram: Telegram,
    next: Playing?,
    autoNext: Boolean,
    onNext: () -> Unit,
    onPrevious: (() -> Unit)?,
    onFinished: () -> Unit,
    onExit: () -> Unit,
    episodes: (@Composable (Boolean, () -> Unit) -> Unit)?,
) {
    val library = LocalLibrary.current
    val what = now.what
    DisposableEffect(Unit) {
        library.downloads.playing.value = what.file.key
        onDispose { library.downloads.playing.value = null }
    }
    // Null while looking, then a result that may hold nothing.
    val found by produceState<Result<Video?>?>(null) {
        val copies = (listOf(what.file) + what.copies).distinctBy { it.key }.take(12)
        val versions = coroutineScope {
            copies.map { file ->
                async {
                    val local = library.localFile(file.key)
                    if (local != null) listOf(Version(file.quality.ifEmpty { "Original" }, "On this TV", Media.Local(local)))
                    else library.resolve(file.chatId, file.messageId)?.playerVersions(file.quality, file.details).orEmpty()
                }
            }.awaitAll()
        }
        val sent = versions.mapNotNull { it.firstOrNull() }
        // Telegram's smaller versions fill in the sizes nobody sent.
        val smaller = versions.flatMap { it.drop(1) }.distinctBy { it.label }.filter { version -> sent.none { it.label == version.label } }
        val all = (sent + smaller).sortedByDescending { if (it.label == "4K") 2160 else it.label.removeSuffix("p").toIntOrNull() ?: 0 }
        value = Result.success(
            if (all.isEmpty()) null
            else Video(what.name, what.detail, all, all.indexOf(versions.first().firstOrNull()).coerceAtLeast(0), what.same.map { it.key }, what.file.durationSec),
        )
    }
    val result = found
    val video = result?.getOrNull()
    if (video != null) {
        PlayerScreen(
            video, now.fromStart, telegram, onFinished, onExit, onPrevious,
            next?.let { NextUp(it.what.name, it.what.detail, autoNext) }, onNext,
            keep = { what.copies.any { library.downloads.all.value[it.key]?.pending == true } },
            episodes = episodes,
        )
        return
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        if (result == null) {
            Spinner(size = 56.dp)
        } else {
            val back = remember { FocusRequester() }
            LaunchedEffect(Unit) { back.requestFocus() }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("This video isn't available. It may have been deleted from the chat.", style = MaterialTheme.typography.titleMedium)
                PillButton("Go back", onExit, Modifier.focusRequester(back))
            }
        }
    }
}

@Composable
internal fun Empty(state: LibraryState, recentOnly: Boolean, onRescan: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 460.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Art(if (state.scanning) R.drawable.art_sources else R.drawable.art_empty, 220.dp)
            if (state.scanning) {
                Spinner()
                Text("Looking through your chats for movies and series", style = MaterialTheme.typography.titleMedium)
            } else {
                Text(
                    state.problem ?: if (state.all.isEmpty() && recentOnly) "No movies or series from the last 15 days. To see older ones, go to Settings, Library and turn off the 15-day limit."
                    else if (state.all.isEmpty()) "No movies or series found. Add more chats in Settings, under Library."
                    else "Every title is hidden or not picked. Change that in Settings, under Library.",
                    style = MaterialTheme.typography.titleMedium,
                )
                PillButton("Look again", onRescan)
            }
        }
    }
}

@Composable
private fun Grid(titles: List<Title>, state: LibraryState, empty: String, onOpen: (Title, FocusRequester) -> Unit, onMore: (Title, FocusRequester) -> Unit) {
    var sort by rememberSaveable { mutableStateOf(Sort.ADDED) }
    val sorted = remember(titles, sort) { titles.sortedBy(sort) }
    val chosen = remember { FocusRequester() }
    Column(Modifier.fillMaxSize()) {
        LazyRow(
            Modifier.padding(start = 22.dp, top = 28.dp, bottom = 8.dp).enterAt(chosen),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(Sort.entries) { Tab(it.label, it == sort, chosen) { sort = it } }
        }
        if (sorted.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (state.scanning) Spinner() else Text(empty, style = MaterialTheme.typography.titleMedium)
            }
        } else {
            PosterGrid(sorted, onOpen, onMore)
        }
    }
}

/** One Telegram folder at a time. */
@Composable
private fun Folders(titles: List<Title>, folders: List<Folder>, state: LibraryState, onOpen: (Title, FocusRequester) -> Unit, onMore: (Title, FocusRequester) -> Unit) {
    var id by rememberSaveable { mutableIntStateOf(folders.firstOrNull()?.id ?: 0) }
    val folder = folders.firstOrNull { it.id == id } ?: folders.firstOrNull() ?: return
    val shown = remember(titles, folder) { titles.inside(folder) }
    val chosen = remember { FocusRequester() }
    Column(Modifier.fillMaxSize()) {
        LazyRow(
            Modifier.padding(top = 28.dp, bottom = 8.dp).enterAt(chosen),
            contentPadding = PaddingValues(start = 22.dp, end = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(folders, key = { it.id }) { Tab(it.name, it.id == folder.id, chosen) { id = it.id } }
        }
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (state.scanning) Spinner() else Text("Nothing to watch in ${folder.name} yet.", style = MaterialTheme.typography.titleMedium)
            }
        } else {
            androidx.compose.runtime.key(folder.id) { PosterGrid(shown, onOpen, onMore) }
        }
    }
}

@Composable
private fun PosterGrid(titles: List<Title>, onOpen: (Title, FocusRequester) -> Unit, onMore: (Title, FocusRequester) -> Unit) {
    LazyVerticalGrid(
        GridCells.Fixed(if (LocalLibrary.current.settings[Key.WIDE_POSTERS]) 3 else 5),
        Modifier.fillMaxSize().focusRestorer(),
        contentPadding = PaddingValues(start = 22.dp, end = 40.dp, top = 8.dp, bottom = 36.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(titles, key = { it.key }) { PosterCard(it, onOpen, onHold = onMore) }
    }
}

@Composable
private fun Search(titles: List<Title>, query: String, onQuery: (String) -> Unit, onSpeak: (() -> Unit)?, onOpen: (Title, FocusRequester) -> Unit, onMore: (Title, FocusRequester) -> Unit) {
    val found = remember(titles, query) {
        val wanted = titleKey(query)
        if (wanted.isEmpty()) titles.sortedBy(Sort.NAME) else titles.filter { wanted in titleKey(it.name) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.padding(start = 24.dp, top = 28.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            TvTextField(query, onQuery, "Search movies and series", Modifier.width(380.dp), icon = R.drawable.ic_search)
            if (onSpeak != null) {
                LampSurface(onSpeak, Modifier.size(46.dp), CircleShape, TvColors.Haze) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { TvIcon(R.drawable.ic_mic, 22.dp, label = "Search by voice") }
                }
            }
        }
        if (found.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (query.isBlank()) "Nothing in your library yet." else "Nothing called “${query.trim()}”.", style = MaterialTheme.typography.titleMedium)
            }
        } else {
            PosterGrid(found, onOpen, onMore)
        }
    }
}
