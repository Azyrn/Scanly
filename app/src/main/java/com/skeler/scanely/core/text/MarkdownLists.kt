package com.skeler.scanely.core.text

private const val MAX_NUMBER_DIGITS = 9
private const val MARK_GAP = 5

internal fun MarkdownBlockParser.listItem(container: MdNode): MdStart {
    if (line.isIndented || !canNest()) return MdStart.NONE
    val marker = listMarker(container) ?: return MdStart.NONE
    // Opened even when only the list goes on: the blocks this line did not continue close first.
    if (container.kind != MdKind.LIST || container.marker?.sameList(marker) != true) {
        open(MdKind.LIST).marker = marker
    }
    open(MdKind.ITEM).marker = marker
    return MdStart.CONTAINER
}

private fun MarkdownBlockParser.listMarker(container: MdNode): MdMarker? {
    val rest = line.rest
    val digits = rest.length - rest.trimStart { it in '0'..'9' }.length
    val sign = rest.getOrNull(digits)?.takeIf { it in if (digits == 0) "*+-" else ".)" }
    val after = rest.drop(digits + 1)
    if (sign == null || digits > MAX_NUMBER_DIGITS || after.firstOrNull()?.isSpaceOrTab() == false) return null

    val number = rest.take(digits).toIntOrNull()
    // In the middle of a paragraph only "1." or a bullet with text starts a list: "in\n1986. A year" goes on.
    val starts = after.isNotBlank() && (number == null || number == 1)
    if (container.kind == MdKind.PARAGRAPH && !starts) return null
    val offset = line.indent
    return MdMarker(sign, number, offset, padding = digits + 1 + takeMark(digits + 1))
}

/** Reads past the mark and the spaces after it; returns how many of those belong to the item. */
private fun MarkdownBlockParser.takeMark(length: Int): Int {
    line.skipSpaces()
    line.advance(length)
    val afterMark = line.mark()
    val start = line.column
    while (line.column - start < MARK_GAP && line.atSpace()) line.advanceColumns(1)
    val spaces = line.column - start
    if (spaces in 1 until MARK_GAP && !line.atEnd) return spaces
    // Nothing after the mark, or so much space that the text is code: only one space is the mark's.
    afterMark()
    line.skipOneSpace()
    return 1
}
