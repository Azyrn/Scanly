package com.skeler.scanely.core.text

private const val FENCE = "---"
private const val OTHER_END = "..."
private val SETTING = Regex("""[A-Za-z_][\w .-]*:(\s.*)?""")

/** The settings a note or web page opens with; the document begins at [end]. */
internal class FrontMatter(val text: String, val end: Int)

/**
 * The YAML between two `---` lines at the very top of [source], as Obsidian, Jekyll and Hugo write it. Read as
 * Markdown its last line would become a heading. Null unless it starts with a setting, since `---` is also a rule.
 */
internal fun frontMatter(source: String): FrontMatter? {
    if (!source.startsWith(FENCE)) return null
    val lines = lineRanges(source)
    if (lines.next().let { source.substring(it).trimEnd() } != FENCE) return null
    var start = -1
    for (range in lines) {
        val line = source.substring(range).trimEnd()
        if (start < 0) {
            if (!SETTING.matches(line)) return null
            start = range.first
        }
        if (line == FENCE || line == OTHER_END) {
            return FrontMatter(source.substring(start, range.first).replace("\r\n", "\n").trimEnd(), range.last + 1)
        }
    }
    return null
}

/** Each line of [source] with its line break, found as they are asked for. */
private fun lineRanges(source: String): Iterator<IntRange> = iterator {
    var from = 0
    while (from < source.length) {
        val to = source.indexOf('\n', from).let { if (it < 0) source.lastIndex else it }
        yield(from..to)
        from = to + 1
    }
}
