package dev.teleplex.app.player

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.R
import dev.teleplex.app.hub.IntroState
import dev.teleplex.app.hub.NowPlaying
import dev.teleplex.app.hub.RemoteLink
import dev.teleplex.app.telegram.Telegram
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.ui.common.PillButton
import dev.teleplex.app.ui.common.Spinner
import dev.teleplex.app.ui.common.TelegramImage
import dev.teleplex.app.ui.common.TvIcon
import dev.teleplex.app.ui.theme.TvColors
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** What plays after this, for the card near the end. */
data class NextUp(val title: String, val detail: String, val auto: Boolean)

/** NONE while watching, BAR for a moment around a skip, ALL with the buttons. */
private enum class Shown { NONE, BAR, ALL }

private enum class Menu(val title: String) { SPEED("Speed"), QUALITY("Quality"), AUDIO("Audio"), SUBTITLES("Subtitles"), EPISODES("Episodes"), SLEEP("Sleep timer"), INTRO("Intro") }

/**
 * Plays a video while it arrives from Telegram. OK pauses and brings up the controls, Left and Right skip
 * 10 seconds, or further when held, Up and Down bring up the controls without pausing. Back closes
 * the controls, then the player.
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    video: Video,
    fromStart: Boolean,
    telegram: Telegram,
    onFinished: () -> Unit,
    onExit: () -> Unit,
    onPrevious: (() -> Unit)? = null,
    next: NextUp? = null,
    onNext: () -> Unit = {},
    /** Also being saved, so the file has to stay. */
    keep: () -> Boolean = { false },
    /** The list of episodes that slides in from the right. */
    episodes: (@Composable (open: Boolean, close: () -> Unit) -> Unit)? = null,
) {
    val context = LocalContext.current
    val finish by rememberUpdatedState(onFinished)
    val exit by rememberUpdatedState(onExit)
    val saving by rememberUpdatedState(keep)
    val settings = telegram.settings.local
    val streams = remember { Streams(telegram) { saving() } }

    val surface = remember { FocusRequester() }
    val play = remember { FocusRequester() }
    val nextFocus = remember { FocusRequester() }
    val openers = remember { Menu.entries.associateWith { FocusRequester() } }

    var version by remember { mutableIntStateOf(video.start) }
    val failed = remember { mutableSetOf<Int>() }
    var playing by remember { mutableStateOf(true) }
    var buffering by remember { mutableStateOf(true) }
    var slow by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(video.durationSec * 1000L) }
    var buffered by remember { mutableLongStateOf(0L) }
    var tracks by remember { mutableStateOf(Tracks.EMPTY) }
    var speed by remember { mutableFloatStateOf(settings.speed(video.title)) }
    /** Minutes until the sleep timer ends, for its button. */
    /** Only what plays on by itself needs watching over. */
    val canAutoSleep = settings[TeleplexSettings.Key.STREAMING] && !video.audio
    var autoSleep by remember { mutableStateOf(canAutoSleep && settings[TeleplexSettings.Key.ASK_WATCHING]) }
    var sleepLeft by remember { mutableIntStateOf(0) }
    var shown by remember { mutableStateOf(if (video.audio) Shown.BAR else Shown.NONE) }
    var menu by remember { mutableStateOf<Menu?>(null) }
    var closed by remember { mutableStateOf<Menu?>(null) }
    var lastInput by remember { mutableIntStateOf(0) }
    /** Where the skipping has got to. The video follows once the presses stop, so a long skip loads once. */
    var target by remember { mutableStateOf<Long?>(null) }
    var skipped by remember { mutableLongStateOf(0L) }
    var intro by remember { mutableStateOf(if (episodes == null) null else settings.intro(video.title)) }
    /** Once past the opening, going back into it shows it. */
    var introDone by remember { mutableStateOf(false) }
    var nextDismissed by remember { mutableStateOf(false) }

    val player = remember {
        ExoPlayer.Builder(context, EvenSoundRenderers(context) { !video.audio && settings[TeleplexSettings.Key.EVEN_SOUND] }.setEnableDecoderFallback(true))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(if (video.audio) C.AUDIO_CONTENT_TYPE_MUSIC else C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .build()
            .apply {
                val saved = if (settings[TeleplexSettings.Key.RESUME_PLAYBACK] && !fromStart) video.keys.maxOf(settings::position) else 0L
                setMediaSource(streams.source(video.versions[version].media), saved)
                // The languages picked last time, when this file has them.
                trackSelectionParameters = trackSelectionParameters.buildUpon().apply {
                    settings.audioLanguage.takeIf { it.isNotEmpty() }?.let(::setPreferredAudioLanguage)
                    val subtitles = settings.subtitleLanguage
                    if (subtitles == TeleplexSettings.NO_SUBTITLES) setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    else if (subtitles.isNotEmpty()) setPreferredTextLanguage(subtitles)
                }.build()
                setPlaybackSpeed(settings.speed(video.title))
                playWhenReady = true
                prepare()
            }
    }

    fun savePosition() {
        val at = player.currentPosition
        val length = player.duration
        if (length == C.TIME_UNSET) return
        // Short clips, the first moments and the credits all start over next time.
        val worthKeeping = length > 5 * 60_000 && at > 30_000 && at < length * 95 / 100
        video.keys.forEach { settings.savePosition(it, if (worthKeeping) at else 0L, length, finished = length > 0 && at >= length * 95 / 100) }
    }

    fun switchTo(index: Int, at: Long = target ?: player.currentPosition) {
        if (index == version) return
        val old = video.versions[version].media
        version = index
        target = null
        buffering = true
        player.setMediaSource(streams.source(video.versions[index].media), at)
        player.prepare()
        streams.release(old)
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                playing = playWhenReady
            }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_ENDED) finish()
            }
            override fun onTracksChanged(newTracks: Tracks) {
                tracks = newTracks
            }
            override fun onPlayerError(e: PlaybackException) {
                val unsupported = e.errorCode in 3000..4999
                val now = video.versions[version]
                failed += version
                // A version this TV can't play gives way to the next one down; a smaller one that breaks, to the original.
                val other = if (unsupported) video.versions.indices.firstOrNull { it > version && it !in failed } ?: video.versions.indices.firstOrNull { it !in failed }
                else if (now.media is Media.Playlist) video.versions.indices.firstOrNull { it !in failed } else null
                if (other != null) {
                    note = "This TV can't play ${now.label}. Playing ${video.versions[other].label}."
                    switchTo(other, player.currentPosition)
                    return
                }
                error = when {
                    now.media is Media.Local -> "This download can't be played. Delete it and download it again."
                    unsupported -> "This TV can't play this kind of file."
                    else -> "The video stopped loading. Check your connection."
                }
            }
        }
        player.addListener(listener)
        onDispose {
            RemoteLink.nowPlaying.value = null
            savePosition()
            player.removeListener(listener)
            player.release()
            streams.release(video.versions[version].media)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        savePosition()
        player.pause()
    }
    val view = LocalView.current
    DisposableEffect(playing) {
        view.keepScreenOn = playing
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            buffered = player.bufferedPosition
            if (player.duration > 0) duration = player.duration
            val left = SleepTimer.left()
            sleepLeft = ((left ?: 0L) / 60_000).toInt() + 1
            if (left != null) {
                // Goes quiet over the last seconds instead of cutting off.
                player.volume = (left / 15_000f).coerceIn(0f, 1f)
                if (left == 0L) {
                    SleepTimer.clear()
                    player.pause()
                    TvPower.off(context)
                }
            } else if (player.playWhenReady && player.volume != 1f) {
                player.volume = 1f
            }
            RemoteLink.nowPlaying.value = NowPlaying(
                video.title, video.detail, position, duration, player.playWhenReady, speed,
                if (episodes == null) null else intro.let { if (it == null) IntroState.NONE else if (it.ready) IntroState.SET else IntroState.STARTED },
            )
            delay(250)
        }
    }
    LaunchedEffect(buffering, version) {
        slow = false
        if (buffering) {
            delay(10_000)
            slow = true
        }
    }
    LaunchedEffect(note) {
        if (note != null) {
            delay(6_000)
            note = null
        }
    }
    LaunchedEffect(target) {
        val to = target
        if (to != null) {
            delay(450)
            player.seekTo(to)
            position = to
            target = null
        } else {
            delay(500)
            skipped = 0
        }
    }

    // The controls go by themselves, and the remote goes back to the picture.
    LaunchedEffect(lastInput, playing, shown, menu) {
        if (shown == Shown.NONE || menu != null || video.audio) return@LaunchedEffect
        if (!playing && shown == Shown.ALL) return@LaunchedEffect
        delay(if (shown == Shown.BAR) 2_500 else 5_000)
        shown = Shown.NONE
    }
    LaunchedEffect(shown, error) {
        if (error != null || menu != null) return@LaunchedEffect
        withFrameNanos { }
        runCatching { if (shown == Shown.ALL) play.requestFocus() else surface.requestFocus() }
    }

    fun show(what: Shown) {
        if (shown != Shown.ALL) shown = what
        lastInput++
    }
    fun togglePlay() {
        if (player.playWhenReady) player.pause() else player.play()
        show(Shown.ALL)
    }
    fun skip(ms: Long) {
        val end = if (player.duration > 0) player.duration - 1000 else Long.MAX_VALUE
        val from = target ?: player.currentPosition
        val to = (from + ms).coerceIn(0, maxOf(0, end))
        // Turning around starts the count again.
        skipped = if (skipped == 0L || skipped > 0 == ms > 0) skipped + (to - from) else to - from
        target = to
        show(Shown.BAR)
    }
    /** Holding the button goes faster and faster. */
    fun step(direction: Int, repeats: Int) = skip(direction * if (repeats < 6) 10_000L else if (repeats < 20) 30_000L else 60_000L)
    fun changeSpeed(to: Float) {
        speed = to
        settings.setSpeed(video.title, to)
        player.setPlaybackSpeed(to)
    }
    // The button that opened the list can take the remote back only once the list has let go.
    LaunchedEffect(menu) {
        val from = closed ?: return@LaunchedEffect
        if (menu != null) return@LaunchedEffect
        closed = null
        withFrameNanos { }
        runCatching { openers.getValue(from).requestFocus() }
    }
    fun closeMenu() {
        closed = menu
        menu = null
        lastInput++
    }

    LaunchedEffect(player) {
        RemoteLink.speeds.collect {
            changeSpeed(it)
            show(Shown.BAR)
        }
    }
    LaunchedEffect(player) { RemoteLink.seeks.collect { skip(it - (target ?: player.currentPosition)) } }

    fun mark(what: IntroMark) {
        val now = target ?: player.currentPosition
        val marked = intro.marked(what, now)
        if (what == IntroMark.END && marked == null) {
            note = "The end has to come after the start, within 10 minutes."
            return
        }
        intro = marked
        settings.setIntro(video.title, marked)
        introDone = true
        note = when (what) {
            IntroMark.START -> "Intro starts at ${clock(now)}. Mark its end when it's over."
            IntroMark.END -> "Intro saved for every episode of ${video.title}"
            IntroMark.FORGET -> "Intro forgotten"
        }
    }
    LaunchedEffect(player) { RemoteLink.intros.collect { if (episodes != null) mark(it) } }
    fun skipIntro() {
        val to = intro?.end ?: return
        introDone = true
        player.seekTo(to)
        position = to
    }
    val runsIntoIntro = target == null && !introDone && !buffering && intro?.auto == true && intro?.begins(position) == true
    LaunchedEffect(runsIntoIntro) {
        if (runsIntoIntro) {
            skipIntro()
            note = "Skipped the intro"
        }
    }

    val at = target ?: position
    /** OK skips the opening while this shows. */
    val offerIntro = target == null && !introDone && intro?.auto == false && intro?.covers(position) == true && shown != Shown.ALL && menu == null && error == null
    val left = duration - at
    val offerNext = next != null && next.auto && !nextDismissed && playing && target == null && duration > 120_000 && left in 1..15_000 && menu == null && error == null
    LaunchedEffect(offerNext) {
        if (!offerNext) {
            if (shown != Shown.ALL && error == null) runCatching { surface.requestFocus() }
            return@LaunchedEffect
        }
        shown = Shown.NONE
        delay(80)
        runCatching { nextFocus.requestFocus() }
    }

    fun back() {
        when {
            menu != null -> closeMenu()
            offerNext -> nextDismissed = true
            offerIntro -> introDone = true
            shown == Shown.ALL && playing && error == null && !video.audio -> shown = Shown.NONE
            else -> exit()
        }
    }
    BackHandler { back() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                if (error != null) return@onPreviewKeyEvent false
                // Left to itself, a focused button uses up the first press.
                if (event.key == Key.Back) {
                    if (event.type == KeyEventType.KeyUp) back()
                    return@onPreviewKeyEvent true
                }
                val action: () -> Unit = when (event.key) {
                    Key.MediaPlayPause -> ::togglePlay
                    Key.MediaPlay -> ({ player.play(); show(Shown.BAR) })
                    Key.MediaPause -> ({ player.pause(); show(Shown.ALL) })
                    Key.MediaFastForward, Key.MediaSkipForward -> ({ skip(10_000) })
                    Key.MediaRewind, Key.MediaSkipBackward -> ({ skip(-10_000) })
                    Key.MediaNext -> ({ if (next != null) onNext() })
                    Key.MediaPrevious -> ({ onPrevious?.invoke() })
                    Key.MediaStop -> ({ exit() })
                    else -> {
                        lastInput++
                        return@onPreviewKeyEvent false
                    }
                }
                if (event.type == KeyEventType.KeyDown) action()
                true
            },
    ) {
        if (video.audio) {
            Column(
                Modifier.fillMaxSize().background(TvColors.Night).padding(bottom = 130.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    Modifier.size(220.dp).clip(RoundedCornerShape(24.dp)).background(TvColors.Haze),
                    contentAlignment = Alignment.Center,
                ) {
                    TvIcon(R.drawable.ic_audio, 80.dp, TvColors.Ash)
                    video.cover?.let { TelegramImage(it.posterFileId, it.miniThumb, Modifier.fillMaxSize()) }
                }
            }
        } else {
            AndroidView(
                factory = {
                    PlayerView(it).apply {
                        useController = false
                        isFocusable = false
                        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                        this.player = player
                    }
                },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Invisible target that holds focus while watching.
        Box(
            Modifier
                .fillMaxSize()
                .focusRequester(surface)
                .focusProperties { canFocus = shown != Shown.ALL && menu == null && !offerNext }
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    val repeats = event.nativeKeyEvent.repeatCount
                    when (event.key) {
                        Key.DirectionCenter, Key.Enter, Key.Spacebar -> if (repeats == 0) { if (offerIntro) skipIntro() else togglePlay() }
                        Key.DirectionLeft -> step(-1, repeats)
                        Key.DirectionRight -> step(1, repeats)
                        Key.DirectionUp, Key.DirectionDown -> show(Shown.ALL)
                        else -> return@onKeyEvent false
                    }
                    true
                }
                .focusable(),
        )

        AnimatedVisibility(shown != Shown.NONE && error == null, Modifier.fillMaxSize(), enter = fadeIn(tween(160)), exit = fadeOut(tween(260))) {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0.45f to Color.Transparent, 0.72f to Color.Black.copy(alpha = 0.55f), 1f to Color.Black.copy(alpha = 0.92f),
                    ),
                ),
            )
        }

        if (buffering && error == null) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Spinner(size = 56.dp)
                if (slow) {
                    Text(
                        if (version < video.versions.lastIndex) "Loading slowly. A lower quality may help." else "Loading slowly",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }

        AnimatedVisibility(
            skipped != 0L, Modifier.align(if (skipped < 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 110.dp),
            enter = fadeIn(tween(90)), exit = fadeOut(tween(200)),
        ) {
            // Keeps its number while it fades.
            var last by remember { mutableLongStateOf(skipped) }
            if (skipped != 0L) last = skipped
            SkipMark(last)
        }

        note?.let {
            Text(
                it, Modifier.align(Alignment.TopCenter).padding(top = 30.dp).background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
        }

        AnimatedVisibility(
            shown != Shown.NONE && error == null, Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(160)) + slideInVertically(tween(220)) { it / 6 }, exit = fadeOut(tween(200)) + slideOutVertically(tween(260)) { it / 6 },
        ) {
            Column(Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, bottom = 26.dp)) {
                Text(video.title, style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (video.detail.isNotEmpty()) {
                    Text(video.detail, style = MaterialTheme.typography.bodyLarge, color = TvColors.Text.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Scrubber(at, buffered, duration, ::step, ::togglePlay, Modifier.padding(top = 8.dp).focusProperties { canFocus = shown == Shown.ALL && menu == null })
                Row(Modifier.fillMaxWidth()) {
                    Text(clock(at), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    Text(clock(duration), style = MaterialTheme.typography.labelLarge, color = TvColors.Text.copy(alpha = 0.75f))
                }
                AnimatedVisibility(shown == Shown.ALL, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                    Box(Modifier.fillMaxWidth().padding(top = 6.dp).focusProperties { canFocus = menu == null }.focusGroup()) {
                        Row(
                            Modifier.align(Alignment.Center).padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (onPrevious != null) RoundButton(R.drawable.ic_previous, "Previous episode", onPrevious)
                            RoundButton(R.drawable.ic_replay, "Back 10 seconds", { skip(-10_000) })
                            RoundButton(
                                if (playing) R.drawable.ic_pause else R.drawable.ic_play, if (playing) "Pause" else "Play",
                                ::togglePlay, Modifier.focusRequester(play), 58.dp,
                            )
                            RoundButton(R.drawable.ic_forward, "Forward 10 seconds", { skip(10_000) })
                            if (next != null) RoundButton(R.drawable.ic_next, "Next episode", onNext)
                        }
                        Row(Modifier.align(Alignment.CenterStart), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ChoiceButton(R.drawable.ic_speed, "Speed", speedLabel(speed), { menu = Menu.SPEED }, Modifier.focusRequester(openers.getValue(Menu.SPEED)))
                            if (video.versions.size > 1) {
                                ChoiceButton(
                                    R.drawable.ic_quality, "Quality", video.versions[version].label, { menu = Menu.QUALITY },
                                    Modifier.focusRequester(openers.getValue(Menu.QUALITY)),
                                )
                            }
                            ChoiceButton(
                                R.drawable.ic_sleep, "Sleep timer",
                                when (SleepTimer.choice) { 0 -> if (autoSleep) "Auto" else ""; SleepTimer.EPISODE_END -> "At the end"; else -> "$sleepLeft min" },
                                { menu = Menu.SLEEP }, Modifier.focusRequester(openers.getValue(Menu.SLEEP)),
                            )
                        }
                        Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (tracks.choices(C.TRACK_TYPE_AUDIO).size > 1) {
                                ChoiceButton(
                                    R.drawable.ic_voices, "Audio", if (episodes == null) tracks.current(C.TRACK_TYPE_AUDIO) else "", { menu = Menu.AUDIO },
                                    Modifier.focusRequester(openers.getValue(Menu.AUDIO)),
                                )
                            }
                            if (tracks.choices(C.TRACK_TYPE_TEXT).isNotEmpty()) {
                                ChoiceButton(
                                    R.drawable.ic_captions, "Subtitles", if (episodes == null) tracks.current(C.TRACK_TYPE_TEXT) else "", { menu = Menu.SUBTITLES },
                                    Modifier.focusRequester(openers.getValue(Menu.SUBTITLES)),
                                )
                            }
                            if (episodes != null) {
                                ChoiceButton(R.drawable.ic_intro, "Intro", "", { menu = Menu.INTRO }, Modifier.focusRequester(openers.getValue(Menu.INTRO)))
                            }
                            // The others make do with their icons, so this one has room for its name.
                            if (episodes != null) {
                                ChoiceButton(
                                    R.drawable.ic_series, "", "Episodes", { menu = Menu.EPISODES },
                                    Modifier.focusRequester(openers.getValue(Menu.EPISODES)),
                                )
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            offerNext && shown != Shown.ALL, Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = 40.dp), enter = fadeIn(), exit = fadeOut(),
        ) { next?.let { NextCard(it, (left / 1000 / speed).roundToInt().coerceAtLeast(1), onNext, nextFocus) } }

        AnimatedVisibility(offerIntro, Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = if (shown == Shown.BAR) 130.dp else 44.dp), enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier.background(TvColors.Spot, RoundedCornerShape(50)).padding(horizontal = 20.dp, vertical = 11.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                TvIcon(R.drawable.ic_intro, 22.dp, TvColors.Ink)
                Text("Press OK to skip the intro", style = MaterialTheme.typography.titleSmall, color = TvColors.Ink)
            }
        }

        AnimatedVisibility(
            menu != null, Modifier.align(Alignment.CenterEnd),
            enter = slideInHorizontally(tween(200)) { it }, exit = slideOutHorizontally(tween(180)) { it },
        ) {
            // Stays filled while it slides away.
            var last by remember { mutableStateOf(menu ?: Menu.SPEED) }
            menu?.let { last = it }
            if (last == Menu.EPISODES) episodes?.invoke(menu != null, ::closeMenu) else PlayerMenu(
                last.title,
                when (last) {
                    Menu.SPEED -> SPEEDS.map { MenuRow(if (it == 1f) "Normal" else speedLabel(it), "", it == speed) { changeSpeed(it); closeMenu() } }
                    Menu.QUALITY -> video.versions.mapIndexed { index, it -> MenuRow(it.label, it.detail, index == version) { switchTo(index); closeMenu() } }
                    Menu.AUDIO -> tracks.rows(C.TRACK_TYPE_AUDIO) {
                        player.pick(C.TRACK_TYPE_AUDIO, it)
                        it.language?.let { language -> settings.audioLanguage = language }
                        closeMenu()
                    }
                    Menu.SUBTITLES -> listOf(MenuRow("Off", "", tracks.chosen(C.TRACK_TYPE_TEXT) < 0) {
                        player.pick(C.TRACK_TYPE_TEXT, null)
                        settings.subtitleLanguage = TeleplexSettings.NO_SUBTITLES
                        closeMenu()
                    }) + tracks.rows(C.TRACK_TYPE_TEXT) {
                        player.pick(C.TRACK_TYPE_TEXT, it)
                        settings.subtitleLanguage = it.language.orEmpty()
                        closeMenu()
                    }
                    Menu.SLEEP -> buildList {
                        if (canAutoSleep) {
                            add(MenuRow("Auto", "Asks if you're still there after 3 hours", SleepTimer.choice == 0 && autoSleep) {
                                SleepTimer.clear()
                                autoSleep = true
                                settings[TeleplexSettings.Key.ASK_WATCHING] = true
                                closeMenu()
                            })
                        }
                        add(MenuRow("Off", "", SleepTimer.choice == 0 && !autoSleep) {
                            SleepTimer.clear()
                            if (canAutoSleep) {
                                autoSleep = false
                                settings[TeleplexSettings.Key.ASK_WATCHING] = false
                            }
                            closeMenu()
                        })
                        if (!video.audio) add(MenuRow("End of this video", "", SleepTimer.choice == SleepTimer.EPISODE_END) { SleepTimer.set(SleepTimer.EPISODE_END); closeMenu() })
                        SleepTimer.CHOICES.forEach { add(MenuRow("$it minutes", "", SleepTimer.choice == it) { SleepTimer.set(it); closeMenu() }) }
                    }
                    Menu.INTRO -> buildList {
                        val now = intro
                        if (now?.ready == true) {
                            add(MenuRow("Show a skip button", "", !now.auto) { now.copy(auto = false).let { intro = it; settings.setIntro(video.title, it) }; closeMenu() })
                            add(MenuRow("Skip by itself", "", now.auto) { now.copy(auto = true).let { intro = it; settings.setIntro(video.title, it) }; closeMenu() })
                        }
                        val starts = MenuRow("Starts here", clock(at), false) { mark(IntroMark.START); closeMenu() }
                        val ends = MenuRow("Ends here", clock(at), false) { mark(IntroMark.END); closeMenu() }
                        // What's missing comes first.
                        addAll(if (now == null) listOf(starts) else if (now.ready) listOf(starts, ends) else listOf(ends, starts))
                        if (now != null) add(MenuRow("Forget it", "", false) { mark(IntroMark.FORGET); closeMenu() })
                    }
                    Menu.EPISODES -> emptyList()
                },
                open = menu != null,
            )
        }

        error?.let { message ->
            val retry = remember { FocusRequester() }
            LaunchedEffect(message) { retry.requestFocus() }
            Column(
                Modifier.align(Alignment.Center).widthIn(max = 520.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                TvIcon(R.drawable.ic_error, 44.dp, TvColors.Rose)
                Text(message, style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton("Try again", { error = null; failed.clear(); player.prepare(); player.play() }, Modifier.focusRequester(retry), color = TvColors.Garnet)
                    PillButton("Go back", onExit)
                }
            }
        }
    }
}

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

private fun speedLabel(speed: Float): String = "${speed.toString().removeSuffix(".0")}×"

/** Supported tracks of a type, as (group, index in group). */
private fun Tracks.choices(type: Int): List<Pair<Tracks.Group, Int>> =
    groups.filter { it.type == type }.flatMap { group ->
        (0 until group.length).filter { group.isTrackSupported(it) }.map { group to it }
    }

/** Index of the one that's on, or -1. */
private fun Tracks.chosen(type: Int): Int = choices(type).indexOfFirst { (group, track) -> group.isTrackSelected(track) }

private fun Tracks.name(type: Int, index: Int): String {
    val format = choices(type)[index].let { (group, track) -> group.getTrackFormat(track) }
    return format.language?.takeIf { it != "und" }?.let { Locale.forLanguageTag(it).displayLanguage }?.ifEmpty { null }
        ?: format.label ?: "Track ${index + 1}"
}

private fun Tracks.current(type: Int): String = chosen(type).let { if (it < 0) "Off" else name(type, it) }

private fun Tracks.rows(type: Int, onPick: (Pair<Tracks.Group, Int>) -> Unit): List<MenuRow> = choices(type).mapIndexed { index, choice ->
    val name = name(type, index)
    val label = choice.first.getTrackFormat(choice.second).label.orEmpty()
    MenuRow(name, label.takeIf { it != name }.orEmpty(), index == chosen(type)) { onPick(choice) }
}

private val Pair<Tracks.Group, Int>.language: String? get() = first.getTrackFormat(second).language?.takeIf { it != "und" }

/** Switches to a track, or turns the type off. */
private fun Player.pick(type: Int, choice: Pair<Tracks.Group, Int>?) {
    trackSelectionParameters = trackSelectionParameters.buildUpon().clearOverridesOfType(type).setTrackTypeDisabled(type, choice == null).apply {
        choice?.let { (group, track) -> setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, track)) }
    }.build()
}
