package dev.teleplex.app.ui.media

import dev.teleplex.app.ui.common.enterAt
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.teleplex.app.R
import dev.teleplex.app.telegram.MediaSource
import dev.teleplex.app.telegram.Shelf
import dev.teleplex.app.ui.common.LampSurface
import dev.teleplex.app.ui.common.PillButton
import dev.teleplex.app.ui.common.Spinner
import dev.teleplex.app.ui.common.Tab
import dev.teleplex.app.ui.common.TelegramImage
import dev.teleplex.app.ui.common.TvIcon
import dev.teleplex.app.ui.common.TvTextField
import dev.teleplex.app.ui.common.quiet
import dev.teleplex.app.ui.theme.TvColors

@get:DrawableRes
val MediaKind.icon: Int
    get() = when (this) {
        MediaKind.VIDEO -> R.drawable.ic_media
        MediaKind.PHOTO -> R.drawable.ic_photo
        MediaKind.AUDIO -> R.drawable.ic_audio
        MediaKind.FILE -> R.drawable.ic_file
        MediaKind.LINK -> R.drawable.ic_link
    }

/** Everything shared in the account's chats, as shelves; one category or a search shows a grid. */
@Composable
fun MediaScreen(
    source: MediaSource,
    sharpPreviews: Boolean,
    onOpen: (items: List<MediaItem>, index: Int, returnTo: FocusRequester) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shelves by source.shelves.collectAsStateWithLifecycle()
    val results by source.results.collectAsStateWithLifecycle()
    var category by rememberSaveable { mutableStateOf<MediaCategory?>(null) }
    var query by rememberSaveable { mutableStateOf("") }

    val searchField = remember { FocusRequester() }
    val tabs = remember { FocusRequester() }

    LaunchedEffect(Unit) { source.load() }
    val clear = {
        query = ""
        source.clearSearch()
    }
    BackHandler(enabled = results != null || category != null) {
        // The focused card is about to go; without this, focus would fall to the side rail.
        runCatching { (if (results != null) searchField else tabs).requestFocus() }
        if (results != null) clear() else category = null
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 40.dp, top = 24.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvTextField(
                query,
                { query = it; if (it.isEmpty()) source.clearSearch() },
                "Search your media",
                Modifier.width(290.dp).focusRequester(searchField),
                icon = R.drawable.ic_search,
                action = ImeAction.Search,
                onAction = { source.search(query, category) },
            )
            val chosen = remember { FocusRequester() }
            LazyRow(
                Modifier.weight(1f).focusRequester(tabs).enterAt(chosen),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(listOf<MediaCategory?>(null) + MediaCategory.entries) { entry ->
                    Tab(entry?.label ?: "All", entry == category, chosen) {
                        category = entry
                        if (results != null) source.search(query, entry)
                    }
                }
            }
        }
        val found = results
        val only = category
        when {
            found != null -> ShelfGrid(
                found, "Nothing found for “${query.trim()}”.", sharpPreviews,
                onMore = source::moreResults,
                onRetry = { source.search(query, only) },
                onOpen = onOpen,
            )
            only != null -> ShelfGrid(
                shelves[only] ?: Shelf(loading = true),
                "No ${only.label.lowercase()} in your chats yet.", sharpPreviews,
                onMore = { source.loadMore(only) },
                onRetry = source::load,
                onOpen = onOpen,
            )
            else -> Shelves(shelves, source, sharpPreviews, onOpen)
        }
    }
}

@Composable
private fun Shelves(
    shelves: Map<MediaCategory, Shelf>,
    source: MediaSource,
    sharp: Boolean,
    onOpen: (List<MediaItem>, Int, FocusRequester) -> Unit,
) {
    val filled = MediaCategory.entries.mapNotNull { c -> shelves[c]?.takeIf { it.items.isNotEmpty() }?.let { c to it } }
    if (filled.isEmpty()) {
        when {
            shelves.isEmpty() || shelves.values.any { it.loading } -> Middle { Spinner() }
            shelves.values.any { it.failed } -> Retry(source::load)
            else -> Middle {
                Text(
                    "Videos, photos and files shared in your chats will show up here.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = TvColors.TextQuiet,
                )
            }
        }
        return
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items(filled, key = { it.first }) { (category, shelf) ->
            // focusRestorer forgets rows that scrolled away, so each shelf saves its own place.
            var last by rememberSaveable { mutableIntStateOf(0) }
            val entry = remember { FocusRequester() }
            Column {
                Text(
                    category.label,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 24.dp, bottom = 6.dp),
                )
                LazyRow(
                    Modifier.focusProperties { onEnter = { runCatching { entry.requestFocus() } } },
                    contentPadding = PaddingValues(start = 20.dp, end = 40.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(shelf.items, key = { _, item -> item.key }) { index, item ->
                        if (index >= shelf.items.size - 5) {
                            LaunchedEffect(shelf.items.size) { source.loadMore(category) }
                        }
                        MediaCard(
                            item, sharp, { onOpen(shelf.items, index, it) },
                            Modifier.width(196.dp)
                                .then(if (index == last.coerceAtMost(shelf.items.lastIndex)) Modifier.focusRequester(entry) else Modifier)
                                .onFocusChanged { if (it.hasFocus) last = index },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfGrid(
    shelf: Shelf,
    emptyText: String,
    sharp: Boolean,
    onMore: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (List<MediaItem>, Int, FocusRequester) -> Unit,
) {
    when {
        shelf.items.isNotEmpty() -> LazyVerticalGrid(
            GridCells.Adaptive(180.dp),
            Modifier.fillMaxSize().focusRestorer(),
            contentPadding = PaddingValues(start = 20.dp, end = 40.dp, top = 4.dp, bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(shelf.items, key = { _, item -> item.key }) { index, item ->
                if (index >= shelf.items.size - 8) LaunchedEffect(shelf.items.size) { onMore() }
                MediaCard(item, sharp, { onOpen(shelf.items, index, it) }, Modifier.fillMaxWidth())
            }
        }
        shelf.loading -> Middle { Spinner() }
        shelf.failed -> Retry(onRetry)
        else -> Middle { Text(emptyText, style = MaterialTheme.typography.bodyLarge, color = TvColors.TextQuiet) }
    }
}

@Composable
private fun Middle(content: @Composable () -> Unit) =
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }

@Composable
private fun Retry(onRetry: () -> Unit) = Middle {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Couldn't load your media. Check your connection.", style = MaterialTheme.typography.bodyLarge)
        PillButton("Try again", onRetry)
    }
}

@Composable
private fun MediaCard(item: MediaItem, sharp: Boolean, onClick: (FocusRequester) -> Unit, modifier: Modifier) {
    val self = remember { FocusRequester() }
    LampSurface({ onClick(self) }, modifier.focusRequester(self), color = TvColors.Dusk, ring = true) {
        Column {
            Box(
                Modifier.fillMaxWidth().padding(4.dp).aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(9.dp)).background(TvColors.Haze),
            ) {
                Box(Modifier.align(Alignment.Center)) { TvIcon(item.kind.icon, 34.dp, TvColors.Ash) }
                TelegramImage(if (sharp) item.posterFileId else item.thumbFileId, item.miniThumb, Modifier.fillMaxSize())
                val badge = formatDuration(item.durationSec).ifEmpty {
                    if (item.kind == MediaKind.VIDEO || item.kind == MediaKind.FILE) formatSize(item.sizeBytes) else ""
                }
                if (badge.isNotEmpty()) {
                    Text(
                        badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = TvColors.Text,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                            .background(TvColors.Night.copy(alpha = 0.75f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
            Column(Modifier.padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 8.dp)) {
                Text(item.title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.chatTitle, style = MaterialTheme.typography.labelSmall, color = quiet(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
