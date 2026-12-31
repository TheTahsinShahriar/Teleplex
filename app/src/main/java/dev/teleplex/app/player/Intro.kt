package dev.teleplex.app.player

/** Where a show's opening is, the same for every episode. [end] is 0 while only the start is marked. */
data class Intro(val start: Long, val end: Long = 0, val auto: Boolean = false) {
    val ready: Boolean get() = end > start

    /** Whether to offer a way past it. */
    fun covers(position: Long): Boolean = ready && position in start until end - 1_500

    /** Playback just ran into it. Going back into it by hand lands later, so then it can be watched. */
    fun begins(position: Long): Boolean = ready && position in start until minOf(start + 2_000, end)

    override fun toString() = "$start,$end,$auto"

    companion object {
        /** Longer than this is a slip of the hand. */
        const val LONGEST_MS = 10 * 60_000L

        fun parse(text: String): Intro? {
            val parts = text.split(',')
            if (parts.size != 3) return null
            return Intro(parts[0].toLongOrNull() ?: return null, parts[1].toLongOrNull() ?: return null, parts[2].toBoolean())
        }
    }
}

/** What can be done about the opening, from the player or the phone. */
enum class IntroMark { START, END, FORGET }

/** The marks after [mark] at [position], or null when that makes no sense. */
fun Intro?.marked(mark: IntroMark, position: Long): Intro? = when (mark) {
    IntroMark.START -> Intro(position, auto = this?.auto == true)
    IntroMark.END -> this?.takeIf { position - it.start in 2_000..Intro.LONGEST_MS }?.copy(end = position)
    IntroMark.FORGET -> null
}
