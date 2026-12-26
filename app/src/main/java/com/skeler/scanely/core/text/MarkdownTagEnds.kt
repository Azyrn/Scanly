package com.skeler.scanely.core.text

private const val COMMENT = 2
private const val INSTRUCTION = 3
private const val DECLARATION = 4
private const val CDATA = 5

/** What opens and closes the markup that is not a tag. */
private val SPECIAL_OPENINGS =
    listOf("<!--" to COMMENT, "<?" to INSTRUCTION, "<![CDATA[" to CDATA, "<!" to DECLARATION)
private val SPECIAL_CLOSINGS = mapOf(COMMENT to "-->", INSTRUCTION to "?>", CDATA to "]]>", DECLARATION to ">")

/** The type of HTML block that a comment and the like at [start] opens, or 0. */
internal fun specialType(source: String, start: Int): Int {
    val type = SPECIAL_OPENINGS.firstOrNull { source.startsWith(it.first, start) }?.second ?: return 0
    val valid = type != DECLARATION || source.getOrNull(start + 2)?.isAsciiLetter() == true
    return if (valid) type else 0
}

/** What ends an HTML block of [type], when that is not a tag or a blank line. */
internal fun closingMark(type: Int): String? = SPECIAL_CLOSINGS[type]

/** The end of the tag, comment, instruction, declaration or CDATA section at [start], or -1. */
internal fun htmlTagEnd(source: String, start: Int): Int {
    val close = closingMark(specialType(source, start)) ?: return elementEnd(source, start)
    // From the second character on, as `<!-->` is a whole comment.
    val at = source.indexOf(close, start + 2)
    return if (at < 0) -1 else at + close.length
}

private fun elementEnd(source: String, start: Int): Int {
    val closing = source.startsWith("</", start)
    val name = nameEnd(source, start + if (closing) 2 else 1)
    val end = if (closing || name < 0) name else attributesEnd(source, name)
    if (end < 0) return -1
    val mark = spaceEnd(source, end)
    val close = if (!closing && source.getOrNull(mark) == '/') mark + 1 else mark
    return if (source.getOrNull(close) == '>') close + 1 else -1
}

internal fun nameEnd(source: String, start: Int): Int {
    if (source.getOrNull(start)?.isAsciiLetter() != true) return -1
    var end = start
    while (end < source.length && (source[end].isAsciiLetterOrDigit() || source[end] == '-')) end++
    return end
}

private fun attributesEnd(source: String, start: Int): Int {
    var i = start
    while (true) {
        val end = attributeEnd(source, i)
        if (end <= i) return end
        i = end
    }
}

/** [start] itself when no attribute follows, -1 when one is broken. */
private fun attributeEnd(source: String, start: Int): Int {
    var end = spaceEnd(source, start)
    val first = source.getOrNull(end) ?: ' '
    if (end == start || !(first.isAsciiLetter() || first in "_:")) return start
    while (end < source.length && (source[end].isAsciiLetterOrDigit() || source[end] in "_:.-")) end++
    val equals = spaceEnd(source, end)
    return if (source.getOrNull(equals) == '=') valueEnd(source, spaceEnd(source, equals + 1)) else end
}

private fun valueEnd(source: String, start: Int): Int {
    val quote = source.getOrNull(start) ?: return -1
    if (quote in "\"'") return source.indexOf(quote, start + 1).let { if (it < 0) -1 else it + 1 }
    var end = start
    while (end < source.length && source[end] > ' ' && source[end] !in "\"'=<>`") end++
    return if (end > start) end else -1
}

private fun spaceEnd(source: String, start: Int): Int {
    var i = start
    while (i < source.length && source[i].isWhitespace()) i++
    return i
}
