package dev.teleplex.app.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import dev.teleplex.app.telegram.StreamProfile
import dev.teleplex.app.ui.common.OnRest
import dev.teleplex.app.ui.common.enterAt
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.R
import dev.teleplex.app.hub.RemoteLink
import dev.teleplex.app.player.PlayerScreen
import dev.teleplex.app.player.SleepTimer
import dev.teleplex.app.player.TvPower
import dev.teleplex.app.player.Video
import dev.teleplex.app.player.playerVersions
import dev.teleplex.app.telegram.Alert
import dev.teleplex.app.telegram.ChatsSource
import dev.teleplex.app.telegram.MediaSource
import dev.teleplex.app.telegram.SaveState
import dev.teleplex.app.telegram.Telegram
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.telegram.fullName
import dev.teleplex.app.ui.chat.ChatsScreen
import dev.teleplex.app.ui.common.Avatar
import dev.teleplex.app.ui.common.LampSurface
import dev.teleplex.app.ui.common.LocalFiles
import dev.teleplex.app.ui.common.TvIcon
import dev.teleplex.app.ui.common.arrive
import dev.teleplex.app.ui.common.quiet
import dev.teleplex.app.ui.media.MediaDetail
import dev.teleplex.app.ui.media.MediaItem
import dev.teleplex.app.ui.media.MediaKind
import dev.teleplex.app.ui.media.MediaScreen
import dev.teleplex.app.ui.media.PhotoViewer
import dev.teleplex.app.ui.settings.SettingsScreen
import dev.teleplex.app.ui.stream.ProfileMark
import dev.teleplex.app.ui.stream.label
import dev.teleplex.app.ui.theme.TvColors
import kotlinx.coroutines.delay
import org.drinkless.tdlib.TdApi

/** A place the side rail leads to. */
interface RailItem {
    val label: String
    @get:DrawableRes val icon: Int
}

enum class Section(override val label: String, @param:DrawableRes override val icon: Int) : RailItem {
    CHATS("Chats", R.drawable.ic_chat),
    MEDIA("Media", R.drawable.ic_media),
    SETTINGS("Settings", R.drawable.ic_settings),
}

/** What's open on top of the sections. */
private data class Viewer(
    val item: MediaItem,
    val photos: List<MediaItem> = emptyList(),
    val mode: Mode,
    val fromStart: Boolean = false,
    /** Screen that Back returns to, when it isn't the section underneath. */
    val parent: Viewer? = null,
) {
    enum class Mode { DETAIL, PLAYER, PHOTO }
}

@Composable
fun HomeScreen(
    telegram: Telegram,
    chats: ChatsSource,
    media: MediaSource,
    start: Section,
    onSignOut: () -> Unit,
) {
    var section by rememberSaveable { mutableStateOf(start) }
    var viewer by remember { mutableStateOf<Viewer?>(null) }
    var returnTo by remember { mutableStateOf<FocusRequester?>(null) }
    var focusChats by remember { mutableStateOf(start == Section.CHATS) }
    val rail = remember { FocusRequester() }
    val settings = telegram.settings.local
    val revision by settings.revision.collectAsState()
    val online by chats.online.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        withFrameNanos { }
        if (section != Section.CHATS) runCatching { rail.requestFocus() }
    }

    fun open(items: List<MediaItem>, index: Int, from: FocusRequester) {
        val item = items[index]
        returnTo = from
        viewer = when {
            item.kind == MediaKind.PHOTO -> {
                val photos = items.filter { it.kind == MediaKind.PHOTO }
                Viewer(item, photos, Viewer.Mode.PHOTO)
            }
            item.kind == MediaKind.VIDEO && settings[TeleplexSettings.Key.AUTOPLAY_VIDEOS] -> Viewer(item, mode = Viewer.Mode.PLAYER)
            else -> Viewer(item, mode = Viewer.Mode.DETAIL)
        }
    }

    // Closing the last overlay puts focus back on whatever opened it.
    LaunchedEffect(Unit) {
        RemoteLink.commands.collect {
            if (it == RemoteLink.Command.Home) {
                viewer = null
                section = start
            }
        }
    }
    LaunchedEffect(viewer == null) {
        val target = returnTo
        if (viewer == null && target != null) {
            returnTo = null
            withFrameNanos { }
            if (!runCatching { target.requestFocus() }.getOrDefault(false)) runCatching { rail.requestFocus() }
        }
    }

    val content = remember { FocusRequester() }
    val sidebar = rememberSidebar()
    Box(Modifier.fillMaxSize().background(TvColors.Night)) {
        Row(Modifier.fillMaxSize()) {
            Sidebar(sidebar, Section.entries, section, online, profile(telegram), rail, content) { to, enter ->
                section = to
                focusChats = false
                if (enter) runCatching { content.requestFocus() }
            }
            Box(Modifier.weight(1f).fillMaxHeight().sidebarContent(sidebar, content)) {
                // Registered before the sections' own handlers, which therefore win.
                // Back opens the sidebar; from there it leaves the app.
                BackHandler(enabled = !sidebar.open) { runCatching { rail.requestFocus() } }
                Box(Modifier.fillMaxSize().arrive(section, y = 18.dp)) { when (section) {
                    Section.CHATS -> ChatsScreen(
                        chats,
                        onOpenMedia = { item, from -> open(listOf(item), 0, from) },
                        focusList = focusChats,
                        onListFocused = { focusChats = false },
                    )
                    Section.MEDIA -> MediaScreen(
                        media,
                        sharpPreviews = remember(revision) { settings[TeleplexSettings.Key.SHARP_PREVIEWS] },
                        onOpen = ::open,
                    )
                    Section.SETTINGS -> SettingsScreen(telegram, onSignOut)
                } }
            }
        }

        viewer?.let { current ->
            BackHandler { viewer = current.parent }
            Box(
                Modifier.fillMaxSize()
                    // Keep the remote inside the overlay.
                    .focusProperties { onExit = { cancelFocusChange() } }
                    .focusGroup(),
            ) {
                when (current.mode) {
                    Viewer.Mode.DETAIL -> {
                        val saves by media.saves.collectAsStateWithLifecycle()
                        MediaDetail(
                            current.item,
                            resumeAt = if (settings[TeleplexSettings.Key.RESUME_PLAYBACK]) settings.position(current.item.key) else 0L,
                            save = saves[current.item.key],
                            onPlay = { viewer = Viewer(current.item, mode = Viewer.Mode.PLAYER, fromStart = it, parent = current) },
                            onSave = { media.save(current.item) },
                            onOpenChat = {
                                returnTo = null
                                viewer = null
                                section = Section.CHATS
                                chats.openConversation(current.item.chatId)
                            },
                        )
                    }
                    Viewer.Mode.PLAYER -> {
                        val item = current.item
                        val video = remember(item) {
                            Video(
                                item.title, item.chatTitle, item.playerVersions(), keys = listOf(item.key), durationSec = item.durationSec,
                                audio = item.kind == MediaKind.AUDIO, cover = item,
                            )
                        }
                        val back = { viewer = current.parent }
                        val context = LocalContext.current
                        DisposableEffect(Unit) { onDispose { SleepTimer.clear() } }
                        PlayerScreen(video, current.fromStart, telegram, { if (SleepTimer.stopsHere()) TvPower.off(context); back() }, back, keep = { media.saves.value[item.key] is SaveState.Working })
                    }
                    Viewer.Mode.PHOTO -> PhotoViewer(
                        current.photos,
                        current.photos.indexOf(current.item).coerceAtLeast(0),
                        onDetails = { viewer = Viewer(it, mode = Viewer.Mode.DETAIL, parent = current.copy(item = it)) },
                    )
                }
            }
        }

        AlertBanner(chats, hidden = viewer?.mode == Viewer.Mode.PLAYER, Modifier.align(Alignment.TopEnd))
    }
}

internal val SidebarClosed = 72.dp
private val SidebarOpen = 252.dp

/** Whose account this is, for the top of the sidebar. */
class Profile(val name: String, val id: Long, val photoFileId: Int)

@Composable
fun profile(telegram: Telegram): Profile? {
    // The debug preview has no account and no files.
    val preview = LocalFiles.current == null
    val me by produceState(if (preview) Profile("Asha Rahman", 5, 0) else null) {
        if (!preview) value = telegram.client.callOrNull(TdApi.GetMe())?.let { Profile(it.fullName(), it.id, it.profilePhoto?.small?.id ?: 0) }
    }
    return me
}

/** How far the open sidebar has pushed the page aside, from 0 to 1. */
class SidebarState {
    internal var open by mutableStateOf(false)
    internal lateinit var pushed: State<Float>
    /** How far the page has moved. */
    val shift: Dp get() = (SidebarOpen - SidebarClosed) * pushed.value
}

@Composable
fun rememberSidebar(): SidebarState = remember { SidebarState() }.also {
    it.pushed = animateFloatAsState(if (it.open) 1f else 0f, tween(200), label = "sidebar")
}

/**
 * A strip of icons down the left edge that pushes the page aside to show their names while the remote is in it.
 * The last item stands apart from the rest. [content] is what Right leads to.
 */
@Composable
fun <T : RailItem> Sidebar(
    state: SidebarState,
    items: List<T>,
    selected: T,
    online: Boolean,
    profile: Profile?,
    current: FocusRequester,
    content: FocusRequester,
    /** Takes the place of [profile] when there's more than one to choose from. */
    watching: StreamProfile? = null,
    onSwitch: () -> Unit = {},
    /** The remote rests on an item, or has pressed it and wants in. */
    onSelect: (T, enter: Boolean) -> Unit,
) {
    val open = state.open
    val names = state.pushed.value
    // Above the page, so nothing on it shows through.
    Box(Modifier.zIndex(1f).width(SidebarClosed).fillMaxHeight().wrapContentWidth(Alignment.Start, unbounded = true)) {
        Column(
            Modifier.width(SidebarClosed + state.shift).fillMaxHeight().background(TvColors.Panel).padding(start = 14.dp, end = 14.dp, top = 30.dp, bottom = 22.dp)
                .onFocusChanged { state.open = it.hasFocus }.enterAt(current).focusGroup(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (watching != null) LampSurface(
                onSwitch,
                Modifier.fillMaxWidth().height(42.dp).focusProperties { right = content }.semantics { contentDescription = "Switch profile" },
                RoundedCornerShape(10.dp), focusedColor = TvColors.Garnet,
            ) {
                Row(Modifier.fillMaxHeight().padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    ProfileMark(watching, 28.dp)
                    if (names > 0f) Column(Modifier.graphicsLayer { alpha = names }) {
                        Text(watching.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        Text("Switch profile", style = MaterialTheme.typography.labelSmall, color = quiet(), maxLines = 1, softWrap = false)
                    }
                }
            } else Row(
                Modifier.height(38.dp).padding(start = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(15.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (profile != null) Avatar(profile.name, profile.id, profile.photoFileId, null, 28.dp)
                else Image(painterResource(R.drawable.logo), null, Modifier.width(28.dp))
                if (names > 0f) {
                    Text(
                        profile?.name ?: "Teleplex", Modifier.graphicsLayer { alpha = names },
                        style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            items.forEachIndexed { index, item ->
                if (index == items.lastIndex) Spacer(Modifier.height(20.dp))
                val on = item == selected
                val interaction = remember(item) { MutableInteractionSource() }
                OnRest(interaction) { if (!on) onSelect(item, false) }
                LampSurface(
                    { onSelect(item, true) },
                    Modifier.fillMaxWidth().height(42.dp).focusProperties { right = content }
                        .semantics { contentDescription = item.label }
                        .then(if (on) Modifier.focusRequester(current) else Modifier),
                    RoundedCornerShape(10.dp),
                    // Garnet follows the remote; the page that's open keeps a quiet mark.
                    color = if (on && open) TvColors.Haze else Color.Transparent,
                    contentColor = if (!on) TvColors.TextQuiet else if (open) TvColors.Text else TvColors.GarnetBright,
                    focusedColor = TvColors.Garnet,
                    interaction = interaction,
                ) {
                    Row(
                        Modifier.fillMaxHeight().padding(start = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvIcon(item.icon, 24.dp)
                        if (names > 0f) {
                            Text(item.label, Modifier.graphicsLayer { alpha = names }, style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            if (!online && names > 0f) {
                Text(
                    "Connecting…", Modifier.padding(start = 12.dp).graphicsLayer { alpha = names },
                    style = MaterialTheme.typography.labelMedium, color = TvColors.TextQuiet, maxLines = 1, softWrap = false,
                )
            }
        }
    }
}

/** The page beside a [Sidebar]: slides aside for it, and remembers where the remote was. */
fun Modifier.sidebarContent(state: SidebarState, content: FocusRequester): Modifier =
    graphicsLayer { translationX = state.shift.toPx() }
        .clipToBounds().focusRequester(content).focusRestorer().focusGroup()

@Composable
private fun AlertBanner(chats: ChatsSource, hidden: Boolean, modifier: Modifier) {
    val alert by chats.alert.collectAsStateWithLifecycle()
    // Keeps the text on screen while the banner slides away.
    var shown by remember { mutableStateOf<Alert?>(null) }
    LaunchedEffect(alert) {
        if (alert != null) {
            shown = alert
            delay(5_000)
            chats.dismissAlert()
        }
    }
    AnimatedVisibility(
        alert != null && !hidden, modifier,
        enter = slideInVertically { -it }, exit = slideOutVertically { -it },
    ) {
        shown?.let {
            Row(
                Modifier.padding(top = 24.dp, end = 40.dp).widthIn(max = 380.dp)
                    .background(TvColors.Haze, RoundedCornerShape(16.dp)).padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(it.chat.title, it.chat.id, it.chat.photoFileId, it.chat.photoMini, 40.dp)
                Column {
                    Text(it.chat.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(it.text, style = MaterialTheme.typography.bodyMedium, color = TvColors.TextQuiet, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
