package com.skeler.scanely.core.text

internal fun MarkdownBlockParser.continueBlock(node: MdNode): MdContinue = when (node.kind) {
    MdKind.DOCUMENT, MdKind.LIST -> MdContinue.YES
    MdKind.QUOTE -> yesIf(takeQuoteMark())
    MdKind.ITEM -> yesIf(continueItem(node))
    else -> continueLeaf(node)
}

private fun MarkdownBlockParser.continueLeaf(node: MdNode): MdContinue = when (node.kind) {
    MdKind.PARAGRAPH -> yesIf(!line.isBlank)
    MdKind.CODE -> node.fence?.let(::continueFence) ?: yesIf(continueIndentedCode())
    MdKind.HTML -> yesIf(!line.isBlank || node.htmlType < HTML_ENDS_AT_BLANK)
    MdKind.TABLE -> continueTable(node)
    MdKind.EQUATION -> continueEquation(node)
    else -> MdContinue.NO
}

private fun yesIf(condition: Boolean) = if (condition) MdContinue.YES else MdContinue.NO

internal fun MarkdownBlockParser.takeQuoteMark(): Boolean {
    if (line.isIndented || line.first != '>') return false
    line.skipSpaces()
    line.advance(1)
    line.skipOneSpace()
    return true
}

private fun MarkdownBlockParser.continueItem(node: MdNode): Boolean {
    val marker = node.marker ?: return false
    val width = marker.offset + marker.padding
    when {
        line.isBlank && node.children.isEmpty() -> return false
        line.isBlank -> line.skipSpaces()
        line.indent >= width -> line.advanceColumns(width)
        else -> return false
    }
    return true
}

private fun MarkdownBlockParser.continueFence(fence: MdFence): MdContinue {
    if (!line.isIndented && line.first == fence.char) {
        val run = line.rest.trimEnd(' ', '\t')
        if (run.length >= fence.length && run.all { it == fence.char }) return MdContinue.ENDS_HERE
    }
    var left = fence.offset
    while (left-- > 0) line.skipOneSpace()
    return MdContinue.YES
}

private fun MarkdownBlockParser.continueIndentedCode(): Boolean {
    when {
        line.isIndented -> line.advanceColumns(CODE_INDENT)
        line.isBlank -> line.skipSpaces()
        else -> return false
    }
    return true
}

private fun MarkdownBlockParser.continueTable(node: MdNode): MdContinue {
    val table = node.table ?: return MdContinue.NO
    val row = line.rest.trim()
    if (line.isIndented || !MarkdownTables.isRow(row, table.bordered)) return MdContinue.NO
    // A table joined from two pages repeats its ruler; a row of single dashes is data.
    if (!MarkdownTables.isFullRuler(row)) table.rows += MarkdownTables.cells(row)
    line.skipToEnd()
    return MdContinue.YES
}

private fun MarkdownBlockParser.continueEquation(node: MdNode): MdContinue {
    val text = line.rest.trimEnd()
    val end = closingMathFence(isDollars = !node.isBracketed)
    if (!text.endsWith(end)) return MdContinue.YES
    node.text.append(text.removeSuffix(end)).append('\n')
    return MdContinue.ENDS_HERE
}
