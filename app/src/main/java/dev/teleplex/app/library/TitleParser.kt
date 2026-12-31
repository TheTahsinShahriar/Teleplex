package dev.teleplex.app.library

/** What a file name or caption says about a video. */
data class ParsedName(
    val title: String,
    val year: Int = 0,
    val season: Int = 0,
    /** 0 when this isn't an episode. */
    val episode: Int = 0,
    val episodeName: String = "",
    val quality: String = "",
) {
    val isEpisode: Boolean get() = episode > 0
    /** Whether anything besides the words themselves suggests a film or show. */
    val confident: Boolean get() = isEpisode || year > 0 || quality.isNotEmpty()
}

/** Reads names like "The.Show.S02E05.1080p.WEB-DL.mkv" the way a person would. */
object TitleParser {

    /** The best reading of a message's file name and caption; the chat's name fills in a missing show title. */
    fun parse(fileName: String, caption: String, chatTitle: String = ""): ParsedName? {
        val lines = caption.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(3).toList()
        val readings = (listOf(fileName.withoutExtension()) + lines).map(::read)
        val best = readings.withIndex().maxWithOrNull(
            compareBy<IndexedValue<ParsedName>> { it.value.score() }.thenByDescending { it.index },
        )?.value ?: return null
        val named = if (best.title.isNotEmpty()) best
        else best.copy(
            title = readings.firstOrNull { it.title.isNotEmpty() && !it.isEpisode }?.title
                ?: read(chatTitle).title.takeIf { best.isEpisode }.orEmpty(),
        )
        if (named.title.isEmpty()) return null
        return named.copy(
            year = if (named.year > 0) named.year else readings.firstOrNull { sameTitle(it.title, named.title) && it.year > 0 }?.year ?: 0,
            quality = named.quality.ifEmpty { readings.firstOrNull { it.quality.isNotEmpty() }?.quality.orEmpty() },
        )
    }

    private fun ParsedName.score(): Int =
        (if (isEpisode) 8 else 0) + (if (title.isNotEmpty()) 4 else 0) + (if (year > 0) 2 else 0) + (if (quality.isNotEmpty()) 1 else 0)

    internal fun read(raw: String): ParsedName {
        val grouped = raw.trimStart().startsWith("[")
        val text = raw
            .replace(LINKS, " ")
            .replace(LEADING_TAGS, "")
            .replace('_', ' ')
            // Dots separate words in file names, but "2.0" and "Dr. No" keep theirs.
            .let { if (it.count { c -> c == '.' } > 1 || ' ' !in it) it.replace(DOTS, " ") else it }
            .replace(SPACES, " ")
            .trim()
            .replace(LABEL, "")

        val noise = NOISE.find(text)
        val end = noise?.range?.first ?: text.length
        var season = 0
        var episode = 0
        var marker: MatchResult? = null
        SEASON_EPISODE.find(text)?.let { marker = it; season = it.number(1); episode = it.number(2) }
        if (marker == null) CROSS.find(text)?.let { marker = it; season = it.number(1); episode = it.number(2) }
        if (marker == null) EPISODE.find(text)?.let { marker = it; season = 1; episode = it.number(1) }
        if (marker == null && grouped) DASH.find(text)?.let { marker = it; season = 1; episode = it.number(1) }

        val markerStart = marker?.range?.first ?: text.length
        val limit = minOf(end, markerStart)
        // The last year wins ("Blade Runner 2049 2017"), and one that opens the name is the name ("1917").
        val year = YEAR.findAll(text).lastOrNull { it.range.first > 0 && it.range.last < limit && it.range.first.let { at -> text.substring(0, at).any(Char::isLetterOrDigit) } }
        val title = clean(text.substring(0, minOf(limit, year?.range?.first ?: limit)))
        val name = marker?.let { m ->
            val from = m.range.last + 1
            if (from < end) clean(text.substring(from, end).replace(BRACKETS, " ").replace(YEAR, " ")) else ""
        }.orEmpty()
        val quality = QUALITY.find(text)?.value?.lowercase()?.let { if (it == "2160p" || it == "4k" || it == "uhd") "4K" else it }.orEmpty()
        return ParsedName(
            title = if (isJunk(title, year != null || marker != null || quality.isNotEmpty())) "" else recase(title),
            year = year?.value?.toInt() ?: 0,
            season = season,
            episode = if (marker != null) episode.coerceAtLeast(1) else 0,
            episodeName = name.takeIf { it.count(Char::isLetter) >= 3 }.orEmpty(),
            quality = quality,
        )
    }

    private fun MatchResult.number(group: Int) = groupValues[group].toIntOrNull() ?: 0

    private fun clean(part: String): String {
        val trimmed = part.replace(EMPTY_BRACKETS, " ").replace(SPACES, " ")
            .trim { !it.isLetterOrDigit() && !it.isMark() && it !in "()!?" }
        // An opening bracket left behind by a cut, as in "Dune (".
        return (if (trimmed.count { it == '(' } > trimmed.count { it == ')' }) trimmed.substringBeforeLast('(') else trimmed)
            .trim().trimStart(')').trimEnd('-', ' ')
    }

    private fun isJunk(title: String, hasMarkers: Boolean): Boolean {
        val words = title.lowercase()
        if (words.isEmpty() || GENERIC.matches(words) || HASH.matches(words)) return true
        return words.none(Char::isLetter) && (!hasMarkers || words.count(Char::isDigit) > 4)
    }

    /** "THE SHOW" and "the show" both read better as "The Show". */
    private fun recase(title: String): String {
        val letters = title.filter(Char::isLetter)
        val shout = letters.length > 4 && letters.all { !it.isLowerCase() } && letters.any(Char::isUpperCase)
        val whisper = letters.isNotEmpty() && letters.all { it.isLowerCase() }
        if (!shout && !whisper) return title
        return title.lowercase().split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
    }

    private fun String.withoutExtension(): String {
        val dot = lastIndexOf('.')
        return if (dot > 0 && length - dot in 3..5 && substring(dot + 1).lowercase() in EXTENSIONS) substring(0, dot) else this
    }

    private val EXTENSIONS = setOf("mkv", "mp4", "avi", "webm", "mov", "ts", "m4v", "mpg", "mpeg", "wmv", "flv", "m2ts", "3gp")
    private val LINKS = Regex("""(?i)https?://\S+|\bwww\.\S+|\bt\.me/\S+|@\w{3,}(?=[\s)\]]|$)|@[A-Za-z0-9]{3,}|#\w+""")
    private val LEADING_TAGS = Regex("""^\s*(?:[\[【][^\]】]*[\]】]\s*)+""")
    private val LABEL = Regex("""(?i)^\P{L}*(?:title|movie|film|name|series|show)\s*[:：]\s*""")
    private val DOTS = Regex("""\.(?!\d(?!\d))|(?<=\D)\.""")
    private val SPACES = Regex("""\s+""")
    private val BRACKETS = Regex("""\[[^\]]*]|\([^)]*\)""")
    private val EMPTY_BRACKETS = Regex("""\(\s*\)|\[\s*]""")
    private val SEASON_EPISODE = Regex("""(?i)(?<![\p{L}\d])S(?:eason|eries)?[\s.]?(\d{1,2})[\s,.\-–|]{0,3}E(?:p(?:isode)?)?[\s.\-]{0,2}(\d{1,4})(?!\d)""")
    private val CROSS = Regex("""(?i)(?<![\p{L}\d])(\d{1,2})x(\d{2,3})(?!\d)""")
    private val EPISODE = Regex("""(?i)(?<![\p{L}\d])(?:(?:episode|ep)[\s.\-#]{0,2}|E(?=\d{2}))(\d{1,4})(?!\d)""")
    private val DASH = Regex("""\s[-–]\s(\d{1,4})(?:v\d)?(?=\s|$|\[|\()""")
    private val YEAR = Regex("""(?<!\d)(?:19[2-9]\d|20[0-4]\d)(?![\dp])""")
    private val QUALITY = Regex("""(?i)(?<![\p{L}\d])(?:(?:240|360|480|540|576|720|1080|1440|2160)p|4k|uhd)(?![\p{L}\d])""")
    private val NOISE = Regex(
        """(?i)(?<![\p{L}\d])(?:\d{3,4}[pi]|4k|uhd|blu-?ray|b[dr]-?rip|web-?(?:dl|rip)|web dl|hd-?(?:tv|rip|cam|ts)|dvd-?(?:rip|scr)?|""" +
            """x ?26[45]|h ?26[45]|hevc|10bit|aac|e?ac3|dts|remux|repack|e-?subs?|dual audio|\d+(?:\.\d+)? ?[mg]b)(?![\p{L}\d])""",
    )
    private val GENERIC = Regex(
        """(?:vid|img|video|movie|film|document|file|doc|whatsapp video|screen ?recording|screenrecorder|pxl|mvi|dji|gopr|telegram|untitled|sample|trailer|record)(?:[\s\d\-()at:.]|am|pm|wa)*""",
    )
    private val HASH = Regex("""[0-9a-f]{12,}""")
}

internal fun Char.isMark(): Boolean = category == CharCategory.NON_SPACING_MARK || category == CharCategory.COMBINING_SPACING_MARK

/** Letters and digits only, so punctuation, case and "&" don't split a title in two. */
internal fun titleKey(title: String): String = title.lowercase().replace("&", "and")
    .filter { it.isLetterOrDigit() || it.isMark() }

private fun sameTitle(a: String, b: String) = titleKey(a) == titleKey(b)
