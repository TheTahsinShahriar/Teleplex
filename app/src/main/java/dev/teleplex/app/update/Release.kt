package dev.teleplex.app.update

/** A published version of the app. */
data class Release(val version: String, val code: Int, val notes: String, val url: String, val size: Long, val sha256: String)

/** "v1.2.3" as the version code the release workflow gives it, or 0 when it isn't a version. */
internal fun versionCode(tag: String): Int {
    val parts = Regex("v?(\\d{1,4})\\.(\\d{1,2})\\.(\\d{1,2})").matchEntire(tag.trim())?.groupValues?.drop(1)?.map(String::toInt) ?: return 0
    return parts[0] * 10_000 + parts[1] * 100 + parts[2]
}

/** Release notes without Markdown and links, short enough for a TV. */
internal fun plainNotes(body: String): String = body.lines()
    .map { it.trim() }
    .filterNot { it.isEmpty() || it.startsWith("**Full Changelog") || it.startsWith("<!--") || it.startsWith("## What's Changed") }
    .map { line ->
        line.replace(Regex("^#+\\s*"), "").replace(Regex("^[*-]\\s+"), "• ").replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
            .replace(Regex(" by @\\S+( in \\S+)?$"), "").replace("**", "").replace("`", "")
    }
    .take(8).joinToString("\n").take(600)
