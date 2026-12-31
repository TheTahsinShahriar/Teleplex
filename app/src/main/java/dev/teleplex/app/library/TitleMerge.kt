package dev.teleplex.app.library

import java.text.Normalizer

/** A name without the parts that vary between uploads of the same thing. */
internal class Stem(name: String) {
    /** The words that name it. */
    val words: List<String>
    /** Languages named at the end, as in "Dune Hindi Dubbed". */
    val languages: Set<String>
    /** How many words at the end say nothing about which title it is. */
    val extras: Int
    val key: String

    init {
        val all = words(name)
        var end = all.size
        while (end > 1 && (all[end - 1] in EXTRAS || all[end - 1] in LANGUAGES)) end--
        languages = all.drop(end).mapNotNullTo(sortedSetOf()) { LANGUAGES[it] }
        extras = all.size - end
        words = all.take(end)
        val kept = if (words.size > 1 && words[0] in ARTICLES) words.drop(1) else words
        val joined = kept.mapIndexed { at, word -> if (at > 0) ROMAN[word] ?: word else word }.joinToString("")
        // Spellings from other scripts double letters freely: "Anupama", "Anupamaa".
        key = if (joined.length < 6) joined
        else joined.filterIndexed { at, c -> at == 0 || c.isDigit() || c != joined[at - 1] }
    }

    companion object {
        private val ARTICLES = setOf("the", "a", "an")
        private val ROMAN = mapOf("ii" to "2", "iii" to "3", "iv" to "4", "vi" to "6", "vii" to "7", "viii" to "8", "ix" to "9")
        private val EXTRAS = setOf(
            "dubbed", "dub", "dual", "multi", "audio", "subbed", "sub", "subs", "esub", "esubs", "subtitle", "subtitles", "org",
            "uncut", "unrated", "extended", "remastered", "proper", "complete", "full", "movie", "episode", "episodes",
            "today", "webseries", "serial", "hd", "fhd", "hq", "netflix", "nf", "amzn", "hotstar", "zee5", "hoichoi",
        )
        val LANGUAGES = listOf(
            "Hindi", "Bangla", "English", "Tamil", "Telugu", "Malayalam", "Kannada", "Marathi", "Punjabi", "Urdu", "Turkish",
            "Korean", "Japanese", "Chinese", "Spanish", "French", "Arabic",
        ).associateBy { it.lowercase() } + mapOf("bengali" to "Bangla", "eng" to "English", "বাংলা" to "Bangla", "हिन्दी" to "Hindi")
            .mapKeys { Normalizer.normalize(it.key, Normalizer.Form.NFD) }

        fun words(text: String): List<String> = buildString {
            for (c in Normalizer.normalize(text.replace("&", " and "), Normalizer.Form.NFD)) when {
                c in '\u0300'..'\u036f' || c == '\'' || c == '’' -> Unit
                c.isDigit() -> append(c.digitToInt())
                c.isLetter() || c.isMark() -> append(c.lowercaseChar())
                // Joiners shape Bengali letters without separating them.
                c == '\u200c' || c == '\u200d' -> Unit
                else -> append(' ')
            }
        }.split(' ').filter { it.isNotEmpty() }
    }
}

/** A detected name, with the years its files give (none if unknown) and how many files carry it. */
internal class Spelling(val name: String, val years: Set<Int>, val count: Int)

/** Gives names that mean the same title the same group. */
internal fun mergeNames(spellings: Collection<Spelling>, shows: Boolean): Map<String, String> {
    val stems = spellings.associate { it.name to Stem(it.name) }
    // A dubbed film is the same film, but "Quiz Night Tamil" and "Quiz Night Telugu" are two shows.
    val split = if (!shows) emptySet() else stems.values.groupBy { it.key }
        .filterValues { group -> group.mapNotNullTo(HashSet()) { it.languages.ifEmpty { null } }.size > 1 }.keys
    fun key(stem: Stem) = if (stem.key in split) stem.key + stem.languages.joinToString("") { "/$it" } else stem.key

    val groups = LinkedHashMap<String, Int>()
    val years = HashMap<String, MutableSet<Int>>()
    for (spelling in spellings) {
        val key = key(stems.getValue(spelling.name))
        groups[key] = (groups[key] ?: 0) + spelling.count
        years.getOrPut(key, ::HashSet) += spelling.years
    }
    // Rarer spellings join the most common one they're a typo away from.
    val leads = HashMap<Char, MutableList<String>>()
    val joined = HashMap<String, String>()
    for (key in groups.keys.sortedWith(compareByDescending<String> { groups[it] }.thenBy { it })) {
        val first = key.firstOrNull() ?: continue
        val near = leads.getOrPut(first, ::ArrayList)
        val lead = near.firstOrNull { typo(it, key) && (shows || years.getValue(it).any(years.getValue(key)::contains)) }
        joined[key] = lead ?: key.also(near::add)
    }
    return stems.mapValues { (_, stem) -> key(stem).let { joined[it] ?: it } }
}

/** Whether two long names differ by a slip of spelling. Numbers must match: "Part 2" isn't "Part 3". */
internal fun typo(a: String, b: String): Boolean {
    val short = minOf(a.length, b.length)
    val allowed = if (short >= 16) 2 else if (short >= 10) 1 else return false
    if (kotlin.math.abs(a.length - b.length) > allowed || '/' in a || '/' in b) return false
    // "Predator" and "Predators" are different films.
    if (a == b + "s" || b == a + "s") return false
    if (a.filter(Char::isDigit) != b.filter(Char::isDigit)) return false
    var row = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val next = IntArray(b.length + 1)
        next[0] = i
        for (j in 1..b.length) next[j] = minOf(next[j - 1] + 1, row[j] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        if (next.min() > allowed) return false
        row = next
    }
    return row[b.length] <= allowed
}
