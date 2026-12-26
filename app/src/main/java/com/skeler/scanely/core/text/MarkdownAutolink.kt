package com.skeler.scanely.core.text

private val SCHEMES = listOf("http://", "https://", "ftp://")
private const val WWW = "www."
private const val TRAILING = "?!.,:*_~'\""
private const val MAX_PARTS_CHECKED = 11

/** Addresses written without any marks, as GitHub finds them. */
internal object MarkdownAutolink {

    /** The end of the web address at [start] of [source], or -1. */
    fun webEnd(source: String, start: Int): Int {
        val host = hostStart(source, start)
        if (host < 0 || !isHost(source, host, needsDot = host == start)) return -1
        var end = host
        while (end < source.length && !source[end].isWhitespace() && source[end] !in "<>") end++
        end = trimmedEnd(source, start, end)
        // The backslash of a mark that was left out goes with it.
        if (source[end - 1] == '\\' && source.getOrNull(end)?.isMarkdownPunctuation() == true) end--
        return if (end > host) end else -1
    }

    /** Where the name begins behind `https://`, or at [start] itself for `www.`; -1 when neither is there. */
    private fun hostStart(source: String, start: Int): Int {
        val before = source.getOrNull(start - 1) ?: ' '
        val scheme = SCHEMES.firstOrNull { source.startsWith(it, start, ignoreCase = true) }
        val afterWord = before.isWhitespace() || before in "*_~("
        return when {
            scheme != null && !before.isLetter() -> start + scheme.length
            scheme == null && afterWord && source.startsWith(WWW, start) -> start
            else -> -1
        }
    }

    private fun isHost(source: String, start: Int, needsDot: Boolean): Boolean {
        var end = start
        while (end < source.length && (source[end].isLetterOrDigit() || source[end] in ".-_")) end++
        val parts = source.substring(start, end).split('.')
        val badName = parts.size <= MAX_PARTS_CHECKED && parts.takeLast(2).any { '_' in it }
        return end > start && !badName && (parts.size > 1 || !needsDot)
    }

    /** Punctuation that ends the sentence, and a bracket opened before the address, are not part of it. */
    private fun trimmedEnd(source: String, start: Int, from: Int): Int {
        var end = from
        var unopened = (start until end).count { source[it] == ')' } - (start until end).count { source[it] == '(' }
        while (end > start) {
            val last = source[end - 1]
            when {
                last == ')' && unopened > 0 -> {
                    unopened--
                    end--
                }
                last in TRAILING -> end--
                last == ';' -> end = beforeEntity(source, start, end)
                else -> return end
            }
        }
        return end
    }

    private fun beforeEntity(source: String, start: Int, end: Int): Int {
        var i = end - 2
        while (i > start && source[i].isLetter()) i--
        return if (i < end - 2 && source[i] == '&') i else end - 1
    }

    /** The mail address around the `@` at [at], not reaching before [from]. */
    fun mail(source: String, at: Int, from: Int): IntRange? {
        var start = at
        while (start > from && (source[start - 1].isAsciiLetterOrDigit() || source[start - 1] in ".+-_")) start--
        val domain = domainAfter(source, at)
        val named = start < at && domain.lastOrNull()?.isAsciiLetterOrDigit() == true
        return if (named && '.' in domain && ".." !in domain) start..at + domain.length else null
    }

    private fun domainAfter(source: String, at: Int): String {
        var end = at + 1
        while (end < source.length && (source[end].isAsciiLetterOrDigit() || source[end] in "-_.")) end++
        return source.substring(at + 1, end).trimEnd('.')
    }
}

internal fun Char.isAsciiLetterOrDigit(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'
