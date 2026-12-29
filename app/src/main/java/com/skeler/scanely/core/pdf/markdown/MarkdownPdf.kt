/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdf.markdown

import android.content.Context
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import com.skeler.scanely.core.pdf.MathPainter
import com.skeler.scanely.core.text.MarkdownParser
import com.skeler.scanely.core.text.MdBlock
import com.skeler.scanely.core.text.MdPictures
import com.skeler.scanely.core.text.code.CodeColors
import com.skeler.scanely.core.text.code.CodeHighlighter
import com.skeler.scanely.core.text.isRightToLeft
import com.skeler.scanely.core.text.readsRightToLeft

/**
 * Draws the parsed Markdown blocks — the same ones the preview composes — onto PDF pages, so the
 * file carries the headings, emphasis, lists and table grids the user is looking at.
 */
internal object MarkdownPdf {

    /** Caller owns and must close the returned document. */
    fun render(context: Context, source: String, pictures: MdPictures = emptyMap()): PdfDocument {
        val document = PdfDocument()
        // Closed on any failure, which still propagates; the caller owns it only once built.
        var built = false
        try {
            val pager = Pager(document, MathPainter.of(context), PdfPictures(pictures))
            MarkdownParser.parse(source).forEach { block -> draw(pager, block, PdfArea.PAGE) }
            pager.finish()
            if (document.pages.isEmpty()) pager.blankPage()
            built = true
        } finally {
            if (!built) document.close()
        }
        return document
    }

    @Suppress("CyclomaticComplexMethod")
    private fun draw(pager: Pager, block: MdBlock, area: PdfArea) {
        pager.settleGap()
        when (block) {
            is MdBlock.Heading, is MdBlock.Paragraph -> text(pager, block, area)
            is MdBlock.Image -> if (!picture(pager, block, area)) text(pager, block, area)
            is MdBlock.Equation -> equation(pager, block, area)
            is MdBlock.Bullet -> listItem(pager, bulletMarker(block), block.text, area.inItem(block, block.indent))
            is MdBlock.Numbered -> listItem(pager, block.marker, block.text, area.inItem(block, block.indent))
            is MdBlock.Quote, is MdBlock.Quoted -> quote(pager, block, area)
            is MdBlock.InItem ->
                draw(pager, block.block, area.inItem(block, block.indent).inset(BULLET_WIDTH, block.isRightToLeft()))
            is MdBlock.Code -> code(pager, block, area)
            is MdBlock.Table -> drawTable(pager, block, area)
            MdBlock.Divider -> divider(pager)
        }
    }

    private fun PdfArea.inItem(block: MdBlock, indent: Int): PdfArea =
        inset(indent * INDENT_STEP, block.isRightToLeft())

    /** A block that is one run of text: heading, paragraph or image label. */
    private fun text(pager: Pager, block: MdBlock, area: PdfArea) {
        val width = area.width.toInt()
        if (block is MdBlock.Heading) pager.advance(HEADING_GAP)
        val content = when (block) {
            is MdBlock.Heading -> layout(spans(block.text, pager, area.width), heading(block.level), width)
            is MdBlock.Paragraph -> layout(spans(block.text, pager, area.width), body(), width)
            is MdBlock.Image -> layout(block.label, body(italic = true, color = MUTED_COLOR), width)
            else -> return
        }
        flow(pager, content, area.left)
        pager.gap(BLOCK_GAP)
    }

    private fun listItem(pager: Pager, marker: String, text: String, area: PdfArea) {
        val paint = body()
        val rtl = readsRightToLeft(MarkdownParser.plain(text))
        val markerWidth = paint.measureText(marker)
        val inside = area.inset(maxOf(BULLET_WIDTH, markerWidth + MARKER_GAP), rtl)
        val content = layout(spans(text, pager, inside.width), paint, inside.width.toInt())

        pager.reserve(lineHeight(content, 0))
        val x = if (rtl) area.right - markerWidth else area.left
        pager.canvas().drawText(marker, x, pager.y - paint.ascent(), paint)
        flow(pager, content, inside.left)
        pager.gap(LIST_GAP)
    }

    /** The bar runs on over the gap to what else is in the same quote. */
    private fun quote(pager: Pager, block: MdBlock, area: PdfArea) {
        val rtl = block.isRightToLeft()
        val inside = area.inset(QUOTE_BAR + QUOTE_GAP, rtl)
        pager.withBar(if (rtl) area.right - QUOTE_BAR else area.left) {
            if (block is MdBlock.Quoted) draw(pager, block.block, inside)
            if (block is MdBlock.Quote) {
                val paint = body(italic = true, color = MUTED_COLOR)
                flow(pager, layout(spans(block.text, pager, inside.width), paint, inside.width.toInt()), inside.left)
                pager.gap(BLOCK_GAP)
            }
            if (goesOn(block)) pager.settleGap()
        }
    }

    private fun code(pager: Pager, block: MdBlock.Code, area: PdfArea) {
        val paint = body(size = CODE_SIZE).apply { typeface = Typeface.MONOSPACE }
        val width = (area.width - 2 * CODE_PADDING).toInt()
        val background = fill(FILL_COLOR)

        pager.advance(CODE_PADDING)
        flow(pager, layout(coloured(block), paint, width), area.left + CODE_PADDING) { canvas, top, height ->
            canvas.drawRoundRect(
                RectF(area.left, top - CODE_PADDING, area.right, top + height + CODE_PADDING),
                CODE_CORNER_RADIUS,
                CODE_CORNER_RADIUS,
                background
            )
        }
        pager.advance(CODE_PADDING)
        pager.gap(BLOCK_GAP)
    }

    private fun divider(pager: Pager) {
        pager.reserve(1f)
        pager.canvas().drawLine(
            MARGIN.toFloat(),
            pager.y,
            (MARGIN + CONTENT_WIDTH).toFloat(),
            pager.y,
            stroke(RULE_COLOR)
        )
        pager.advance(1f)
        pager.gap(BLOCK_GAP)
    }
}

private fun coloured(block: MdBlock.Code): CharSequence = SpannableString(block.text).apply {
    CodeHighlighter.tokens(block.text, block.language).forEach { token ->
        val color = CodeColors.onLight.getValue(token.kind) or OPAQUE
        setSpan(ForegroundColorSpan(color), token.start, token.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

private fun bulletMarker(block: MdBlock.Bullet): String = when (block.checked) {
    true -> "☑"
    false -> "☐"
    null -> "•"
}

private fun goesOn(block: MdBlock): Boolean =
    (block as? MdBlock.Quote)?.goesOn ?: (block as? MdBlock.Quoted)?.goesOn ?: false
