package dev.teleplex.app.library

import dev.teleplex.app.telegram.MOVIE_MIN_SECONDS
import dev.teleplex.app.ui.media.MediaItem
import dev.teleplex.app.ui.media.MediaKind
import dev.teleplex.app.ui.media.MiniThumb
import dev.teleplex.app.ui.media.formatSize

/** A video found in Telegram. Message ids are stable; TDLib's file ids are not, so none are kept. */
data class VideoFile(
    val chatId: Long,
    val messageId: Long,
    val chatTitle: String,
    val fileName: String,
    val caption: String,
    val durationSec: Int,
    val sizeBytes: Long,
    val dateSec: Int,
    val height: Int = 0,
    val mini: MiniThumb? = null,
) {
    /** Same key the player uses, so saved positions are shared with the Media screen. */
    val key: String get() = "$chatId:$messageId"
    val parsed: ParsedName? by lazy { TitleParser.parse(fileName, caption, chatTitle) }

    val quality: String get() = parsed?.quality?.ifEmpty { null } ?: when {
        height >= 2000 -> "4K"
        height >= 1000 -> "1080p"
        height >= 700 -> "720p"
        height > 0 -> "${height}p"
        else -> ""
    }

    /** Languages the file name gives, since copies of a film can differ in it. */
    val language: String by lazy {
        val title = Stem(parsed?.title.orEmpty()).words
        (Stem.words(fileName) - title.toSet()).mapNotNull { Stem.LANGUAGES[it] }.distinct().take(3).joinToString(" and ")
    }

    /** "Hindi | 1.4 GB | Film club" */
    val details: String get() = piped(language, formatSize(sizeBytes), chatTitle)
}

/** A picture in Telegram that belongs to a title. */
data class Art(val chatId: Long, val messageId: Long, val mini: MiniThumb?, val portrait: Boolean)

data class Episode(val season: Int, val number: Int, val name: String, val files: List<VideoFile>)

/** A film or a show, with every copy of it that was found. */
data class Title(
    val key: String,
    val name: String,
    val year: Int,
    /** Copies of a film, best first. Empty for a show. */
    val files: List<VideoFile> = emptyList(),
    /** In order. Empty for a film. */
    val episodes: List<Episode> = emptyList(),
    /** A long video that doesn't look like a film: a recording, a lecture, a match. */
    val other: Boolean = false,
    val hidden: Boolean = false,
    /** Chosen by hand, for "only show titles I pick". */
    val picked: Boolean = false,
    /** Name of the person's own cover in [Covers]. */
    val cover: String = "",
    /** Name of its logo in [Covers]: the show's name as a see-through picture. */
    val logo: String = "",
    val art: Art? = null,
    /** Names this was detected under, which is what a rename or hide applies to. */
    val detected: Set<String> = emptySet(),
) {
    val isSeries: Boolean get() = episodes.isNotEmpty()
    val allFiles: List<VideoFile> by lazy { files + episodes.flatMap { it.files } }
    val addedSec: Int by lazy { allFiles.maxOf { it.dateSec } }
    val seasons: List<Int> by lazy { episodes.map { it.season }.distinct() }
    /** Shown when there's no poster. */
    val still: VideoFile get() = allFiles.first()
}

/** What the person changed about a detected title. */
data class Edit(val name: String = "", val hidden: Boolean = false, val picked: Boolean = false, val cover: String = "", val logo: String = "")

enum class Sort(val label: String) { ADDED("Latest"), NAME("A to Z"), YEAR("Year") }

fun List<Title>.sortedBy(sort: Sort): List<Title> = when (sort) {
    Sort.ADDED -> sortedByDescending { it.addedSec }
    // "The Long Thaw" files under L, as on a shelf.
    Sort.NAME -> sortedBy { it.name.lowercase().removePrefix("the ").trim() }
    Sort.YEAR -> sortedWith(compareByDescending<Title> { it.year }.thenByDescending { it.addedSec })
}

private const val MIN_EPISODE_SECONDS = 120
private const val MIN_EPISODE_BYTES = 15L shl 20

/** Whether a video belongs in the library at all. */
internal fun VideoFile.belongs(): Boolean {
    val name = fileName.lowercase()
    if ("sample" in name && sizeBytes < 150L shl 20 || "trailer" in name && durationSec < 600) return false
    if (parsed?.isEpisode == true && if (durationSec > 0) durationSec >= MIN_EPISODE_SECONDS else sizeBytes >= MIN_EPISODE_BYTES) return true
    return if (durationSec > 0) durationSec >= MOVIE_MIN_SECONDS else sizeBytes >= 300L shl 20
}

internal fun MediaItem.toVideoFile(): VideoFile? =
    if (kind != MediaKind.VIDEO) null
    else VideoFile(chatId, messageId, chatTitle, fileName, caption.take(300), durationSec, sizeBytes, dateSec, height, miniThumb)

private class Named(val file: VideoFile, val detected: String, val name: String, val year: Int, val parsed: ParsedName?)

private val AfterShow = Regex("""^(\s*[-–:|]\s*|\s+(?=\d|(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?\s+\d))""", RegexOption.IGNORE_CASE)

/** "Parineeta December 30" is "December 30" in a show called Parineeta. "Kusum Gets Angry" stays. */
internal fun String.withoutShow(show: String): String {
    if (show.isBlank() || !startsWith(show, ignoreCase = true)) return this
    val rest = drop(show.length)
    if (rest.isBlank()) return ""
    val gap = AfterShow.find(rest) ?: return this
    return rest.drop(gap.value.length)
}

/** Groups files into films and shows, newest first. */
fun buildCatalog(files: Collection<VideoFile>, edits: Map<String, Edit>, art: Map<String, Art>): List<Title> {
    val (episodeFiles, filmFiles) = files.partition { it.parsed?.isEpisode == true }
    val titles = grouped(episodeFiles, edits, shows = true).map { group ->
        val key = group.minOf { titleKey(it.name) }
        val episodes = group.groupBy { it.parsed!!.season to it.parsed.episode }.map { (at, copies) ->
            Episode(
                at.first, at.second,
                copies.firstNotNullOfOrNull { copy -> copy.parsed!!.episodeName.withoutShow(copy.parsed.title).withoutShow(copy.name).ifEmpty { null } }.orEmpty(),
                copies.map { it.file }.ranked(),
            )
        }.sortedWith(compareBy({ if (it.season == 0) Int.MAX_VALUE else it.season }, { it.number }))
        title("s:$key", group, edits, art).copy(episodes = episodes)
    } + grouped(filmFiles, edits, shows = false).flatMap { group ->
        val key = group.minOf { titleKey(it.name).ifEmpty { it.file.key } }
        // Copies without a year belong to the one film of that name, if there is only one.
        val years = group.map { it.year }.filter { it > 0 }.distinct()
        val sets = if (years.size <= 1) listOf(group) else group.groupBy { it.year }.values
        sets.map { set ->
            val year = set.maxOf { it.year }
            title("m:$key:$year", set, edits, art).copy(
                files = set.map { it.file }.ranked(),
                other = set.none { it.parsed?.confident == true || edits[it.detected]?.name?.isNotBlank() == true },
            )
        }
    }
    return titles.sortedByDescending { it.addedSec }
}

/** Files of the same title together, whatever each one calls it. */
private fun grouped(files: List<VideoFile>, edits: Map<String, Edit>, shows: Boolean): Collection<List<Named>> {
    val merged = mergeNames(
        files.filter { !it.parsed?.title.isNullOrEmpty() }.groupBy { it.parsed!!.title }.map { (name, copies) ->
            Spelling(name, copies.mapNotNullTo(HashSet()) { file -> file.parsed!!.year.takeIf { it > 0 } }, copies.size)
        },
        shows,
    )
    fun detected(file: VideoFile) = titleKey(file.parsed?.title.orEmpty()).ifEmpty { file.key }
    fun groupOf(file: VideoFile) = merged[file.parsed?.title]?.ifEmpty { null } ?: detected(file)
    // A rename covers spellings that turned up after it was made.
    val renames = HashMap<String, Pair<String, Int>>()
    files.forEach { file -> edits[detected(file)]?.name?.takeIf { it.isNotBlank() }?.let { renames.getOrPut(groupOf(file)) { splitYear(it) } } }
    return files.map { file ->
        val group = groupOf(file)
        val renamed = edits[detected(file)]?.name?.takeIf { it.isNotBlank() }?.let(::splitYear) ?: renames[group]
        val name = renamed?.first ?: file.parsed?.title ?: "Video from ${file.chatTitle}"
        val named = Named(file, detected(file), name, renamed?.second?.takeIf { it > 0 } ?: file.parsed?.year ?: 0, file.parsed)
        (if (renamed != null) Stem(name).key.ifEmpty { group } else group) to named
    }.groupBy({ it.first }, { it.second }).values
}

private fun title(key: String, group: List<Named>, edits: Map<String, Edit>, art: Map<String, Art>): Title {
    val detected = group.mapTo(mutableSetOf()) { it.detected }
    return Title(
        key = key,
        // The plainest spelling, then the most common.
        name = group.groupingBy { it.name }.eachCount().entries
            .minWith(compareBy<Map.Entry<String, Int>> { Stem(it.key).extras }.thenByDescending { it.value }).key,
        year = group.maxOf { it.year },
        hidden = detected.any { edits[it]?.hidden == true },
        picked = detected.any { edits[it]?.picked == true },
        cover = detected.firstNotNullOfOrNull { edits[it]?.cover?.ifEmpty { null } }.orEmpty(),
        logo = detected.firstNotNullOfOrNull { edits[it]?.logo?.ifEmpty { null } }.orEmpty(),
        art = group.firstNotNullOfOrNull { art[titleKey(it.name)] },
        detected = detected,
    )
}

/** Best copy first; the same file forwarded to several chats counts once. */
private fun List<VideoFile>.ranked(): List<VideoFile> = sortedWith(
    compareByDescending<VideoFile> { quality(it.quality) }.thenByDescending { it.sizeBytes },
).distinctBy { if (it.sizeBytes > 0) it.sizeBytes to it.durationSec else it.key }

private fun quality(label: String): Int = if (label == "4K") 2160 else label.removeSuffix("p").toIntOrNull() ?: 0

/** "Dune (2021)" -> Dune, 2021 */
internal fun splitYear(name: String): Pair<String, Int> {
    val match = Regex("""^(.+?)\s*\((\d{4})\)$""").find(name.trim()) ?: return name.trim() to 0
    return match.groupValues[1] to match.groupValues[2].toInt()
}
