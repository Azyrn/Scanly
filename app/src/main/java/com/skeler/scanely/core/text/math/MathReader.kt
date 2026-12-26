package com.skeler.scanely.core.text.math

/** Walks over LaTeX source. Every step takes at least one character, so nothing written wrong can hold it up. */
internal class MathReader(private val source: String) {
    var at = 0
        private set

    val atEnd: Boolean get() = at >= source.length

    fun peek(ahead: Int = 0): Char = source.getOrElse(at + ahead) { NOTHING }

    fun next(): Char = source[at++]

    /** The next character as it is written, a pair of surrogates together. */
    fun symbol(): String {
        val end = source.offsetByCodePoints(at, 1)
        return source.substring(at, end).also { at = end }
    }

    fun skipSpaces() {
        while (peek().isWhitespace()) at++
    }

    fun follows(char: Char): Boolean = source.getOrElse(at - 1) { NOTHING } == char

    fun take(char: Char): Boolean {
        val found = peek() == char
        if (found) at++
        return found
    }

    /** The name of the command that starts here, without going past it, or null. */
    fun command(): String? {
        if (peek() != '\\' || at + 1 >= source.length) return null
        val end = nameEnd()
        return source.substring(at + 1, end)
    }

    fun skipCommand() {
        val isWord = peek(1).isAsciiLetter()
        at = nameEnd()
        if (isWord) skipSpaces()
    }

    private fun nameEnd(): Int {
        var end = at + 1
        while (end < source.length && source[end].isAsciiLetter()) end++
        return if (end == at + 1) source.offsetByCodePoints(end, 1) else end
    }

    /** All that is left, as it is written. */
    fun rest(): String = source.substring(at).also { at = source.length }

    /** What stands between the brace that opens here and the one that closes it, as it is written. */
    fun raw(): String {
        skipSpaces()
        if (!take('{')) return if (atEnd) "" else symbol()
        val from = at
        var open = 1
        while (!atEnd) {
            when (next()) {
                '\\' -> if (!atEnd) at++
                '{' -> open++
                '}' -> if (--open == 0) return source.substring(from, at - 1)
            }
        }
        return source.substring(from)
    }

    /** `[…]` if it follows. */
    fun optional(): String? {
        skipSpaces()
        if (peek() != '[') return null
        val end = source.indexOf(']', at)
        if (end < 0) return null
        return source.substring(at + 1, end).also { at = end + 1 }
    }

    /** Goes past [pattern] if it comes next, and returns it. */
    fun taken(pattern: Regex): String {
        val match = pattern.matchAt(source, at) ?: return ""
        at = match.range.last + 1
        return match.value
    }

    /** The digits right before here end with one and three more follow: the comma of 1,250. */
    fun isInsideNumber(): Boolean =
        source.getOrElse(at - 2) { NOTHING }.isDigit() && (0 until GROUPED).all { peek(it).isDigit() } &&
            !peek(GROUPED).isDigit()

    companion object {
        const val NOTHING = '\u0000'
        private const val GROUPED = 3
    }
}

internal fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'
