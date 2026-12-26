package com.skeler.scanely.core.text

/** On which side of a word a run of emphasis marks stands. */
internal class MarkdownFlanking(source: String, start: Int, end: Int) {
    private val before = if (start == 0) ' '.code else source.codePointBefore(start)
    private val after = if (end >= source.length) ' '.code else source.codePointAt(end)
    val left = !isSpace(after) && (!isMark(after) || isSpace(before) || isMark(before))
    val right = !isSpace(before) && (!isMark(before) || isSpace(after) || isMark(after))

    /** `_` does not work inside a word, so that names_like_this stay whole. */
    val opensWord = left && (!right || isMark(before))
    val closesWord = right && (!left || isMark(after))

    private fun isSpace(code: Int) = Character.isWhitespace(code) || Character.isSpaceChar(code)

    private fun isMark(code: Int) = Character.getType(code).toByte() in MARK_TYPES

    private companion object {
        val MARK_TYPES = setOf(
            Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
            Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
            Character.OTHER_PUNCTUATION, Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL,
            Character.MODIFIER_SYMBOL, Character.OTHER_SYMBOL
        )
    }
}

internal object MarkdownMath {
    /** Where [close] ends the math that starts at [start] on the same line, or -1. */
    fun end(source: String, start: Int, close: String): Int {
        if (close == "$" && source.getOrNull(start)?.isWhitespace() != false) return -1
        var i = start
        while (i < source.length && source[i] != '\n') {
            when {
                source.startsWith(close, i) -> return if (close != "$" || closesDollar(source, i)) i else -1
                source[i] == '\\' -> i++
            }
            i++
        }
        return -1
    }

    /** `$5 and $10` is money: a closing mark has no space before it and no digit after it. */
    private fun closesDollar(source: String, at: Int): Boolean =
        !source[at - 1].isWhitespace() && source.getOrNull(at + 1)?.isDigit() != true
}
