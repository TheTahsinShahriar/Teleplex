package dev.teleplex.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.R
import dev.teleplex.app.library.LibraryCore
import dev.teleplex.app.telegram.StreamProfile
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.telegram.TeleplexSettings.Key
import dev.teleplex.app.ui.common.LampSurface
import dev.teleplex.app.ui.common.PillButton
import dev.teleplex.app.ui.common.PinDialog
import dev.teleplex.app.ui.common.PinGate
import dev.teleplex.app.ui.common.TvIcon
import dev.teleplex.app.ui.common.TvTextField
import dev.teleplex.app.ui.common.arrive
import dev.teleplex.app.ui.common.quiet
import dev.teleplex.app.ui.setup.TitlePicker
import dev.teleplex.app.ui.stream.LocalLibrary
import dev.teleplex.app.ui.stream.ProfileMark
import dev.teleplex.app.ui.stream.ProfilePictures
import dev.teleplex.app.ui.stream.label
import dev.teleplex.app.ui.theme.TvColors
import kotlinx.coroutines.launch

/** What a new profile starts with. */
private enum class Kind(val title: String, val detail: String, val picture: Int, val set: Map<Key, Boolean>) {
    KIDS("Kids", "Shows only the titles you pick for it", 1, mapOf(Key.ONLY_PICKED to true, Key.LOCK_SETTINGS to true)),
    PARENTS("Parents", "Larger text", 2, mapOf(Key.LARGE_TEXT to true)),
    MOVIES("Movie night", "Movies in the sidebar", 3, mapOf(Key.TAB_MOVIES to true, Key.TAB_SERIES to false, Key.ROW_TODAY to false)),
    OTHER("Someone else", "Everything, ready to change", 0, emptyMap()),
}

@Composable
internal fun ProfilesPage(local: TeleplexSettings, gate: PinGate) {
    val library = LocalLibrary.current
    val revision by local.revision.collectAsState()
    val work = rememberCoroutineScope()
    val profiles = remember(revision) { local.profiles }
    val mine = remember(revision) { local.profile }
    val lock = local.lock(mine)
    val locked = remember(revision) { lock.isSet }
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var creatingPin by remember { mutableStateOf(false) }
    var creatingModePin by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<StreamProfile?>(null) }
    var other by remember { mutableStateOf<StreamProfile?>(null) }

    Text(
        "Each profile has its own sidebar, Home rows, titles, Today's shows and place in every episode. What you change in Settings is for the profile in use.",
        style = MaterialTheme.typography.bodyMedium, color = TvColors.TextQuiet, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
    )
    profiles.forEach { profile ->
        val inUse = profile.id == mine.id
        LampSurface({ if (!inUse) other = profile }, Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                ProfileMark(profile, 38.dp)
                Text(profile.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                if (remember(revision, profile) { local.lock(profile).isSet }) TvIcon(R.drawable.ic_lock, 18.dp, quiet(), "Locked")
                if (inUse) Text("In use", style = MaterialTheme.typography.labelMedium, color = quiet())
            }
        }
    }
    SettingRow("Add a profile", "Kids, parents, movie night or anyone else", { adding = true }) { TvIcon(R.drawable.ic_add, 24.dp) }
    Heading(mine.label)
    SettingRow("Name", mine.label, { renaming = true })
    SettingRow(
        "Picture", if (mine.photo.isEmpty()) "Press OK for the next one. For a photo, open Setup on the phone page" else "Press OK to go back to an icon",
        { if (mine.photo.isEmpty()) local.update(mine.copy(picture = (mine.picture + 1) % ProfilePictures.size)) else work.launch { library.setPhoto(mine.id, null) } },
    ) { ProfileMark(mine, 34.dp) }
    val opens = remember(revision) { local.defaultProfile?.id == mine.id }
    if (profiles.size > 1) SettingRow(
        "Open by default", "Teleplex starts with this profile, and its shows fill the row on the TV's home screen. With none set, it asks who's watching",
        { local.defaultProfile = if (opens) null else mine },
    ) { SwitchMark(opens) }
    SettingRow(
        "Ask for a PIN", if (locked) "Before this profile opens. Its shows stay off the TV's home screen unless it opens by default" else "Before anyone can open this profile. Separate from the Plex mode PIN",
        { if (locked) gate.pass(lock, "PIN for ${mine.label}") { local.changeLock { lock.clear() } } else creatingPin = true },
    ) { SwitchMark(locked) }
    val settingsLocked = local[Key.LOCK_SETTINGS] && local.modeLock.isSet
    SettingRow(
        "Lock Settings in this profile", "Asks for the Plex mode PIN before Settings opens",
        {
            when {
                settingsLocked -> local[Key.LOCK_SETTINGS] = false
                local.modeLock.isSet -> local[Key.LOCK_SETTINGS] = true
                else -> creatingModePin = true
            }
        },
    ) { SwitchMark(settingsLocked) }
    if (mine.id != StreamProfile.FIRST) SettingRow("Delete this profile", "Its setup and watch history go. Your titles stay", { deleting = mine })

    if (adding) AddProfile({ adding = false }) { kind, name ->
        adding = false
        work.launch {
            library.switchTo(local.addProfile(name, kind.picture, kind.set))
            if (kind == Kind.KIDS) picking = true
        }
    }
    if (renaming) NameDialog(mine.label, { renaming = false }) { renaming = false; local.update(mine.copy(name = it)) }
    if (picking) TitlePicker(library) { picking = false }
    if (creatingPin) PinDialog("PIN for ${mine.label}", lock, { creatingPin = false }, create = true) { creatingPin = false; local.changeLock {} }
    if (creatingModePin) PinDialog("Choose a PIN for Plex mode", local.modeLock, { creatingModePin = false }, create = true) {
        creatingModePin = false
        local.changeLock { local[Key.LOCK_SETTINGS] = true }
    }
    other?.let { profile ->
        OtherProfile(
            profile, local, { other = null },
            onSwitch = { other = null; gate.pass(local.lock(profile), "PIN for ${profile.label}") { work.launch { library.switchTo(profile) } } },
            // With the profile's own PIN forgotten, the Plex mode PIN can take it off.
            onUnlock = { other = null; gate.pass(local.modeLock, "PIN for Plex mode") { local.changeLock { local.lock(profile).clear() } } },
            onDelete = {
                other = null
                gate.pass(if (local.lock(profile).isSet) local.lock(profile) else local.modeLock, if (local.lock(profile).isSet) "PIN for ${profile.label}" else "PIN for Plex mode") { deleting = profile }
            },
        )
    }
    deleting?.let { profile -> ConfirmDelete(profile, { deleting = null }) { deleting = null; work.launch { library.deleteProfile(profile) } } }
}

@Composable
internal fun Heading(text: String) = Text(
    text, style = MaterialTheme.typography.bodyMedium, color = TvColors.TextQuiet,
    modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 2.dp),
)

@Composable
private fun Sheet(onClose: () -> Unit, content: @Composable () -> Unit) = Dialog(onClose) {
    Column(
        Modifier.arrive(scale = 0.96f).width(440.dp).background(TvColors.Dusk, RoundedCornerShape(24.dp)).padding(26.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
private fun AddProfile(onClose: () -> Unit, onAdd: (Kind, String) -> Unit) {
    var kind by remember { mutableStateOf<Kind?>(null) }
    val now = kind
    if (now != null) return NameDialog(if (now == Kind.OTHER) "" else now.title, onClose) { onAdd(now, it) }
    Sheet(onClose) {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        Text("Who is it for?", Modifier.padding(start = 16.dp, bottom = 6.dp), style = MaterialTheme.typography.titleLarge)
        Kind.entries.forEach { entry ->
            SettingRow(entry.title, entry.detail, { kind = entry }, if (entry == Kind.KIDS) Modifier.focusRequester(first) else Modifier) {
                ProfileMark(StreamProfile("", "", entry.picture), 34.dp)
            }
        }
    }
}

@Composable
private fun NameDialog(start: String, onClose: () -> Unit, onDone: (String) -> Unit) = Sheet(onClose) {
    var name by remember { mutableStateOf(start) }
    val save = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (start.isNotEmpty()) runCatching { save.requestFocus() } }
    val done = { if (name.isNotBlank()) onDone(name.trim().take(24)) }
    Text("Name", style = MaterialTheme.typography.titleLarge)
    TvTextField(name, { name = it }, "A name", Modifier.fillMaxWidth(), editAtOnce = start.isEmpty(), onAction = done)
    PillButton("Save", done, Modifier.padding(top = 8.dp).focusRequester(save), enabled = name.isNotBlank(), color = TvColors.Garnet)
}

@Composable
private fun OtherProfile(profile: StreamProfile, local: TeleplexSettings, onClose: () -> Unit, onSwitch: () -> Unit, onUnlock: () -> Unit, onDelete: () -> Unit) = Sheet(onClose) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Row(Modifier.padding(start = 16.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        ProfileMark(profile, 40.dp)
        Text(profile.label, style = MaterialTheme.typography.titleLarge)
    }
    SettingRow("Switch to it", "Then Settings changes this profile", onSwitch, Modifier.focusRequester(first))
    if (local.lock(profile).isSet && local.modeLock.isSet) SettingRow("Remove its PIN", "Asks for the Plex mode PIN instead", onUnlock)
    if (profile.id != StreamProfile.FIRST) SettingRow("Delete it", "Its setup and watch history go. Your titles stay", onDelete)
}

@Composable
private fun ConfirmDelete(profile: StreamProfile, onClose: () -> Unit, onDelete: () -> Unit) = Sheet(onClose) {
    val keep = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { keep.requestFocus() } }
    Text("Delete ${profile.label}?", style = MaterialTheme.typography.titleLarge)
    Text("Its setup, Today's shows and watch history can't be brought back.", style = MaterialTheme.typography.bodyLarge)
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton("Keep it", onClose, Modifier.focusRequester(keep), color = TvColors.Haze)
        PillButton("Delete", onDelete, color = TvColors.Haze)
    }
}
