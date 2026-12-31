package dev.teleplex.app.ui.stream

import dev.teleplex.app.ui.SidebarClosed
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.R
import dev.teleplex.app.library.DailyShow
import dev.teleplex.app.library.Folder
import dev.teleplex.app.library.LibraryCore
import dev.teleplex.app.library.LibraryState
import dev.teleplex.app.library.Title
import dev.teleplex.app.library.piped
import dev.teleplex.app.telegram.FileStore
import dev.teleplex.app.telegram.TeleplexSettings
import dev.teleplex.app.telegram.TeleplexSettings.Key
import dev.teleplex.app.ui.SidebarState
import dev.teleplex.app.ui.common.LocalFiles
import dev.teleplex.app.ui.common.ProgressLine
import dev.teleplex.app.ui.common.Ring
import dev.teleplex.app.ui.common.Settle
import dev.teleplex.app.ui.common.Spinner
import dev.teleplex.app.ui.common.SpotCard
import dev.teleplex.app.ui.media.formatDuration
import dev.teleplex.app.ui.theme.TvColors
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/** One press away from playing. */
internal class HomeCard(val title: Title, val what: Playable, val daily: Boolean = false, val watched: Boolean = false)

private class HomeRow(val name: String, val cards: List<HomeCard>)

internal fun List<Title>.inside(folder: Folder): List<Title> = filter { title -> title.allFiles.any { it.chatId in folder.chats } }

/** Where the cards' pictures start, from the sidebar. */
private val Edge = 12.dp
private val SpotlightHeight = 430.dp
/** The rows pass below this, so the spotlight is never covered. */
private val ShelvesTop = 262.dp

/** Keeps the focused card at one place and moves the row under it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PinnedRow(content: @Composable () -> Unit) {
    val px = with(LocalDensity.current) { (Edge - Ring).toPx() }
    val spec = remember(px) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - px
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

/** The page itself scrolls a row at a time, by hand. */
@OptIn(ExperimentalFoundationApi::class)
private object RowByRow : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/** The rows of the streaming home: big cards first, then smaller ones. [Spotlight] is above them. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeRows(
    titles: List<Title>,
    today: List<DailyShow>,
    state: LibraryState,
    settings: TeleplexSettings,
    revision: Int,
    onRescan: () -> Unit,
    onFocus: (HomeCard) -> Unit,
    onPlay: (HomeCard, FocusRequester) -> Unit,
    onMore: (Title, FocusRequester) -> Unit,
) {
    val rows = remember(titles, today, revision) {
        val latest = HomeRow("Latest", titles.filter { !it.other }.take(40).map { HomeCard(it, it.latest(settings)) })
        listOfNotNull(
            // What's been watched makes way for what hasn't.
            if (!settings[Key.ROW_TODAY]) null else HomeRow("Today's shows", today.map { show ->
                val what = show.start(settings)
                HomeCard(show.title, what, daily = true, watched = show.watched && what.position(settings) == 0L)
            }.sortedBy { it.watched }),
            if (!settings[Key.ROW_CONTINUE]) null else HomeRow("Continue watching", titles.filter { it.inProgress(settings) }.sortedByDescending { it.playedAt(settings) }.take(20).map { HomeCard(it, it.next(settings)) }),
            latest.takeIf { settings[Key.ROW_LATEST] },
            // An empty Home would look broken, so the last row stays.
        ).filter { it.cards.isNotEmpty() }.ifEmpty { listOf(latest).filter { it.cards.isNotEmpty() } }
    }
    val list = rememberLazyListState()
    var at by rememberSaveable { mutableIntStateOf(0) }
    val entries = remember { List(3) { FocusRequester() } }
    LaunchedEffect(at) { list.animateScrollToItem(at) }
    // Something to look at before the remote gets here, and after a card has changed under it.
    val chosen = remember { mutableIntStateOf(0) }
    LaunchedEffect(rows, at, chosen.intValue) { rows.getOrNull(at)?.cards?.let { cards -> onFocus(cards[chosen.intValue.coerceIn(cards.indices)]) } }
    if (rows.isEmpty()) return Empty(state, settings[Key.RECENT_ONLY], onRescan)

    CompositionLocalProvider(LocalBringIntoViewSpec provides RowByRow) {
        LazyColumn(
            Modifier.fillMaxSize().padding(top = ShelvesTop).focusProperties { onEnter = { runCatching { entries[at.coerceIn(0, maxOf(0, rows.lastIndex))].requestFocus() } } },
            state = list, contentPadding = PaddingValues(bottom = 300.dp),
        ) {
            itemsIndexed(rows, key = { _, row -> row.name }) { index, row ->
                Shelf(row, index == 0, entries[index], settings, onPlay, onMore) { at = index; chosen.intValue = it }
            }
        }
    }
}

/** What has focus on Home: its picture across the top of the screen, melting into black, and its name on the right. */
@Composable
internal fun Spotlight(card: HomeCard?, scanning: Boolean, settings: TeleplexSettings, sidebar: SidebarState, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(card) }
    val library = LocalLibrary.current
    val files = LocalFiles.current
    val made by library.frames.made.collectAsStateWithLifecycle()
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    var before by remember { mutableStateOf<ImageBitmap?>(null) }
    val fade = remember { Animatable(1f) }
    // Waits for the remote to rest, so running along a row doesn't flicker.
    LaunchedEffect(card, made) {
        val now = card ?: return@LaunchedEffect
        if (shown != null && shown != now) delay(180)
        shown = now
        backdrops(now, library, files).collectLatest {
            if (it === picture) {
                // The card changed halfway through the fade, so it still has to finish.
                fade.animateTo(1f, tween(360))
                before = null
                return@collectLatest
            }
            before = picture
            fade.snapTo(0f)
            picture = it
            fade.animateTo(1f, tween(360))
            before = null
        }
    }
    val melt = with(LocalDensity.current) { 230.dp.toPx() }
    val side = remember(melt) {
        Brush.horizontalGradient(0f to TvColors.Panel, 0.22f to TvColors.Panel.copy(alpha = 0.82f), 0.55f to TvColors.Panel.copy(alpha = 0.34f), 1f to Color.Transparent, endX = melt)
    }
    Box(modifier.fillMaxWidth().height(SpotlightHeight)) {
        Canvas(Modifier.fillMaxSize()) {
            val all = IntSize(size.width.toInt(), size.height.toInt())
            before?.let { drawImage(it, dstSize = all) }
            picture?.let { drawImage(it, dstSize = all, alpha = fade.value) }
            // Melts into the sidebar, wherever its edge is.
            translate(left = (SidebarClosed + sidebar.shift).toPx()) { drawRect(side, size = Size(melt, size.height)) }
        }
        AnimatedContent(
            shown, Modifier.align(Alignment.TopEnd), label = "spotlight",
            transitionSpec = {
                (fadeIn(tween(260, 60)) + slideInHorizontally(tween(420, 60, Settle)) { it / 14 }).togetherWith(fadeOut(tween(120))).using(null)
            },
        ) { now ->
            if (now != null) {
                Column(
                    Modifier.height(ShelvesTop).width(470.dp).padding(end = 48.dp, top = 28.dp, bottom = 14.dp),
                    horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Bottom),
                ) {
                    if (now.title.logo.isNotEmpty()) Logo(now.title, Modifier.weight(1f, fill = false).height(124.dp).width(340.dp), Alignment.BottomEnd)
                    else Text(
                        now.title.name, style = MaterialTheme.typography.headlineLarge.copy(shadow = Shadow(Color.Black.copy(alpha = 0.6f), blurRadius = 16f)),
                        textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    val place = now.what.episode?.let { piped(now.title.placeOf(it), it.name) } ?: now.title.facts()
                    Text(place, style = MaterialTheme.typography.bodyLarge.copy(shadow = Shadow(Color.Black, blurRadius = 12f)), color = TvColors.Text.copy(alpha = 0.9f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val at = now.what.position(settings)
                    val left = now.what.file.durationSec / 60 - (at / 60_000).toInt()
                    if (at > 0 && left > 0) Text("$left min left", style = MaterialTheme.typography.bodyLarge, color = TvColors.Rose)
                }
            }
        }
        Row(
            Modifier.padding(start = 84.dp, top = 30.dp).height(38.dp).graphicsLayer { translationX = sidebar.shift.toPx() },
            horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(painterResource(R.drawable.logo), null, Modifier.width(28.dp))
            Text("Teleplex", style = MaterialTheme.typography.titleMedium)
            if (scanning) {
                Spinner(Modifier.padding(start = 12.dp), 16.dp)
                Text("Looking for new titles", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** The best picture there is right away, then a better one if it has to be fetched. */
private fun backdrops(card: HomeCard, library: LibraryCore, files: FileStore?): Flow<ImageBitmap> = flow {
    val file = card.what.file
    val cover = card.title.cover
    val own = if (cover.isEmpty()) null else withContext(Dispatchers.IO) { library.covers.file(cover).takeIf { !library.covers.portrait(cover) } }
    val frame = own ?: if (library.settings[Key.SHARP_STILLS]) withContext(Dispatchers.IO) { library.frames.get(file) } else null
    frame?.let { Backdrop.of(it) }?.let {
        emit(it)
        return@flow
    }
    file.mini?.let { Backdrop.of("mini ${file.key}", it.bytes) }?.let { emit(it) }
    val poster = library.resolve(file.chatId, file.messageId)?.posterFileId ?: 0
    files?.path(poster)?.let { Backdrop.of(File(it)) }?.let { emit(it) }
}

@Composable
private fun Shelf(
    row: HomeRow,
    big: Boolean,
    entry: FocusRequester,
    settings: TeleplexSettings,
    onPlay: (HomeCard, FocusRequester) -> Unit,
    onMore: (Title, FocusRequester) -> Unit,
    onFocus: (Int) -> Unit,
) {
    // Saved here because focusRestorer forgets rows that scrolled away.
    var last by rememberSaveable { mutableIntStateOf(0) }
    var active by remember { mutableStateOf(false) }
    val width = if (big) 228.dp else 196.dp
    Column(Modifier.onFocusChanged { active = it.hasFocus }.padding(top = if (big) 0.dp else 20.dp)) {
        Text(
            row.name, Modifier.padding(start = Edge, bottom = 8.dp), style = MaterialTheme.typography.titleSmall,
            color = if (active) TvColors.Text else TvColors.TextQuiet,
        )
        PinnedRow {
            LazyRow(
                Modifier.focusProperties { onEnter = { runCatching { entry.requestFocus() } } },
                // Room at the end, so the last card can reach the front too.
                contentPadding = PaddingValues(start = Edge - Ring, end = 520.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // A watched card counts as another one, so the remote stays put while it moves to the end.
                itemsIndexed(row.cards, key = { _, card -> "${card.title.key} ${card.watched}" }) { index, card ->
                    VideoCard(
                        card, width, big, settings, onPlay, onMore,
                        (if (index == last.coerceAtMost(row.cards.lastIndex)) Modifier.focusRequester(entry) else Modifier)
                            .onFocusChanged {
                                if (it.isFocused) {
                                    last = index
                                    onFocus(index)
                                }
                            },
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoCard(
    card: HomeCard,
    width: Dp,
    big: Boolean,
    settings: TeleplexSettings,
    onPlay: (HomeCard, FocusRequester) -> Unit,
    onMore: (Title, FocusRequester) -> Unit,
    modifier: Modifier,
) {
    val self = remember { FocusRequester() }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val file = card.what.file
    val progress = card.what.progress(settings)
    Column(Modifier.width(width + Ring * 2)) {
        SpotCard({ onPlay(card, self) }, { onMore(card.title, self) }, modifier.focusRequester(self), interaction) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
                CardPicture(card.title, file, Modifier.fillMaxSize().alpha(if (card.watched) 0.4f else 1f))
                val length = formatDuration(file.durationSec)
                if (length.isNotEmpty()) {
                    Text(
                        length,
                        Modifier.align(Alignment.BottomEnd).padding(end = 7.dp, bottom = if (progress > 0f) 14.dp else 7.dp)
                            .background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                if (progress > 0f) ProgressLine(progress, Modifier.align(Alignment.BottomCenter).padding(horizontal = 7.dp, vertical = 6.dp), TvColors.GarnetBright)
            }
        }
        Column(Modifier.padding(start = Ring, end = Ring, top = 7.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                card.title.name, style = if (big) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
                color = if (focused) TvColors.Text else TvColors.TextQuiet, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                card.what.episode?.let { piped(card.title.shortOf(it), it.name) } ?: file.chatTitle,
                style = MaterialTheme.typography.bodySmall, color = TvColors.TextQuiet, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (card.daily && !card.watched && progress == 0f && System.currentTimeMillis() / 1000 - file.dateSec < 24 * 3600) {
                    Text(
                        "New", Modifier.background(TvColors.Garnet, RoundedCornerShape(3.dp)).padding(horizontal = 5.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (file.quality.isNotEmpty()) {
                    Text(
                        file.quality, Modifier.background(TvColors.Haze, RoundedCornerShape(3.dp)).padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.bodySmall, color = TvColors.TextQuiet,
                    )
                }
                Text(if (card.watched) "Watched. No new one yet" else ago(file.dateSec), style = MaterialTheme.typography.bodySmall, color = TvColors.TextQuiet, maxLines = 1)
            }
        }
    }
}
