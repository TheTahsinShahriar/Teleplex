package dev.teleplex.app.library

/** Puts short facts on one line, the same way everywhere: "Episode 774 | December 30". Empty ones are left out. */
fun piped(vararg facts: String?): String = facts.filterNot { it.isNullOrBlank() }.joinToString(" | ")
