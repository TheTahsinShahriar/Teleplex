package dev.teleplex.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.telegram.TeleplexSettings.Key
import dev.teleplex.app.ui.common.PinDialog
import dev.teleplex.app.ui.common.PinGate
import dev.teleplex.app.ui.common.quiet
import dev.teleplex.app.ui.theme.TvColors

/** Marks the one that's chosen among several. */
@Composable
internal fun ChoiceMark(on: Boolean) = Box(
    Modifier.size(24.dp).border(2.dp, if (on) TvColors.GarnetBright else quiet(), CircleShape), contentAlignment = Alignment.Center,
) { if (on) Box(Modifier.size(12.dp).background(TvColors.GarnetBright, CircleShape)) }

/** Plex or Tele mode, and the PIN that keeps the chats closed. */
@Composable
internal fun ModePage(local: TeleplexSettings, gate: PinGate) {
    val revision by local.revision.collectAsState()
    val streaming = remember(revision) { local[Key.STREAMING] }
    val locked = remember(revision) { local.modeLock.isSet }
    var creating by remember { mutableStateOf(false) }
    SettingRow("Plex mode", "Movies and series from your Telegram, like a streaming app. Chats stay out of sight", { local[Key.STREAMING] = true }) { ChoiceMark(streaming) }
    SettingRow(
        "Tele mode", "Your chats, photos, videos and files",
        { if (streaming) gate.pass(local.modeLock, "PIN for Tele mode") { local[Key.STREAMING] = false } },
    ) { ChoiceMark(!streaming) }
    Text(
        "Keep your chats private", style = MaterialTheme.typography.bodyMedium, color = TvColors.TextQuiet,
        modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 2.dp),
    )
    SettingRow(
        "Lock Plex mode",
        if (locked) "Tele mode and your list of chats need the PIN, here and on the phone page. Tele mode closes when you leave the app"
        else "Asks for a PIN before anyone can switch to Tele mode",
        { if (locked) gate.pass(local.modeLock, "PIN for Plex mode") { local.changeLock { local.modeLock.clear() } } else creating = true },
    ) { SwitchMark(locked) }
    if (locked) {
        SettingRow("Change the PIN", "If you forget it, sign out under Account and sign in again. That resets the app", { gate.pass(local.modeLock, "The PIN you have now") { creating = true } })
    }
    if (creating) PinDialog("Choose a PIN", local.modeLock, { creating = false }, create = true) {
        creating = false
        local.changeLock {}
    }
}
