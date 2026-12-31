package dev.teleplex.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.hub.Hub
import dev.teleplex.app.hub.RemoteLink
import dev.teleplex.app.library.LibraryCore
import dev.teleplex.app.telegram.AuthState
import dev.teleplex.app.telegram.AuthViewModel
import dev.teleplex.app.telegram.ChatsSource
import dev.teleplex.app.telegram.MediaSource
import dev.teleplex.app.telegram.Telegram
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.telegram.TeleplexSettings.Key
import dev.teleplex.app.ui.common.LocalFiles
import dev.teleplex.app.ui.common.PillButton
import dev.teleplex.app.ui.common.arrive
import dev.teleplex.app.ui.login.SignInScreen
import dev.teleplex.app.ui.setup.LocalHub
import dev.teleplex.app.ui.setup.LocalPhoneSetup
import dev.teleplex.app.ui.setup.PhoneSetup
import dev.teleplex.app.ui.setup.SetupScreen
import dev.teleplex.app.ui.stream.LocalLibrary
import dev.teleplex.app.ui.stream.ProfilePicker
import dev.teleplex.app.ui.stream.StreamHome
import dev.teleplex.app.ui.stream.StreamTab
import dev.teleplex.app.ui.theme.TeleplexTheme
import dev.teleplex.app.ui.theme.TvColors
import dev.teleplex.app.update.UpdateState
import dev.teleplex.app.update.Updater
import kotlinx.coroutines.flow.filterNotNull

/** Scrolls focused items clear of the edges, which many TVs crop. */
@OptIn(ExperimentalFoundationApi::class)
private class EdgeMargin(private val margin: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val room = margin.coerceAtMost((containerSize - size) / 2).coerceAtLeast(0f)
        val end = offset + size
        return when {
            offset >= room && end <= containerSize - room -> 0f
            // Taller than the screen: already filling it is good enough.
            offset < 0 && end > containerSize -> 0f
            offset < room -> offset - room
            else -> end - (containerSize - room)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppRoot(
    telegram: Telegram,
    auth: AuthViewModel,
    chats: ChatsSource,
    media: MediaSource,
    /** Debug builds: show the signed-in screens with made-up content. */
    preview: Boolean,
    startSection: String?,
    library: LibraryCore,
    hub: Hub,
) {
    val settings = telegram.settings.local
    var phoneSetup by remember { mutableStateOf(false) }
    val online by telegram.client.online.collectAsStateWithLifecycle()
    val revision by settings.revision.collectAsState()
    val state by auth.state.collectAsStateWithLifecycle()
    TeleplexTheme(largeText = remember(revision) { settings[Key.LARGE_TEXT] }) {
        val margin = with(LocalDensity.current) { 36.dp.toPx() }
        CompositionLocalProvider(
            LocalFiles provides if (preview) null else telegram.files,
            LocalLibrary provides library,
            LocalPhoneSetup provides { phoneSetup = true },
            LocalHub provides hub,
            LocalBringIntoViewSpec provides remember(margin) { EdgeMargin(margin) },
        ) {
            Box(Modifier.fillMaxSize().background(TvColors.Night)) {
                if (preview || state is AuthState.Ready) {
                    val onSignOut = {
                        settings.clearPositions()
                        auth.signOut()
                    }
                    if (!settings[Key.SETUP_DONE]) {
                        SetupScreen()
                    } else {
                        val streaming = settings[Key.STREAMING]
                        // Switching modes happens in Settings, so that's where the other mode opens.
                        val first = remember { streaming }
                        val door by settings.door.collectAsState()
                        // An episode from the TV's home screen opens in the profile it came from.
                        LaunchedEffect(Unit) {
                            RemoteLink.open.filterNotNull().collect {
                                if (settings[Key.STREAMING] && settings.homeProfile.id != settings.profile.id) settings.door.value = TeleplexSettings.Door.CHOOSING
                            }
                        }
                        if (streaming && door != TeleplexSettings.Door.OPEN) {
                            ProfilePicker()
                        } else if (streaming) {
                            val start = StreamTab.entries.firstOrNull { it.name.equals(startSection, ignoreCase = true) }
                                ?: if (streaming != first) StreamTab.SETTINGS else StreamTab.HOME
                            StreamHome(telegram, online || preview, start, onSignOut)
                        } else {
                            val start = Section.entries.firstOrNull { it.name.equals(startSection, ignoreCase = true) } ?: when {
                                streaming != first -> Section.SETTINGS
                                settings[Key.START_ON_MEDIA] -> Section.MEDIA
                                else -> Section.CHATS
                            }
                            HomeScreen(telegram, chats, media, start, onSignOut)
                        }
                    }
                    if (phoneSetup) PhoneSetup(hub) { phoneSetup = false }
                    else if (settings[Key.SETUP_DONE]) UpdateOffer(hub.updater, settings)
                } else {
                    SignInScreen(state, auth)
                }
            }
        }
    }
}

/** Asks about an update Android won't install quietly. "Later" lasts until the next version. */
@Composable
private fun UpdateOffer(updater: Updater, settings: TeleplexSettings) {
    val update by updater.state.collectAsStateWithLifecycle()
    val playing by RemoteLink.nowPlaying.collectAsStateWithLifecycle()
    val release = update.release ?: return
    val waiting = update.step == UpdateState.Step.READY || update.step == UpdateState.Step.AVAILABLE && !settings[Key.AUTO_UPDATE]
    if (!waiting || !update.ask || update.problem != null || playing != null || settings.updateLater == release.version) return
    Dialog({ settings.updateLater = release.version }) {
        val yes = remember { FocusRequester() }
        LaunchedEffect(Unit) { yes.requestFocus() }
        Column(
            Modifier.widthIn(max = 480.dp).arrive(scale = 0.94f).background(TvColors.Haze, RoundedCornerShape(20.dp)).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Teleplex ${release.version} is ready", style = MaterialTheme.typography.titleLarge)
            if (release.notes.isNotEmpty()) Text(release.notes, style = MaterialTheme.typography.bodyLarge)
            Text(
                "Your sign-in and settings stay. If Android asks, allow Teleplex to install apps. Open Teleplex again when it's done.",
                style = MaterialTheme.typography.bodyMedium, color = TvColors.TextQuiet,
            )
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Update now", { settings.updateLater = release.version; updater.install() }, Modifier.focusRequester(yes), color = TvColors.Garnet)
                PillButton("Later", { settings.updateLater = release.version }, color = TvColors.Dusk)
            }
        }
    }
}
