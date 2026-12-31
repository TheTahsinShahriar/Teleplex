package dev.teleplex.app.ui.stream

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import dev.teleplex.app.R
import dev.teleplex.app.hub.RemoteLink
import dev.teleplex.app.telegram.StreamProfile
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.ui.common.SpotCard
import dev.teleplex.app.ui.common.TvIcon
import dev.teleplex.app.ui.common.arrive
import dev.teleplex.app.ui.common.rememberPinGate
import dev.teleplex.app.ui.theme.TvColors
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** What a profile can wear without a photo: an icon on its own colour. */
class ProfilePicture(@param:DrawableRes val icon: Int, val color: Color)

val ProfilePictures = listOf(
    ProfilePicture(R.drawable.ic_person, Color(0xFFC2183A)),
    ProfilePicture(R.drawable.ic_kids, Color(0xFF0E6468)),
    ProfilePicture(R.drawable.ic_family, Color(0xFF6E2C66)),
    ProfilePicture(R.drawable.ic_film, Color(0xFF3B3F94)),
    ProfilePicture(R.drawable.ic_star, Color(0xFF8A5614)),
    ProfilePicture(R.drawable.ic_heart, Color(0xFF9A2E5C)),
    ProfilePicture(R.drawable.ic_games, Color(0xFF2B6640)),
    ProfilePicture(R.drawable.ic_pets, Color(0xFF5C4A3E)),
)

val StreamProfile.label: String get() = name.ifEmpty { "Main" }

@Composable
fun ProfileMark(profile: StreamProfile, size: Dp, modifier: Modifier = Modifier) {
    val picture = ProfilePictures[Math.floorMod(profile.picture, ProfilePictures.size)]
    Box(modifier.size(size).clip(CircleShape).background(picture.color), contentAlignment = Alignment.Center) {
        TvIcon(picture.icon, size * 0.56f, TvColors.Text)
        if (profile.photo.isNotEmpty()) AsyncImage(LocalLibrary.current.covers.file(profile.photo), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** Who's watching: before the streaming home, when there's a choice or the profile has a PIN. */
@Composable
fun ProfilePicker() {
    val library = LocalLibrary.current
    val settings = library.settings
    val revision by settings.revision.collectAsState()
    val profiles = remember(revision) { settings.profiles }
    val last = remember { profiles.indexOfFirst { it.id == settings.profile.id }.coerceAtLeast(0) }
    val focus = remember { FocusRequester() }
    val gate = rememberPinGate()
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf(false) }
    val list = rememberLazyListState(maxOf(0, last - 2))
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { focus.requestFocus() }
    }
    fun enter(profile: StreamProfile) = gate.pass(settings.lock(profile), "PIN for ${profile.label}") {
        if (!opening) {
            opening = true
            scope.launch { library.switchTo(profile) }
        }
    }
    // An episode picked on the TV's home screen belongs to the profile that fills it.
    LaunchedEffect(Unit) { RemoteLink.open.filterNotNull().collect { enter(settings.homeProfile) } }
    // The app just opened: the default profile, or the only one, needs no choosing.
    LaunchedEffect(Unit) {
        if (settings.door.value == TeleplexSettings.Door.ARRIVING) (settings.defaultProfile ?: profiles.singleOrNull())?.let(::enter)
    }

    Column(
        Modifier.fillMaxSize().background(TvColors.Night).arrive(scale = 0.98f),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Text("Who's watching?", Modifier.padding(bottom = 34.dp), style = MaterialTheme.typography.headlineLarge)
        LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(22.dp), contentPadding = PaddingValues(horizontal = 56.dp, vertical = 8.dp)) {
            itemsIndexed(profiles, key = { _, it -> it.id }) { index, profile ->
                Column(Modifier.width(140.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    SpotCard({ enter(profile) }, null, if (index == last) Modifier.focusRequester(focus) else Modifier, round = true) { ProfileMark(profile, 132.dp) }
                    Row(
                        Modifier.padding(top = 10.dp).height(26.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (settings.lock(profile).isSet) TvIcon(R.drawable.ic_lock, 16.dp, TvColors.TextQuiet, "Locked")
                        Text(
                            profile.label, Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
