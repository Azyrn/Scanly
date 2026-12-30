/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import androidx.compose.ui.geometry.Rect
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.skeler.scanely.core.ocr.paddle.PaddleLineReader
import com.skeler.scanely.core.ocr.paddle.PaddleModelStore
import com.skeler.scanely.core.ocr.paddle.PaddleOcrEngine
import com.skeler.scanely.core.pdfeditor.engine.PageText
import com.skeler.scanely.core.pdfeditor.engine.PdfPageReader
import com.skeler.scanely.core.pdfeditor.engine.PlacedText
import com.skeler.scanely.core.pdfeditor.form.DocumentPrint
import com.skeler.scanely.core.pdfeditor.form.FormAppearance
import com.skeler.scanely.core.pdfeditor.form.FormFieldType
import com.skeler.scanely.core.pdfeditor.form.FormFiller
import com.skeler.scanely.core.pdfeditor.form.FormTextStyle
import com.skeler.scanely.core.pdfeditor.form.PagePrint
import com.skeler.scanely.core.pdfeditor.form.PrintFace
import com.skeler.scanely.core.pdfeditor.form.PrintReader
import com.skeler.scanely.core.pdfeditor.form.lumaOf
import com.skeler.scanely.core.pdftools.pdf2office.exact.OfficeFamily
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Text typed on a scan has to look like its print: here a page of known print is scanned, and read back. */
@RunWith(AndroidJUnit4::class)
class PrintMatchTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dir = File(context.cacheDir, "print-match").apply { mkdirs() }
    private val pages = PdfPageReader(context)
    private val pageText = PageText(context)
    private val lines = PaddleLineReader(PaddleOcrEngine(context, PaddleModelStore(context, dagger.Lazy { OkHttpClient() })))
    private val reader = PrintReader(pages, lines, pageText)

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun aScannedLabelTellsItsFaceSizeAndColour() = runBlocking {
        val cases = listOf(
            "Name of the employer" to FormTextStyle(PrintFace(), 8f, Color.BLACK),
            "Address and postal code" to FormTextStyle(PrintFace(OfficeFamily.TIMES), 11f, Color.BLACK),
            "Total amount to be paid" to FormTextStyle(PrintFace(isBold = true), 9f, Color.rgb(20, 40, 140)),
            "\u0627\u0644\u0627\u0633\u0645 \u0627\u0644\u0643\u0627\u0645\u0644" to
                FormTextStyle(PrintFace(OfficeFamily.TIMES), 12f, Color.BLACK)
        )
        val scan = scanOf { canvas ->
            cases.forEachIndexed { i, (text, style) ->
                pageText.draw(canvas, PlacedText(Rect(40f, 0f, 300f, 20f), text, style, 100f + i * 150f, isOneLine = true))
            }
        }
        cases.forEachIndexed { i, (text, style) ->
            val field = Rect(330f, 85f + i * 150f, 500f, 102f + i * 150f)
            val found = PagePrint(reader.scanned(scan, "", 0, PAGE, field)).styleFor(field, text)!!
            assertEquals(text, style.sizePt, found.sizePt, 0.5f)
            assertEquals(text, style.face.isBold, found.face.isBold)
            assertEquals(text, style.face.family, found.face.family)
            assertEquals("$text is ${Integer.toHexString(found.argb)}", 0f, apart(style.argb, found.argb), 45f)
        }
    }

    @Test
    fun anEmptyScanTellsNothing() = runBlocking {
        val field = Rect(100f, 100f, 300f, 120f)
        assertTrue(reader.scanned(scanOf { }, "", 0, PAGE, field).isEmpty())
    }

    /**
     * Compares both ways of reading real forms: `-e print <folder>` of PDFs with fields. The page's own text is the
     * truth, and its picture has to give the same. Leaves print.tsv in the app's external files.
     */
    @Test
    fun realForms() = runBlocking {
        val folder = InstrumentationRegistry.getArguments().getString("print")
        assumeTrue(folder != null)
        val out = File(context.getExternalFilesDir(null), "forms").apply { mkdirs() }
        val report = File(out, "print.tsv").apply { writeText("form\tpage\tfield\ttrue\tscan\tms\n") }
        val step = InstrumentationRegistry.getArguments().getString("step")?.toInt() ?: 6
        File(folder!!).listFiles { file -> file.extension == "pdf" }!!.sorted().forEach { file ->
            val form = FormFiller(FormAppearance(pageText)).read(file, "") ?: return@forEach
            val blank = File(dir, "blank.pdf")
            val size = pages.pageGeometries(file)!!.first().let { Rect(0f, 0f, it.widthPt, it.heightPt) }
            val truth = reader.digital(file, "", 0) ?: return@forEach
            pages.renderPage(file, 0, (size.width * SCAN_SCALE).toInt())!!.asPage(blank, size)
            val scan = DocumentPrint(reader, blank, "", listOf(size))
            form.fillable.filter { it.type == FormFieldType.TEXT }.flatMap { it.widgets }.filter { it.page == 0 }
                .filterIndexed { i, _ -> i % step == 0 }.forEach { widget ->
                    val started = System.nanoTime()
                    val scanned = scan.near(0, widget.box).styleFor(widget.box, "Rabat")
                    val took = (System.nanoTime() - started) / 1_000_000
                    val own = truth.styleFor(widget.box, "Rabat")
                    report.appendText("${file.name}\t0\t${widget.box}\t${own?.shown()}\t${scanned?.shown()}\t$took\n")
                }
        }
        assertTrue(report.readLines().size > 1)
    }

    private fun FormTextStyle.shown() =
        "${face.family}${if (face.isBold) " bold" else ""} $sizePt ${Integer.toHexString(argb)}"

    private fun apart(a: Int, b: Int): Float = maxOf(
        kotlin.math.abs(Color.red(a) - Color.red(b)),
        kotlin.math.abs(Color.blue(a) - Color.blue(b)),
        kotlin.math.abs(lumaOf(a) - lumaOf(b))
    ).toFloat()

    /** A page drawn at 200 dpi on slightly grey paper, as nothing but a picture in a PDF. */
    private fun scanOf(draw: (Canvas) -> Unit): File {
        val picture = Bitmap.createBitmap(
            (PAGE.width * SCAN_SCALE).toInt(), (PAGE.height * SCAN_SCALE).toInt(), Bitmap.Config.ARGB_8888
        )
        picture.eraseColor(Color.rgb(246, 245, 240))
        Canvas(picture).apply {
            scale(SCAN_SCALE, SCAN_SCALE)
            draw(this)
        }
        return File(dir, "scan.pdf").also { picture.asPage(it, PAGE) }
    }

    private fun Bitmap.asPage(file: File, size: Rect) {
        val document = PdfDocument()
        val page = document.startPage(PdfDocument.PageInfo.Builder(size.width.toInt(), size.height.toInt(), 1).create())
        page.canvas.drawBitmap(this, null, android.graphics.RectF(0f, 0f, size.width, size.height), null)
        document.finishPage(page)
        file.outputStream().use(document::writeTo)
        document.close()
    }

    private companion object {
        const val SCAN_SCALE = 200f / 72f
        val PAGE = Rect(0f, 0f, 595f, 842f)
    }
}
