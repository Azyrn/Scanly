package com.skeler.scanely.ui.components

import com.skeler.scanely.core.text.MarkdownParser
import com.skeler.scanely.core.text.MdBlock
import com.skeler.scanely.core.text.unwrapped

/** One paragraph of the reading view; [headingLevel] is set when the document marks it as a heading. */
internal data class ReadingBlock(val text: String, val headingLevel: Int? = null)

private val BLANK_LINES = Regex("\\n\\s*\\n")

/** Each heading of [source] as the plain view writes it, with its level, so that view can still show it as one. */
internal fun markdownHeadings(source: String): Map<String, Int> =
    MarkdownParser.parse(source).mapNotNull { it.unwrapped() as? MdBlock.Heading }
        .associate { MarkdownParser.plain(it.text).trim() to it.level }
        .filterKeys { it.isNotEmpty() }

/**
 * [text] as paragraphs. Plain text has lost its heading marks, so a line is a heading when it is one
 * of [headings] (heading text to level), and then stands alone even where no blank line sets it apart.
 */
internal fun readingBlocks(text: String, headings: Map<String, Int>): List<ReadingBlock> =
    text.trim()
        .split(BLANK_LINES)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .ifEmpty { listOf(text.trim()) }
        .flatMap { splitAtHeadings(it, headings) }

private fun splitAtHeadings(paragraph: String, headings: Map<String, Int>): List<ReadingBlock> {
    if (headings.isEmpty()) return listOf(ReadingBlock(paragraph))
    val blocks = mutableListOf<ReadingBlock>()
    val body = mutableListOf<String>()
    fun closeBody() {
        if (body.isNotEmpty()) blocks += ReadingBlock(body.joinToString("\n"))
        body.clear()
    }
    paragraph.lineSequence().forEach { line ->
        val level = headings[line.trim()]
        if (level == null) {
            body += line
        } else {
            closeBody()
            blocks += ReadingBlock(line.trim(), level)
        }
    }
    closeBody()
    return blocks
}
