package com.skeler.scanely.core.text

private const val MAX_LABEL = 1000
private const val MAX_PARENTHESES = 32

/** `[^` and `]` around a footnote's label. */
internal const val FOOTNOTE_MARKS = 3
private const val PUNCTUATION = "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~"

internal fun Char.isMarkdownPunctuation(): Boolean = this in PUNCTUATION

/** The parts a link is written from: label, destination, title, and the definition that joins them. */
internal object MarkdownLinks {
    class Part(val text: String, val end: Int)
    class Definition(val label: String, val reference: MdReference, val end: Int)

    /** `[label]` at [start], brackets included in its length but not in its text. */
    fun label(source: CharSequence, start: Int): Part? {
        if (source.getOrNull(start) != '[') return null
        var i = start + 1
        val limit = minOf(source.length, start + MAX_LABEL + 2)
        while (i < limit) {
            when (source[i]) {
                '\\' -> i++
                '[' -> return null
                ']' -> return Part(source.substring(start + 1, i), i + 1)
            }
            i++
        }
        return null
    }

    fun footnoteLabel(source: CharSequence, start: Int): String? {
        if (!source.startsWith("[^", start)) return null
        val label = label(source, start)?.text?.drop(1) ?: return null
        return label.takeIf { it.isNotEmpty() && it.none { char -> char.isWhitespace() || char == '^' } }
    }

    fun destination(source: CharSequence, start: Int): Part? =
        if (source.getOrNull(start) == '<') angled(source, start) else bare(source, start)

    fun title(source: CharSequence, start: Int): Part? {
        val open = source.getOrNull(start)
        val close = when (open) {
            '"', '\'' -> open
            '(' -> ')'
            else -> return null
        }
        var i = start + 1
        while (i < source.length) {
            when (source[i]) {
                '\\' -> i++
                close -> return Part(unescape(source.substring(start + 1, i)), i + 1)
                '(' -> if (open == '(') return null
            }
            i++
        }
        return null
    }

    /** Past spaces and at most one line end. */
    fun skipSpace(source: CharSequence, start: Int): Int {
        val end = afterSpaces(source, start)
        return if (source.getOrNull(end) == '\n') afterSpaces(source, end + 1) else end
    }

    /** `[label]: destination "title"` at the top of [source]. */
    fun definition(source: CharSequence): Definition? {
        val label = label(source, 0)?.takeIf { source.getOrNull(it.end) == ':' && it.text.isNotBlank() } ?: return null
        val address = definedAddress(source, skipSpace(source, label.end + 1)) ?: return null
        val titleStart = skipSpace(source, address.end)
        val title = if (titleStart > address.end) title(source, titleStart) else null
        val withTitle = title?.let { lineEnd(source, it.end) }
        val end = withTitle ?: lineEnd(source, address.end) ?: return null
        val reference = MdReference(address.text, title?.text?.takeIf { withTitle != null }.orEmpty())
        return Definition(normalized(label.text), reference, end)
    }

    /** `[Signature]: ____` on a scanned form is text. Taken for a definition it would vanish. */
    private fun definedAddress(source: CharSequence, start: Int): Part? {
        val angled = source.getOrNull(start) == '<'
        return destination(source, start)?.takeIf { angled || it.text.any { char -> char in "/.#:@" } }
    }

    fun normalized(label: String): String = label.trim().replace(SPACES, " ").lowercase().uppercase()

    /** Takes out backslash escapes and character references. */
    fun unescape(source: String): String {
        if ('\\' !in source && '&' !in source) return source
        return buildString {
            var i = 0
            while (i < source.length) {
                val entity = if (source[i] == '&') MarkdownEntities.at(source, i) else null
                val escaped = source[i] == '\\' && source.getOrNull(i + 1)?.isMarkdownPunctuation() == true
                if (escaped) i++
                append(entity?.first ?: source[i])
                i = entity?.second ?: (i + 1)
            }
        }
    }

    private val SPACES = Regex("[ \\t\\n]+")
}

private fun angled(source: CharSequence, start: Int): MarkdownLinks.Part? {
    var i = start + 1
    while (i < source.length) {
        when (source[i]) {
            '\\' -> i++
            '\n', '<' -> return null
            '>' -> return MarkdownLinks.Part(MarkdownLinks.unescape(source.substring(start + 1, i)), i + 1)
        }
        i++
    }
    return null
}

private fun bare(source: CharSequence, start: Int): MarkdownLinks.Part? {
    val end = bareEnd(source, start)
    if (end < 0 || (end == start && source.getOrNull(end) != ')')) return null
    return MarkdownLinks.Part(MarkdownLinks.unescape(source.substring(start, end)), end)
}

/** Up to a space, or a bracket that was not opened inside; -1 when one opened inside stays open. */
private fun bareEnd(source: CharSequence, start: Int): Int {
    var i = start
    var open = 0
    while (i < source.length && source[i] > ' ') {
        when (source[i]) {
            '(' -> open++
            ')' -> open--
        }
        if (open !in 0..MAX_PARENTHESES) break
        i += charLength(source, i)
    }
    return if (open > 0) -1 else i
}

/** An escaped mark counts as one character. */
private fun charLength(source: CharSequence, at: Int): Int {
    val escaped = source[at] == '\\' && source.getOrNull(at + 1)?.isMarkdownPunctuation() == true
    return if (escaped) 2 else 1
}

/** The start of the next line, or null when more than spaces is left on this one. */
private fun lineEnd(source: CharSequence, start: Int): Int? {
    val end = afterSpaces(source, start)
    return when (source.getOrNull(end)) {
        null -> end
        '\n' -> end + 1
        else -> null
    }
}

private fun afterSpaces(source: CharSequence, start: Int): Int {
    var end = start
    while (end < source.length && source[end].isSpaceOrTab()) end++
    return end
}
