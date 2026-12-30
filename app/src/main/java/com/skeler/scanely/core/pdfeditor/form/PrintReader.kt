/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.skeler.scanely.core.ocr.paddle.ImageOps
import com.skeler.scanely.core.ocr.paddle.PaddleLineReader
import com.skeler.scanely.core.ocr.paddle.Quad
import com.skeler.scanely.core.ocr.paddle.ReadLine
import com.skeler.scanely.core.pdfeditor.engine.PageText
import com.skeler.scanely.core.pdfeditor.engine.PdfPageReader
import com.skeler.scanely.core.pdfeditor.model.EditPlan
import com.skeler.scanely.core.pdfeditor.model.TypedLook
import com.skeler.scanely.core.text.hasArabic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

/** Finds out how a page is printed, so that what is typed on it can look the same. */
@Singleton
class PrintReader @Inject constructor(
    private val pages: PdfPageReader,
    private val lines: PaddleLineReader,
    private val pageText: PageText
) {
    /** From the page's own text; null on a scan. */
    internal suspend fun digital(file: File, password: String, page: Int): PagePrint? {
        val (chars, turn) = pages.print(file, page, password) ?: return null
        return DigitalPrint(turn, pageText).read(chars)
    }

    /** From the picture of the page around [box]. Slow, so it looks no further than it takes to find a label. */
    internal suspend fun scanned(
        file: File,
        password: String,
        page: Int,
        size: Rect,
        box: Rect,
        known: List<PrintRun> = emptyList()
    ): List<PrintRun> =
        REACHES.firstNotNullOfOrNull { reach ->
            val part = Rect(
                box.left - reach.x,
                box.top - reach.y,
                box.right + reach.x,
                box.bottom + reach.y
            ).intersect(size)
            scannedIn(part, box, known) { scale -> pages.renderPart(file, page, password, part, scale) }
                .ifEmpty { null }
        }.orEmpty()

    private suspend fun scannedIn(
        part: Rect,
        box: Rect,
        known: List<PrintRun>,
        render: suspend (Float) -> Bitmap?
    ): List<PrintRun> {
        val scale = min(SHARP, MAX_PIXELS / max(part.width, part.height))
        val picture = render(scale) ?: return emptyList()
        return try {
            runInterruptible(Dispatchers.Default) { runs(picture, part.topLeft, scale, box, known) }
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
            // The recogniser is native code and can run out of memory; the answer is then typed in the plain style.
            Log.w(TAG, "Unreadable scan", e)
            emptyList()
        } finally {
            picture.recycle()
        }
    }

    private fun runs(
        picture: Bitmap,
        corner: Offset,
        scale: Float,
        box: Rect,
        known: List<PrintRun>
    ): List<PrintRun> {
        fun ReadLine.place() = Rect(left / scale, top / scale, right / scale, bottom / scale).translate(corner)
        val near = lines.read(picture)
            .filter { it.confidence >= SURE && it.letters >= PrintRun.MIN_LETTERS }
            .sortedBy { box.gapTo(it.place()) }
        // An answer in Arabic follows the Arabic label, any other the Latin one.
        return near.groupBy { hasArabic(it.text) }.flatMap { (isArabic, kin) ->
            val read = kin.take(NEAREST).mapNotNull { line -> line.quad?.let { line to scan(picture, line, it) } }
            // A line that something else is printed across says less than a clean one a little further away.
            val best = read.maxOfOrNull { (_, scan) -> scan.score } ?: 0f
            val scans = read.filter { (_, scan) -> scan.score >= best - DIRTY }
            // Letters of a few pixels look much alike in two faces, but the lines of a form are mostly printed in one.
            val votes = scans.flatMap { (_, scan) -> scan.votes().toList() }
                .plus(known.filter { it.isArabic == isArabic }.map { it.style.face.family to it.letters.toFloat() })
                .groupBy({ it.first }, { it.second })
            val usual = votes.maxByOrNull { it.value.sum() }?.key ?: return@flatMap emptyList()
            scans.mapNotNull { (line, scan) ->
                scan.style(usual, scale)?.let { PrintRun(line.place(), it, isArabic, line.letters) }
            }
        }
    }

    private fun scan(picture: Bitmap, line: ReadLine, quad: Quad): ScannedLine {
        val crop = ImageOps.cropQuad(picture, quad)
        return ScannedLine(crop, line.text, pageText).also { crop.recycle() }
    }

    private val ReadLine.letters: Int get() = text.count(Char::isLetter)

    private companion object {
        const val TAG = "PrintReader"

        /** How far around a place to look, in points: at its own label, and if it has none, at more of the page. */
        val REACHES = listOf(Offset(150f, 36f), Offset(400f, 160f))

        /** Pixels a point: 300 dpi. */
        const val SHARP = 300f / 72f
        const val MAX_PIXELS = 1800f
        const val SURE = 0.8f
        const val NEAREST = 3
        const val DIRTY = 0.2f
    }
}

/** The print of one document, read where it is asked for and kept. [sizes] are those of its pages. */
class DocumentPrint(
    private val reader: PrintReader,
    private val file: File,
    private val password: String,
    private val sizes: List<Rect>
) {

    private val digital = mutableMapOf<Int, PagePrint?>()
    private val scanned = mutableMapOf<Int, List<PrintRun>>()
    private val searched = mutableSetOf<Pair<Int, Rect>>()
    private val lock = Mutex()

    /** What is printed on [page]; on a scan at least what is around [box]. */
    suspend fun near(page: Int, box: Rect): PagePrint = lock.withLock {
        val size = sizes.getOrNull(page) ?: return PagePrint(emptyList())
        if (page !in digital) digital[page] = reader.digital(file, password, page)
        digital[page]?.let { return it }
        if (page to box !in searched) {
            val known = scanned[page].orEmpty()
            scanned[page] = known + reader.scanned(file, password, page, size, box, known)
            searched += page to box
        }
        PagePrint(scanned[page].orEmpty())
    }

    /**
     * How the text in the boxes of [form] looks: like the print beside each, with what the user chose for it.
     * With [onlyPage] the boxes of the other pages are left out.
     */
    suspend fun stylesFor(
        form: PdfForm,
        plan: EditPlan,
        onlyPage: Int? = null
    ): Map<FormWidget, FormTextStyle> {
        // Totals the form works out itself stand among the typed answers, and have to look like them.
        val typed = form.withTotals(plan.fields)
        return typed.entries.flatMap { (name, value) ->
            val field = form.field(name)?.takeIf { it.takesText } ?: return@flatMap emptyList()
            field.widgets.filter { !it.isHidden && (onlyPage == null || it.page == onlyPage) }.map { widget ->
                val print = near(widget.page, widget.box)
                val near = print.styleFor(widget.box, field.shown(value)) ?: field.style
                widget to (plan.looks[name] ?: TypedLook()).over(near)
            }
        }.toMap()
    }
}
