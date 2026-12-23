/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.skeler.scanely.R
import com.skeler.scanely.core.ocr.paddle.PaddleLineReader
import com.skeler.scanely.core.pdftools.ToolNote
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactPageLayout
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactPageSource
import com.skeler.scanely.core.pdftools.pdf2office.exact.ScanTextLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "ScannedPages"

/**
 * Reads what a page shows as a picture, with the OCR models in the app. That is a page with no text at all,
 * and also one with a little: a scan put in a report under a typed header and footer is still a scan, and
 * its few typed words must not pass for the page.
 */
@Singleton
class ScannedPages internal constructor(private val reader: PaddleLineReader, private val limit: Int) {

    @Inject
    constructor(reader: PaddleLineReader) : this(reader, MAX_READ)

    fun allowance() = Allowance(limit)

    /**
     * The pages of one document read from their pictures, whole scans and partly typed ones alike, and those left
     * out after the first [limit]. Reading is free, on the phone, but takes seconds a page: a long document must
     * not take half an hour.
     */
    class Allowance internal constructor(private val limit: Int) {
        private val read = ArrayList<Int>()
        private val skipped = HashSet<Int>()

        internal fun take(index: Int): Boolean {
            val within = read.size < limit
            if (within) read += index else skipped += index
            return within
        }

        fun skipped(index: Int): Boolean = index in skipped

        /** Which pages were read and how many were not; null when none was left out. */
        fun note(): ToolNote? {
            if (skipped.isEmpty()) return null
            return ToolNote(R.string.pdf_tool_scans_skipped, skipped.size, pages = ranges(read))
        }
    }

    /** [typed] with the text of the page's pictures added; null when it is all there is to read. */
    suspend fun read(
        source: ExactPageSource,
        index: Int,
        typed: ExactPageLayout,
        allowance: Allowance
    ): ExactPageLayout? {
        val letters = letters(typed)
        if (letters > MAX_TYPED || hasTypedSentence(typed)) return null
        val read = recognise(source, index, typed, allowance) ?: return null
        if (typed.isEmpty) return read
        // A chart's labels or a logo add little; a scanned page says far more than its footer.
        if (letters(read) < maxOf(MIN_READ, letters)) return null
        return ExactPageLayout(
            typed.widthPt,
            typed.heightPt,
            typed.blocks + read.blocks,
            tables = typed.tables + read.tables
        )
    }

    /**
     * Whether anything is drawn besides typed text. Judged on the page itself: its list of pictures leaves out
     * the tilted and the masked ones, which a scanner's straightening makes, and text drawn as shapes.
     */
    private fun hasInk(page: Bitmap): Boolean {
        val row = IntArray(page.width)
        var ink = 0
        for (y in 0 until page.height step INK_STEP) {
            page.getPixels(row, 0, page.width, 0, y, page.width, 1)
            for (x in row.indices step INK_STEP) if (Color.green(row[x]) < DARK) ink++
        }
        return ink > page.width / INK_STEP * (page.height / INK_STEP) * MIN_INK
    }

    private suspend fun recognise(
        source: ExactPageSource,
        index: Int,
        page: ExactPageLayout,
        allowance: Allowance
    ): ExactPageLayout? =
        withContext(Dispatchers.Default) {
            // Drawn without its typed text, which would be read twice.
            val bitmap = source.renderForOcr(index, page.widthPt, page.heightPt) ?: return@withContext null
            try {
                if (!hasInk(bitmap)) return@withContext null
                if (!allowance.take(index)) return@withContext null
                val lines = runCatching { reader.read(bitmap) }
                    .onFailure { Log.w(TAG, "No text read from page $index", it) }
                    .getOrNull()
                if (lines.isNullOrEmpty()) {
                    null
                } else {
                    ScanTextLayout.layout(lines, bitmap.width, bitmap.height, page.widthPt, page.heightPt)
                }
            } finally {
                bitmap.recycle()
            }
        }

    private fun letters(layout: ExactPageLayout): Int {
        val cells = layout.tables.flatMap { table -> table.rows.flatMap { row -> row.cells.flatMap { it.segments } } }
        return (layout.blocks.flatMap { it.lines } + cells).sumOf { line ->
            line.tokens.sumOf { token -> token.text.count(Char::isLetterOrDigit) }
        }
    }

    companion object {
        /** A page with more typed letters than this (about five lines) has its text; its pictures are pictures. */
        const val MAX_TYPED = 400
        private const val MIN_READ = 200

        /** About three minutes of reading. */
        private const val MAX_READ = 30
        private const val INK_STEP = 4
        private const val DARK = 160

        /** One line of print inks about a thousandth of a page. */
        private const val MIN_INK = 0.0005f
    }
}

/** Page numbers from [indices], which are in order and count from 0: "1–3, 7". Isolated, so Arabic text can't turn them round. */
internal fun ranges(indices: List<Int>): String {
    val runs = ArrayList<IntRange>()
    for (page in indices.map { it + 1 }) {
        val last = runs.lastOrNull()
        if (last != null && page == last.last + 1) runs[runs.lastIndex] = last.first..page else runs += page..page
    }
    val text = runs.joinToString(", ") { if (it.first == it.last) "${it.first}" else "${it.first}–${it.last}" }
    return "\u2066$text\u2069"
}

private const val MIN_SENTENCE_LETTERS = 25
private const val SENTENCE_ENDS = ".!?\u061F\u06D4\u3002"

/** The bottom of a page, where a footer such as "All rights reserved." says nothing about the page. */
private const val FOOTER_SHARE = 0.12f

/**
 * Whether the page itself says something, and not just what a scan carries: a title, a header, a footer. The
 * pictures then illustrate it, and the buttons and menus in a guide's screenshots are not its text.
 */
internal fun hasTypedSentence(page: ExactPageLayout): Boolean = page.blocks.any { block ->
    val text = block.lines.joinToString(" ") { line -> line.tokens.joinToString("") { it.text } }.trim()
    block.lines.last().baselineV > page.heightPt * FOOTER_SHARE &&
        text.lastOrNull()?.let { it in SENTENCE_ENDS } == true &&
        text.count(Char::isLetterOrDigit) >= MIN_SENTENCE_LETTERS
}
