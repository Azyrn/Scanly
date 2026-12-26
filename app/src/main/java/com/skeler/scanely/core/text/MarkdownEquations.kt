package com.skeler.scanely.core.text

internal const val MATH_FENCE = "$$"
private const val MAX_EQUATION_LINES = 60

private val ESCAPED = Regex("\\\\[^a-zA-Z]")

internal fun closingMathFence(isDollars: Boolean): String = if (isDollars) MATH_FENCE else "\\]"

/** `$$…$$` or `\[…\]`, on one line or over several. `$$50 off` never swallows the document: no end, no equation. */
internal fun MarkdownBlockParser.equation(): MdStart {
    val dollars = line.rest.startsWith(MATH_FENCE)
    if (line.isIndented || !(dollars || line.rest.startsWith("\\["))) return MdStart.NONE
    val end = closingMathFence(dollars)
    val body = line.rest.trimEnd().substring(2)
    val whole = body.removeSuffix(end).takeIf { it.isNotEmpty() && it != body }
    val isEquation = if (whole == null) opensEquation(body, end) else dollars || isBracketMath(whole)
    if (!isEquation) return MdStart.NONE
    openEquation(whole ?: body, dollars, isWhole = whole != null)
    return MdStart.LEAF
}

private fun MarkdownBlockParser.openEquation(text: String, isDollars: Boolean, isWhole: Boolean) {
    val node = open(MdKind.EQUATION)
    node.isBracketed = !isDollars
    node.text.append(text)
    line.skipToEnd()
    if (isWhole) close(node)
}

/** `\[Signature\]` is a bracket somebody escaped. */
private fun isBracketMath(inside: String): Boolean = MathText.isSurelyMath(inside.replace(ESCAPED, ""))

/** Whether the fence that begins on this line, with [body] after it, is closed further down. */
private fun MarkdownBlockParser.opensEquation(body: String, end: String): Boolean {
    if (MATH_FENCE in body) return false
    for (index in lineIndex + 1..minOf(lineIndex + MAX_EQUATION_LINES, lines.lastIndex)) {
        val text = lines[index].trim()
        if (text.endsWith(end)) return true
        if (text.isEmpty() && body.isNotBlank()) return false
    }
    return false
}
