package com.skeler.scanely.core.pdfeditor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.skeler.scanely.core.pdfeditor.engine.OverlayComposer
import com.skeler.scanely.core.pdfeditor.engine.PageGeometry
import com.skeler.scanely.core.pdfeditor.engine.PageText
import com.skeler.scanely.core.pdfeditor.engine.PdfPageReader
import com.skeler.scanely.core.pdfeditor.engine.QpdfEngine
import com.skeler.scanely.core.pdfeditor.engine.QpdfResult
import com.skeler.scanely.core.pdfeditor.form.FormAppearance
import com.skeler.scanely.core.pdfeditor.form.FormField
import com.skeler.scanely.core.pdfeditor.form.FormFieldType
import com.skeler.scanely.core.pdfeditor.form.FormFiller
import com.skeler.scanely.core.pdfeditor.form.FormInput
import com.skeler.scanely.core.pdfeditor.form.PaperForm
import com.skeler.scanely.core.pdfeditor.form.PdfForm
import com.skeler.scanely.core.pdfeditor.form.PrintFace
import com.skeler.scanely.core.pdfeditor.form.onState
import com.skeler.scanely.core.pdfeditor.model.OfficialFont
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import com.skeler.scanely.core.pdfeditor.stamp.StampPress
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.tan
import androidx.compose.ui.graphics.Color as Compose

/** Values typed into a PDF form must be stored in its fields and drawn where the fields are. */
@RunWith(AndroidJUnit4::class)
class FormFillTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "form-fill-test").apply { mkdirs() }
    private val filler = FormFiller(FormAppearance(PageText(context)))
    private val reader = PdfPageReader(context)
    private val blank by lazy { File(dir, "form.pdf").apply { writeText(FORM) } }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun read(file: File, password: String = "") = runBlocking { filler.read(file, password) }

    private fun fill(vararg values: Pair<String, String>, lock: Boolean = false, input: File = blank): File = runBlocking {
        val out = File(dir, "filled-${System.nanoTime()}.pdf")
        assertEquals(QpdfResult.Ok, filler.fill(input, out, mapOf(*values), dir, lock = lock))
        out
    }

    /** Dark pixels in [box] of page [page], drawn at two pixels a point. */
    private fun ink(file: File, page: Int, box: Rect): Int = runBlocking {
        val width = reader.pageGeometries(file)!![page].widthPt
        val bitmap = reader.renderPage(file, page, (width * 2).toInt())!!
        var dark = 0
        for (x in (box.left * 2).toInt() until (box.right * 2).toInt()) {
            for (y in (box.top * 2).toInt() until (box.bottom * 2).toInt()) {
                if (Color.luminance(bitmap.getPixel(x, y)) < 0.4f) dark++
            }
        }
        dark
    }

    @Test
    fun theFormIsReadWithItsTypesValuesAndPlaces() {
        val form = read(blank)!!

        assertEquals(
            listOf("person.name", "code", "notes", "agree", "sex", "land", "total", "sum", "turned"),
            form.fields.map { it.name }
        )
        val name = form.field("person.name")!!
        assertEquals("Full name", name.label)
        assertEquals("Old", name.value)
        assertEquals(Rect(50f, 72f, 250f, 92f), name.widgets.single().box)
        assertTrue(form.field("code")!!.isComb)
        assertEquals(FormInput.MULTILINE, form.field("notes")!!.input)
        assertEquals(FormFieldType.CHECK_BOX, form.field("agree")!!.type)
        assertEquals(listOf("M", "F"), form.field("sex")!!.widgets.map { it.onState })
        assertEquals("Morocco", form.field("land")!!.shown("MA"))
        assertTrue("a total is only typed by hand here", form.field("total")!!.isFillable)
        // The page is turned a quarter clockwise, so the box is measured on the page as shown.
        assertEquals(Rect(100f, 50f, 130f, 250f), form.field("turned")!!.widgets.single().box)
        assertEquals("agree", form.at(0, Offset(47f, 215f))!!.first.name)
        assertEquals("notes", form.after("code")!!.name)
    }

    @Test
    fun valuesAreStoredInTheFieldsAndDrawn() {
        val filled = fill(
            "person.name" to "José Ångström",
            "code" to "AB123",
            "notes" to "First line\nSecond line",
            "agree" to "Yes",
            "sex" to "F",
            "land" to "MA",
            "turned" to "Sideways"
        )

        val form = read(filled)!!
        assertEquals("José Ångström", form.field("person.name")!!.value)
        assertEquals("F", form.field("sex")!!.value)
        assertEquals("MA", form.field("land")!!.value)
        form.fields.filter { it.type != FormFieldType.RADIO && it.name !in setOf("total", "sum") }.forEach { field ->
            val widget = field.widgets.single()
            assertTrue("${field.name} is not drawn", ink(filled, widget.page, widget.box) > 20)
        }
        val (male, female) = form.field("sex")!!.widgets
        assertTrue(ink(filled, 0, female.box) > 20)
        assertEquals(0, ink(filled, 0, male.box))
    }

    @Test
    fun aFramedRowOfCellsKeepsTheLinesBetweenThem() {
        val framed = File(dir, "framed.pdf")
        framed.writeText(FORM.replace("/MaxLen 8", "/MaxLen 8 /MK << /BC [0 0 0] >>"))

        val filled = fill("code" to "A", input = framed)

        // Between the seventh cell and the eighth, far from the letter.
        assertTrue(ink(filled, 0, Rect(224f, 114f, 226f, 126f)) > 10)
        assertEquals(0, ink(filled, 0, Rect(230f, 114f, 245f, 126f)))
    }

    @Test
    fun arabicIsStoredAsTypedAndDrawnFromTheRight() {
        val filled = fill("person.name" to "محمد")

        assertEquals("محمد", read(filled)!!.field("person.name")!!.value)
        val box = read(filled)!!.field("person.name")!!.widgets.single().box
        assertTrue(ink(filled, 0, box.copy(left = box.center.x)) > 20)
        assertEquals(0, ink(filled, 0, box.copy(right = box.center.x)))
    }

    @Test
    fun aHiddenTotalAppearsOnceThereIsSomethingToAdd() {
        val box = read(blank)!!.field("sum")!!.widgets.single().also { assertTrue(it.isHidden) }.box

        val filled = fill("code" to "40")
        assertEquals("40", read(filled)!!.field("sum")!!.value)
        assertFalse(read(filled)!!.field("sum")!!.widgets.single().isHidden)
        assertTrue(ink(filled, 0, box) > 20)
        assertTrue(ink(fill("code" to "40", lock = true), 0, box) > 20)

        val cleared = fill("code" to "", input = filled)
        assertTrue(read(cleared)!!.field("sum")!!.widgets.single().isHidden)
        assertEquals(0, ink(cleared, 0, box))
        assertEquals(0, ink(fill("person.name" to "x"), 0, box))
    }

    @Test
    fun aFieldIsWrittenInTheFontAndWeightItsFormSets() {
        fun inkWith(font: String): Int {
            val form = File(dir, "$font.pdf").apply { writeText(FORM.replace("/Helv 0 Tf", "/$font 12 Tf")) }
            return ink(fill("person.name" to "Millimetre", input = form), 0, Rect(50f, 72f, 250f, 92f))
        }
        assertTrue("bold is not bolder", inkWith("HeBo") > inkWith("Helv") * 1.2f)
    }

    @Test
    fun textWrittenOnPaperKeepsTheSpacingOfItsFont() = runBlocking {
        val text = "Illinois will fill it in"
        val size = 7f
        val overlay = OverlayComposer(PageText(context), StampPress(context)).compose(
            listOf(PageGeometry(300f, 400f)),
            mapOf(0 to listOf(PdfEdit.TextBox(0, Rect(20f, 40f, 280f, 50f), text, PrintFace(), size, Compose.Black, 48f))),
            emptyMap(),
            File(dir, "overlay.pdf")
        )!!
        val boxes = reader.withTextLayer(overlay, 0) { layer -> (0 until layer.charCount).mapNotNull(layer::charBox) }!!
        val paint = Paint().apply {
            typeface = Typeface.createFromAsset(context.assets, OfficialFont.SANS.assetPath)
            textSize = 1000f
        }
        assertEquals(paint.measureText(text) * size / 1000, boxes.maxOf { it.right } - 20f, 0.6f)
    }

    @Test
    fun aLockedCopyKeepsTheLookAndNoFields() {
        val filled = fill("person.name" to "Kept", "agree" to "Yes", "turned" to "Sideways", lock = true)

        assertNull(read(filled))
        val form = read(blank)!!
        listOf("person.name", "agree", "turned").forEach { name ->
            val widget = form.field(name)!!.widgets.single()
            assertTrue("$name is gone", ink(filled, widget.page, widget.box) > 20)
        }
        assertTrue(runBlocking { reader.plainText(filled, 0) }.orEmpty().contains("Kept"))
    }

    @Test
    fun anEmptiedFieldAndASwitchedOffBoxShowNothing() {
        val filled = fill("person.name" to "Someone", "agree" to "Yes")
        val cleared = fill("person.name" to "", "agree" to FormField.OFF, input = filled)

        val form = read(cleared)!!
        assertEquals("", form.field("person.name")!!.value)
        listOf("person.name", "agree").forEach { name ->
            assertEquals(name, 0, ink(cleared, 0, form.field(name)!!.widgets.single().box))
        }
    }

    @Test
    fun aLockedFileIsFilledAndStaysLocked() = runBlocking {
        val locked = File(dir, "locked.pdf")
        QpdfEngine().encrypt(blank, locked, "secret", "secret")
        val out = File(dir, "locked-filled.pdf")

        assertEquals(QpdfResult.Ok, filler.fill(locked, out, mapOf("person.name" to "Me"), dir, password = "secret"))

        assertNull(read(out))
        assertEquals("Me", read(out, "secret")!!.field("person.name")!!.value)
    }

    @Test
    fun onePageAloneIsThatPageFilled() = runBlocking {
        val out = File(dir, "page.pdf")
        filler.fill(blank, out, mapOf("turned" to "Sideways"), dir, lock = true, onlyPage = 1)

        assertEquals(1, reader.pageCount(out))
        assertTrue(ink(out, 0, Rect(100f, 50f, 130f, 250f)) > 20)
    }

    @Test
    fun aDocumentWithoutAFormHasNone() {
        val plain = File(dir, "plain.pdf").apply { writeText(FORM.replace("/AcroForm 3 0 R", "")) }

        assertNull(read(plain))
        assertFalse(read(blank)!!.isXfaOnly)
    }

    /**
     * Fills every field of the real forms in a folder and leaves the results beside them for desktop readers:
     * With `-e words "a|b"` text fields get those in turn.
     *
     * `adb shell am instrument -e forms /data/local/tmp/forms -e class …FormFillTest#realForms …`
     */
    @Test
    fun realForms() = runBlocking {
        val folder = InstrumentationRegistry.getArguments().getString("forms")
        assumeTrue(folder != null)
        val out = File(context.getExternalFilesDir(null), "forms").apply { mkdirs() }
        File(folder!!).listFiles { file -> file.extension == "pdf" }!!.sorted().forEach { file ->
            val started = System.nanoTime()
            val form = read(file)
            if (form == null) {
                File(out, "${file.nameWithoutExtension}.none").createNewFile()
                return@forEach
            }
            val read = System.nanoTime()
            val values = form.fillable.associate { it.name to sample(it, form) }.filterValues { it.isNotEmpty() }
            listOf(false, true).forEach { lock ->
                val target = File(out, "${file.nameWithoutExtension}-${if (lock) "locked" else "open"}.pdf")
                assertEquals(file.name, QpdfResult.Ok, filler.fill(file, target, values, dir, lock = lock, form = form))
            }
            val written = System.nanoTime()
            val preview = File(dir, "preview.pdf")
            filler.fill(file, preview, values, dir, lock = true, onlyPage = 0, form = form)
            reader.renderPage(preview, 0, PREVIEW_PX)!!.save(File(out, "${file.nameWithoutExtension}.png"))
            val shown = System.nanoTime()
            File(out, "${file.nameWithoutExtension}.txt").writeText(
                "fields ${form.fields.size}, fillable ${form.fillable.size}, redraw ${form.needsDrawing}, " +
                    "read ${(read - started) / MS} ms, two saves ${(written - read) / MS} ms, preview ${(shown - written) / MS} ms\n" +
                    form.fillable.joinToString("\n") { "${it.type} ${it.input} ${it.name} | ${it.label} | ${values[it.name]}" }
            )
        }
    }

    /**
     * The same forms as paper: their fields are removed, each is tapped in its middle and written on, and
     * paper.tsv lists how far that lands from where the field's own text goes. With `-e tilt 1.5` the pages are
     * turned by as many degrees first, as on a crooked scan.
     */
    @Test
    fun realFormsAsPaper() = runBlocking {
        val folder = InstrumentationRegistry.getArguments().getString("paper")
        assumeTrue(folder != null)
        val tilt = InstrumentationRegistry.getArguments().getString("tilt")?.toFloat() ?: 0f
        val out = File(context.getExternalFilesDir(null), "forms").apply { mkdirs() }
        val report = File(out, "paper.tsv").apply { writeText("form\tpage\tfield\theight\tset\tsize\tdown\tright\tcell\ttilt\n") }
        File(folder!!).listFiles { file -> file.extension == "pdf" }!!.sorted().forEach { file ->
            val form = read(file) ?: return@forEach
            val paper = File(dir, "paper.pdf")
            assertEquals(QpdfResult.Ok, filler.fill(file, paper, emptyMap(), dir, lock = true, form = form))
            val pages = reader.pageGeometries(paper)!!
            val written = pages.indices.associateWith { page ->
                val scan = reader.renderPage(paper, page, PREVIEW_PX)!!.turned(tilt)
                if (page == 0 && tilt != 0f) scan.save(File(out, "${file.nameWithoutExtension}-scan.png"))
                val image = PaperForm(scan, pages[page].widthPt)
                val turn = Matrix().apply { setRotate(tilt, pages[page].widthPt / 2, pages[page].heightPt / 2) }
                fun onScan(x: Float, y: Float) = floatArrayOf(x, y).also(turn::mapPoints).let { (a, b) -> Offset(a, b) }
                form.fillable.filter { it.type == FormFieldType.TEXT && it.input != FormInput.MULTILINE && !it.isComb }
                    .flatMap { field -> field.widgets.filter { it.page == page && !it.isHidden }.map { field to it.box } }
                    .mapNotNull { (field, box) ->
                        val spot = image.spotAt(onScan(box.center.x, box.center.y))
                        if (spot == null || spot.isSquare) {
                            report.appendText("${file.name}\t$page\t${field.name}\t${box.height}\t-\t-\t-\t-\t-\t-\n")
                            return@mapNotNull null
                        }
                        val line = spot.lineOf(10f)
                        val drop = if (field.style.face.isBold) 0.388f else 0.371f
                        val own = box.center.y + drop * (field.style.sizePt.takeIf { it > 0 } ?: line.sizePt)
                        val start = onScan(box.left, own)
                        val there = start.y + (spot.box.left - start.x) * tan(Math.toRadians(tilt.toDouble())).toFloat()
                        report.appendText(
                            listOf(
                                file.name, page, field.name, box.height, field.style.sizePt, line.sizePt,
                                line.baselinePt - there, spot.box.left - start.x, spot.isCell, spot.tiltDegrees
                            ).joinToString("\t", postfix = "\n")
                        )
                        PdfEdit.TextBox(
                            page, Rect(spot.box.left + 2, line.baselinePt - 9, spot.box.right, line.baselinePt + 3),
                            sample(field, form).ifEmpty { "x" }, PrintFace(), line.sizePt, Compose.Black, line.baselinePt, spot.tiltDegrees, true
                        )
                    }
            }
            val overlay = OverlayComposer(PageText(context), StampPress(context)).compose(pages, written, emptyMap(), File(dir, "overlay.pdf"))!!
            overlay.copyTo(File(out, "${file.nameWithoutExtension}-paper-over.pdf"), overwrite = true)
            paper.copyTo(File(out, "${file.nameWithoutExtension}-paper.pdf"), overwrite = true)
        }
    }

    private fun Bitmap.turned(degrees: Float): Bitmap {
        if (degrees == 0f) return this
        val turned = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(turned).apply {
            drawColor(Color.WHITE)
            rotate(degrees, width / 2f, height / 2f)
            drawBitmap(this@turned, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        return turned
    }

    private fun sample(field: FormField, form: PdfForm): String = when (field.type) {
        FormFieldType.CHECK_BOX, FormFieldType.RADIO -> field.widgets.last().onState
        FormFieldType.CHOICE -> field.options.lastOrNull { it.value.isNotBlank() }?.value.orEmpty()
        FormFieldType.TEXT -> {
            val words = InstrumentationRegistry.getArguments().getString("words")?.split('|')
                ?: listOf("Zoë 42", "محمد بن علي", "İzmir Ñuñoa", "Привет")
            val text = words[form.fillable.indexOf(field) % words.size]
            if (field.maxLength in 1..text.length) "123456789012345678".take(field.maxLength) else text
        }
        else -> ""
    }

    private fun Bitmap.save(file: File) = file.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }

    private companion object {
        const val PREVIEW_PX = 1200
        const val MS = 1_000_000

        /** Two pages, the second turned; no cross-reference table, which both libraries rebuild. */
        val FORM = """
            %PDF-1.7
            1 0 obj
            << /Type /Catalog /Pages 2 0 R /AcroForm 3 0 R >>
            endobj
            2 0 obj
            << /Type /Pages /Kids [4 0 R 5 0 R] /Count 2 >>
            endobj
            3 0 obj
            << /Fields [6 0 R 8 0 R 9 0 R 10 0 R 11 0 R 14 0 R 15 0 R 18 0 R 16 0 R] /CO [18 0 R] /DA (/Helv 0 Tf 0 g) >>
            endobj
            4 0 obj
            << /Type /Page /Parent 2 0 R /MediaBox [0 0 300 400] /Resources << >>
               /Annots [7 0 R 8 0 R 9 0 R 10 0 R 12 0 R 13 0 R 14 0 R 15 0 R 18 0 R] >>
            endobj
            5 0 obj
            << /Type /Page /Parent 2 0 R /MediaBox [0 0 300 400] /Rotate 90 /Resources << >> /Annots [16 0 R] >>
            endobj
            6 0 obj
            << /T (person) /Kids [7 0 R] >>
            endobj
            7 0 obj
            << /Type /Annot /Subtype /Widget /Parent 6 0 R /FT /Tx /T (name) /TU (Full name) /V (Old)
               /Rect [50 308 250 328] /F 4 >>
            endobj
            8 0 obj
            << /Type /Annot /Subtype /Widget /FT /Tx /T (code) /Ff 16777216 /MaxLen 8 /Rect [50 270 250 290] /F 4 >>
            endobj
            9 0 obj
            << /Type /Annot /Subtype /Widget /FT /Tx /T (notes) /Ff 4096 /Rect [50 200 250 250] /F 4 >>
            endobj
            10 0 obj
            << /Type /Annot /Subtype /Widget /FT /Btn /T (agree) /Rect [50 178 64 192] /F 4 >>
            endobj
            11 0 obj
            << /FT /Btn /T (sex) /Ff 49152 /Kids [12 0 R 13 0 R] >>
            endobj
            12 0 obj
            << /Type /Annot /Subtype /Widget /Parent 11 0 R /Rect [50 150 64 164] /F 4 /AS /Off /AP << /N << /M 17 0 R >> >> >>
            endobj
            13 0 obj
            << /Type /Annot /Subtype /Widget /Parent 11 0 R /Rect [90 150 104 164] /F 4 /AS /Off /AP << /N << /F 17 0 R >> >> >>
            endobj
            14 0 obj
            << /Type /Annot /Subtype /Widget /FT /Ch /T (land) /Ff 131072 /Opt [[(FR) (France)] [(MA) (Morocco)]]
               /Rect [50 120 250 140] /F 4 >>
            endobj
            15 0 obj
            << /Type /Annot /Subtype /Widget /FT /Tx /T (total) /Ff 1 /AA << /C << /S /JavaScript /JS (x) >> >>
               /Rect [50 90 250 110] /F 4 >>
            endobj
            16 0 obj
            << /Type /Annot /Subtype /Widget /FT /Tx /T (turned) /MK << >> /Rect [50 100 250 130] /F 4 >>
            endobj
            17 0 obj
            << /Type /XObject /Subtype /Form /BBox [0 0 14 14] /Length 15 >>
            stream
            2 2 10 10 re f 
            endstream
            endobj
            18 0 obj
            << /Type /Annot /Subtype /Widget /FT /Tx /T (sum) /Ff 1 /Rect [50 60 250 80] /F 6
               /AA << /C << /S /JavaScript /JS (AFSimple_Calculate\("SUM", new Array \("code"\)\);) >>
                      /V << /S /JavaScript /JS (event.target.hidden = \(this.getField\("code"\).value==""\);) >> >> >>
            endobj
            trailer
            << /Root 1 0 R /Size 19 >>
            %%EOF
        """.trimIndent()
    }
}
