/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdf

import com.skeler.scanely.core.text.LIST_STEP
import com.skeler.scanely.core.text.MarkdownParser
import com.skeler.scanely.core.text.MdAlign
import com.skeler.scanely.core.text.MdBlock
import com.skeler.scanely.core.text.code.CodeColors
import com.skeler.scanely.core.text.code.codePieces
import com.skeler.scanely.core.text.isRightToLeft
import com.skeler.scanely.core.text.math.MathEquation
import com.skeler.scanely.core.text.readsRightToLeft

/** Heading sizes in Word half-points for levels 1-3; deeper levels share the last size. */
private val HEADING_HALF_POINTS = listOf(36, 30, 26)
private const val DEEP_HEADING_HALF_POINTS = 24

private fun quoteBorder(isRightToLeft: Boolean): String {
    val side = if (isRightToLeft) "right" else "left"
    return "<w:pBdr><w:$side w:val=\"single\" w:sz=\"12\" w:space=\"6\" w:color=\"888888\"/></w:pBdr>"
}

/** Where a block stands: how many levels in, and whether a quote's bar runs beside it. */
private class WordPlace(val indent: Int = 0, val border: String = "")

internal fun wordMarkdownDocument(blocks: List<MdBlock>): String = buildString {
    append(WORD_TEXT_HEADER)
    blocks.forEach { block -> append(wordBlock(block, WordPlace())) }
    append(WORD_TEXT_FOOTER)
}

private fun wordBlock(block: MdBlock, place: WordPlace): String = when (block) {
    is MdBlock.Quoted -> wordBlock(block.block, WordPlace(place.indent + 1, quoteBorder(block.isRightToLeft())))
    is MdBlock.InItem -> wordBlock(block.block, WordPlace(place.indent + block.indent + LIST_STEP, place.border))
    is MdBlock.Bullet, is MdBlock.Numbered, is MdBlock.Table -> wordListOrTable(block, place)
    else -> wordProse(block, place)
}

private fun wordProse(block: MdBlock, place: WordPlace): String {
    val indent = wordIndent(place.indent)
    val rtl = block.isRightToLeft()
    return when (block) {
        is MdBlock.Heading -> wordParagraph(
            wordRuns(block.text, bold = true, size = headingHalfPoints(block.level)),
            indent,
            place.border,
            isRightToLeft = rtl
        )

        is MdBlock.Paragraph -> byDirection(block).joinToString("") { part ->
            wordParagraph(wordRuns(part.text), indent, place.border, isRightToLeft = part.isRightToLeft())
        }

        is MdBlock.Quote -> wordParagraph(
            wordRuns(block.text, italic = true),
            wordIndent(place.indent + 1),
            quoteBorder(rtl),
            isRightToLeft = rtl
        )

        is MdBlock.Code -> wordParagraph(
            wordCode(block),
            indent,
            "<w:shd w:val=\"clear\" w:fill=\"F2F2F2\"/>"
        )

        is MdBlock.Equation -> wordParagraph(
            "<m:oMathPara>${wordMath(MathEquation.read(block.latex))}</m:oMathPara>",
            indent,
            align = "<w:jc w:val=\"center\"/>"
        )

        is MdBlock.Image -> wordParagraph(wordRun(block.label, italic = true), indent, place.border)

        MdBlock.Divider -> wordParagraph(
            "",
            border = "<w:pBdr><w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"1\" " +
                "w:color=\"999999\"/></w:pBdr>"
        )

        else -> ""
    }
}

private fun wordCode(block: MdBlock.Code): String =
    codePieces(block.text, block.language).joinToString("") { (text, kind) ->
        text.split('\n').joinToString(WORD_LINE_BREAK) { line ->
            if (line.isEmpty()) "" else wordRun(line, mono = true, color = kind?.let(CodeColors::hex).orEmpty())
        }
    }

/**
 * [paragraph] cut where its lines turn from left-to-right to right-to-left or back: a Word paragraph has one
 * direction, and an Arabic line under an English one would have its full stop on the wrong side.
 */
private fun byDirection(paragraph: MdBlock.Paragraph): List<MdBlock.Paragraph> {
    val parts = mutableListOf<MutableList<String>>()
    var last: Boolean? = null
    paragraph.lines.forEach { line ->
        val rtl = readsRightToLeft(MarkdownParser.plain(line))
        if (rtl == last) parts.last() += line else parts += mutableListOf(line)
        last = rtl
    }
    // Emphasis that runs on over a cut would show its marks.
    val shown = parts.joinToString("\n") { MarkdownParser.plain(it.joinToString("\n")) }
    return if (shown == MarkdownParser.plain(paragraph.text)) parts.map { MdBlock.Paragraph(it) } else listOf(paragraph)
}

private fun headingHalfPoints(level: Int): Int =
    HEADING_HALF_POINTS.getOrElse(level - 1) { DEEP_HEADING_HALF_POINTS }

private fun wordListOrTable(block: MdBlock, place: WordPlace): String = when (block) {
    is MdBlock.Bullet -> {
        val marker = when (block.checked) {
            true -> "☑ "
            false -> "☐ "
            null -> "• "
        }
        wordListItem(wordRun(marker) + wordRuns(block.text), block, block.indent, place)
    }

    is MdBlock.Numbered ->
        wordListItem(wordRun(block.marker + " ", bold = true) + wordRuns(block.text), block, block.indent, place)

    is MdBlock.Table -> wordTable(block)

    else -> ""
}

private fun wordListItem(runs: String, block: MdBlock, indent: Int, place: WordPlace): String =
    wordParagraph(runs, wordIndent(place.indent + indent), place.border, isRightToLeft = block.isRightToLeft())

private fun wordTable(table: MdBlock.Table): String = buildString {
    val fill = PLAIN_FILL_HEX
    append("<w:tbl><w:tblPr><w:tblW w:w=\"5000\" w:type=\"pct\"/><w:tblBorders>")
    listOf("top", "left", "bottom", "right", "insideH", "insideV").forEach { edge ->
        append("<w:$edge w:val=\"single\" w:sz=\"6\" w:color=\"555555\"/>")
    }
    append("</w:tblBorders><w:tblLayout w:type=\"autofit\"/></w:tblPr>")
    append(wordTableGrid(table))

    append("<w:tr>")
    table.header.forEachIndexed { column, cell ->
        append("<w:tc><w:tcPr><w:shd w:val=\"clear\" w:fill=\"$fill\"/></w:tcPr>")
        append(wordCell(wordRuns(cell, bold = true), cell, table.align(column)))
        append("</w:tc>")
    }
    append("</w:tr>")

    table.rows.forEach { row ->
        append("<w:tr>")
        table.header.indices.forEach { column ->
            append("<w:tc>")
            val cell = row.getOrElse(column) { "" }
            append(wordCell(wordRuns(cell), cell, table.align(column)))
            append("</w:tc>")
        }
        append("</w:tr>")
    }
    // Word treats two adjacent tables as one without a paragraph between them.
    append("</w:tbl><w:p/>")
}

/** In a right-to-left paragraph Word's "left" is the side the text starts from, so a set side comes first. */
private fun wordCell(runs: String, text: String, align: MdAlign): String {
    val jc = if (align == MdAlign.NONE) "" else "<w:jc w:val=\"${align.name.lowercase()}\"/>"
    val rtl = align == MdAlign.NONE && readsRightToLeft(MarkdownParser.plain(text))
    return wordParagraph(runs, align = jc, isRightToLeft = rtl)
}

/**
 * Required: the schema for `w:tbl` is `(w:tblPr, w:tblGrid, rows…)`, and a reader that finds no
 * grid is entitled to drop the whole table. Android's Word viewer does exactly that — it drew
 * the headings around three tables that were silently gone.
 *
 * The widths are only a starting hint, proportional to the text each column holds; `tblW` at
 * 100% and the reader's own autofit settle the rest.
 */
private fun wordTableGrid(table: MdBlock.Table): String = buildString {
    val rows = listOf(table.header) + table.rows
    val weights = table.header.indices.map { column ->
        rows.maxOf { MarkdownParser.plain(it.getOrElse(column) { "" }).length }.coerceIn(4, 40)
    }
    val total = weights.sum().coerceAtLeast(1)
    append("<w:tblGrid>")
    weights.forEach { append("<w:gridCol w:w=\"${WORD_CONTENT_TWIPS * it / total}\"/>") }
    append("</w:tblGrid>")
}
