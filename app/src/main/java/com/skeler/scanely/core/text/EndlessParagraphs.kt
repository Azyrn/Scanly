package com.skeler.scanely.core.text

/** Four screens of text: no writer's paragraph, but a log's, or a file with no line break in it at all. */
private const val ENDLESS_CHARS = 8_000
private const val PIECE_CHARS = 2_000

/** [blocks] with every endless paragraph in pieces, so that a screen can lay it out as the reader nears it. */
internal fun splitEndless(blocks: List<MdBlock>): List<MdBlock> = blocks.flatMap { block ->
    if (block is MdBlock.Paragraph && block.lines.sumOf { it.length + 1 } > ENDLESS_CHARS) {
        pieces(block.lines.flatMap(::shortLines)).map(MdBlock::Paragraph)
    } else {
        listOf(block)
    }
}

private fun pieces(lines: List<String>): List<List<String>> {
    val pieces = mutableListOf<MutableList<String>>()
    var room = 0
    for (line in lines) {
        if (pieces.isEmpty() || line.length > room) {
            pieces += mutableListOf<String>()
            room = PIECE_CHARS
        }
        pieces.last() += line
        room -= line.length + 1
    }
    return pieces
}

/** A line no longer than a piece, cut between words where it has any. */
private fun shortLines(line: String): List<String> {
    if (line.length <= PIECE_CHARS) return listOf(line)
    val parts = mutableListOf<String>()
    var from = 0
    while (line.length - from > PIECE_CHARS) {
        val space = line.lastIndexOf(' ', from + PIECE_CHARS)
        var to = if (space > from) space + 1 else from + PIECE_CHARS
        if (line[to - 1].isHighSurrogate()) to--
        parts += line.substring(from, to)
        from = to
    }
    parts += line.substring(from)
    return parts
}
