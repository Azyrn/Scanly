package com.skeler.scanely.core.pdftools.qa

import android.graphics.Bitmap
import android.net.Uri
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.skeler.scanely.core.ai.ConversionCharges
import com.skeler.scanely.core.ocr.paddle.PaddleLineReader
import com.skeler.scanely.core.ocr.paddle.PaddleModelStore
import com.skeler.scanely.core.ocr.paddle.PaddleOcrEngine
import com.skeler.scanely.core.pdfeditor.PdfEditorSession
import com.skeler.scanely.core.pdfeditor.PdfOpenResult
import com.skeler.scanely.core.pdfeditor.engine.CompressionLevel
import com.skeler.scanely.core.pdfeditor.engine.OverlayComposer
import com.skeler.scanely.core.pdfeditor.engine.PageText
import com.skeler.scanely.core.pdfeditor.engine.PdfEditResult
import com.skeler.scanely.core.pdfeditor.engine.PdfEditorEngine
import com.skeler.scanely.core.pdfeditor.engine.PdfPageReader
import com.skeler.scanely.core.pdfeditor.engine.QpdfEngine
import com.skeler.scanely.core.pdfeditor.form.FormAppearance
import com.skeler.scanely.core.pdfeditor.form.FormFiller
import com.skeler.scanely.core.pdfeditor.form.PrintReader
import com.skeler.scanely.core.pdfeditor.form.face
import com.skeler.scanely.core.pdfeditor.model.InkStroke
import com.skeler.scanely.core.pdfeditor.model.LineStyle
import com.skeler.scanely.core.pdfeditor.model.OfficialFont
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import com.skeler.scanely.core.pdfeditor.model.ShapeKind
import com.skeler.scanely.core.pdfeditor.signature.PdfSigner
import com.skeler.scanely.core.pdfeditor.signature.Pkcs12Loader
import com.skeler.scanely.core.pdfeditor.signature.Pkcs12Result
import com.skeler.scanely.core.pdfeditor.signature.SignRequest
import com.skeler.scanely.core.pdfeditor.signature.SignResult
import com.skeler.scanely.core.pdfeditor.signature.SignatureAppearance
import com.skeler.scanely.core.pdfeditor.stamp.StampPress
import com.skeler.scanely.core.pdftools.ImportedFile
import com.skeler.scanely.core.pdftools.MIME_PDF
import com.skeler.scanely.core.pdftools.OutputValidator
import com.skeler.scanely.core.pdftools.PdfTool
import com.skeler.scanely.core.pdftools.PdfToolEngine
import com.skeler.scanely.core.pdftools.ProbeResult
import com.skeler.scanely.core.pdftools.ToolDocument
import com.skeler.scanely.core.pdftools.ToolException
import com.skeler.scanely.core.pdftools.ToolJobInput
import com.skeler.scanely.core.pdftools.ToolOutput
import com.skeler.scanely.core.pdftools.ToolResult
import com.skeler.scanely.core.pdftools.ToolWorkspace
import com.skeler.scanely.core.pdftools.html2pdf.HtmlRenderer
import com.skeler.scanely.core.pdftools.html2pdf.HtmlToPdfJob
import com.skeler.scanely.core.pdftools.html2pdf.HtmlToPdfOptions
import com.skeler.scanely.core.pdftools.image.ImagePageMargin
import com.skeler.scanely.core.pdftools.image.ImagePageOrientation
import com.skeler.scanely.core.pdftools.image.ImagePageSize
import com.skeler.scanely.core.pdftools.image.ImageToPdfJob
import com.skeler.scanely.core.pdftools.image.ImageToPdfSettings
import com.skeler.scanely.core.pdftools.image.JpgQuality
import com.skeler.scanely.core.pdftools.image.PdfToJpgJob
import com.skeler.scanely.core.pdftools.imagetools.CompressImageJob
import com.skeler.scanely.core.pdftools.imagetools.ConvertFromJpgJob
import com.skeler.scanely.core.pdftools.imagetools.ConvertToJpgJob
import com.skeler.scanely.core.pdftools.imagetools.ImageBatch
import com.skeler.scanely.core.pdftools.imagetools.ImageCodec
import com.skeler.scanely.core.pdftools.imagetools.ImageTarget
import com.skeler.scanely.core.pdftools.imagetools.ResizeImageJob
import com.skeler.scanely.core.pdftools.imagetools.ResizeMode
import com.skeler.scanely.core.pdftools.organize.MergeJob
import com.skeler.scanely.core.pdftools.organize.PageRanges
import com.skeler.scanely.core.pdftools.organize.RangeParse
import com.skeler.scanely.core.pdftools.organize.SplitJob
import com.skeler.scanely.core.pdftools.organize.SplitMode
import com.skeler.scanely.core.pdftools.pdf2md.ScannedPages
import com.skeler.scanely.core.pdftools.pdf2md.StructuredTextJob
import com.skeler.scanely.core.pdftools.pdf2office.ModelTables
import com.skeler.scanely.core.pdftools.pdf2office.OfficePageSource
import com.skeler.scanely.core.pdftools.repair.RepairJob
import com.skeler.scanely.core.pdftools.stamp.NumberFormat
import com.skeler.scanely.core.pdftools.stamp.NumberPosition
import com.skeler.scanely.core.pdftools.stamp.PageNumbersJob
import com.skeler.scanely.core.pdftools.stamp.PageNumbersOptions
import com.skeler.scanely.core.pdftools.stamp.StampLayer
import com.skeler.scanely.core.pdftools.stamp.StampRunner
import com.skeler.scanely.core.pdftools.stamp.WatermarkJob
import com.skeler.scanely.core.pdftools.stamp.WatermarkMark
import com.skeler.scanely.core.pdftools.stamp.WatermarkOptions
import com.skeler.scanely.core.pdftools.stamp.WatermarkPlacement
import com.skeler.scanely.core.pdftools.text.ExtractTextJob
import com.skeler.scanely.core.pdftools.text.TextFormat
import com.skeler.scanely.core.reports.FailureReporter
import com.skeler.scanely.ui.pdftools.ToolRunGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Driver for scripts/pdfqa/bench.py, not a regression test: runs the jobs it pushed to
 * `files/pdfqa/jobs.jsonl` and appends one JSON line per job to `results.jsonl`. Each job goes
 * through the same steps as the tool screen — import, probe with its password, the job class, and
 * ToolRunGuard's time limit and output check — from the main thread, as the ViewModel starts it,
 * so the longest main-thread stall is the freeze a user would feel.
 */
@RunWith(AndroidJUnit4::class)
class ToolBench {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val base = File(context.filesDir, "pdfqa")
    private val reader = PdfPageReader(context)
    private val workspace = ToolWorkspace(context)
    private val qpdf = QpdfEngine()
    private val engine = PdfToolEngine(qpdf, reader, workspace)
    private val stamper = StampRunner(reader, qpdf, workspace)
    private val batch = ImageBatch(ImageCodec(context), workspace)
    private val ocr by lazy { PaddleOcrEngine(context, PaddleModelStore(context, dagger.Lazy { OkHttpClient() })) }
    private val structured by lazy {
        StructuredTextJob(context, workspace, OfficePageSource(reader, ModelTables(reader, ocr)), ScannedPages(PaddleLineReader(ocr)))
    }

    /** No network from here: a failed job's report must not reach the real backend. */
    private inline fun <reified T> offline(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, _, _ ->
            throw IOException("offline bench")
        } as T

    private val guard by lazy {
        ToolRunGuard(OutputValidator(reader), ConversionCharges(offline(), context), FailureReporter(context, offline()))
    }

    @Test
    fun runJobs() = runBlocking {
        val jobs = File(base, "jobs.jsonl")
        assumeTrue("no bench jobs pushed", jobs.isFile)
        val log = File(base, "results.jsonl")
        jobs.readLines().filter { it.isNotBlank() }.map(::JSONObject).forEach { job ->
            log.appendText(JSONObject().put("id", job.getString("id")).put("started", true).toString() + "\n")
            log.appendText(measured(job).toString() + "\n")
        }
    }

    private suspend fun measured(job: JSONObject): JSONObject {
        val id = job.getString("id")
        val result = JSONObject().put("id", id).put("tool", job.getString("tool"))
        val out = File(base, "out/$id").apply { deleteRecursively(); mkdirs() }
        val run = workspace.newRun()
        Runtime.getRuntime().gc()
        val before = Debug.getPss()
        val peak = AtomicLong(before)
        val stall = AtomicLong()
        val watching = AtomicBoolean(true)
        val sampler = Thread { while (watching.get()) { peak.accumulateAndGet(Debug.getPss(), ::maxOf); Thread.sleep(100) } }
        val heartbeat = Thread {
            val main = Handler(Looper.getMainLooper())
            while (watching.get()) {
                val sent = SystemClock.uptimeMillis()
                val seen = AtomicBoolean(false)
                main.post { stall.accumulateAndGet(SystemClock.uptimeMillis() - sent, ::maxOf); seen.set(true) }
                while (!seen.get() && watching.get()) Thread.sleep(4)
                Thread.sleep(8)
            }
        }
        sampler.start()
        heartbeat.start()
        val started = SystemClock.elapsedRealtime()
        var opened = started
        var progressCalls = 0
        try {
            withContext(Dispatchers.Main) {
                supervisorScope {
                    val work = async {
                        val inputs = importAll(job, run)
                        opened = SystemClock.elapsedRealtime()
                        val input = ToolJobInput(inputs.first, inputs.second, run) { progressCalls++ }
                        guard.run(toolOf(job.getString("tool")), inputs.first, inputs.second) {
                            execute(job, input, inputs.first, inputs.second)
                        }
                    }
                    val cancelAfter = job.optLong("cancelAfter", 0)
                    if (cancelAfter > 0) {
                        delay(cancelAfter)
                        val at = SystemClock.elapsedRealtime()
                        work.cancelAndJoin()
                        result.put("status", "CANCELLED").put("cancelMs", SystemClock.elapsedRealtime() - at)
                    } else {
                        val done = work.await()
                        result.put("status", "OK")
                        result.put("notes", JSONArray(done.notes.map { "${context.resources.getResourceEntryName(it.res)}=${it.count}" }))
                        result.put("outputs", JSONArray(done.outputs.map { JSONObject().put("name", it.fileName).put("bytes", it.sizeBytes).put("mime", it.mimeType) }))
                        result.put("_files", done.outputs.size)
                        outputs = done.outputs
                    }
                }
            }
        } catch (e: ToolException) {
            result.put("status", "FAIL").put("failure", e.failure.toString())
        } catch (e: Throwable) {
            result.put("status", "ERROR").put("failure", "${e.javaClass.simpleName}: ${e.message}")
        }
        val ended = SystemClock.elapsedRealtime()
        watching.set(false)
        sampler.join()
        heartbeat.join()
        val moved = outputs.map { it.file.absolutePath }.toSet()
        // Whatever the job left beside its inputs and outputs is scratch it forgot to delete.
        val leftovers = run.walkTopDown().filter { it.isFile && !it.name.startsWith("in-") && it.absolutePath !in moved }
        result.put("leftovers", JSONArray(leftovers.map { it.name }.toList()))
        if (job.optBoolean("keep", true)) outputs.forEach { it.file.renameTo(File(out, it.fileName)) }
        outputs = emptyList()
        workspace.release(run)
        return result.put("openMs", opened - started).put("ms", ended - started).put("pssMb", peak.get() / 1024)
            .put("pssDeltaMb", (peak.get() - before) / 1024).put("stallMs", stall.get()).put("progress", progressCalls)
    }

    @Volatile private var outputs: List<ToolOutput> = emptyList()

    private fun toolOf(name: String): PdfTool = when (name) {
        "split" -> PdfTool.SPLIT
        "html2pdf" -> PdfTool.HTML_TO_PDF
        "protect" -> PdfTool.PROTECT
        else -> PdfTool.EDIT
    }

    /** As PdfToolViewModel.importOne: PDFs are opened with the job's password; Repair and images are only copied. */
    private suspend fun importAll(job: JSONObject, run: File): Pair<List<ToolDocument>, List<ImportedFile>> {
        val names = job.getJSONArray("in").strings()
        val passwords = job.optJSONArray("pw")?.strings().orEmpty()
        val probes = job.getString("tool") !in UNPROBED
        val documents = mutableListOf<ToolDocument>()
        val files = mutableListOf<ImportedFile>()
        names.forEachIndexed { index, name ->
            val file = workspace.import(Uri.fromFile(File(base, "in/$name")), run) {}
            if (!probes) {
                files += file
            } else {
                val password = passwords.getOrElse(index) { "" }
                var probe = engine.probe(file)
                if (probe is ProbeResult.NeedsPassword && password.isNotEmpty()) probe = engine.probe(file, password)
                documents += (probe as? ProbeResult.Opened)?.document ?: throw IOException("asks for a password")
            }
        }
        return documents to files
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private suspend fun execute(job: JSONObject, input: ToolJobInput, documents: List<ToolDocument>, files: List<ImportedFile>): ToolResult {
        val o = job.optJSONObject("o") ?: JSONObject()
        val run = input.run
        val progress = input.onProgress
        return when (val tool = job.getString("tool")) {
            "merge" -> MergeJob(qpdf, workspace).merge(documents, run, progress)
            "split" -> SplitJob(qpdf, workspace).split(documents[0], splitMode(o, documents[0].pageCount), run, progress)
            "rotate" -> engine.rotateAll(documents[0], o.getInt("deg"), run)
            "compress" -> engine.compress(documents[0], CompressionLevel.valueOf(o.getString("level")), run)
            "protect" -> engine.protect(documents[0], o.getString("pw"), run)
            "unlock" -> engine.unlock(documents[0], run)
            "repair" -> RepairJob(context, reader, workspace).repair(input)
            "pdf2jpg" -> PdfToJpgJob(reader, workspace, ImageCodec(context)).pagesToJpg(documents[0], JpgQuality.valueOf(o.optString("q", "NORMAL")), run, progress)
            "images" -> PdfToJpgJob(reader, workspace, ImageCodec(context)).extractImages(documents[0], run, progress)
            "img2pdf" -> ImageToPdfJob(context, workspace).run(
                files,
                ImageToPdfSettings(
                    ImagePageSize.valueOf(o.optString("size", "A4")),
                    ImagePageOrientation.valueOf(o.optString("orientation", "AUTO")),
                    ImagePageMargin.valueOf(o.optString("margin", "NONE"))
                ),
                run,
                progress
            )
            "text" -> ExtractTextJob(context, reader, workspace, structured, ScannedPages(PaddleLineReader(ocr))).extract(
                documents[0],
                o.optBoolean("separators"),
                run,
                TextFormat.valueOf(o.optString("format", "TEXT")),
                onProgress = progress
            )
            "watermark" -> WatermarkJob(context, stamper).watermark(
                input,
                WatermarkOptions(
                    if (o.has("image")) WatermarkMark.Image(Uri.fromFile(File(base, "in/${o.getString("image")}")).toString()) else WatermarkMark.Text(o.getString("text")),
                    WatermarkPlacement.valueOf(o.optString("place", "CENTER")),
                    layer = StampLayer.valueOf(o.optString("layer", "OVER"))
                )
            )
            "numbers" -> PageNumbersJob(context, stamper).number(
                input,
                PageNumbersOptions(
                    NumberPosition.valueOf(o.optString("pos", "BOTTOM_CENTER")),
                    NumberFormat.valueOf(o.optString("format", "PAGE_OF_TOTAL")),
                    o.optInt("start", 1),
                    o.optInt("first", 1)
                )
            )
            "html2pdf" -> HtmlToPdfJob(context, workspace, HtmlRenderer(context), reader, qpdf)
                .convert(input, HtmlToPdfOptions.fromTokens(emptyList()), 0L).result
            "imgcompress" -> CompressImageJob(batch).compress(input, o.optInt("q", CompressImageJob.QUALITY_RECOMMENDED), o.optBoolean("pngToJpg"))
            "tojpg" -> ConvertToJpgJob(batch).convert(input)
            "fromjpg" -> ConvertFromJpgJob(batch).convert(input, ImageTarget.valueOf(o.getString("target")))
            "resize" -> ResizeImageJob(batch).resize(
                input,
                if (o.has("percent")) {
                    ResizeMode.Percent(o.getInt("percent"))
                } else {
                    ResizeMode.Fit(o.optInt("w").takeIf { it > 0 }, o.optInt("h").takeIf { it > 0 }, o.optBoolean("aspect", true), o.optBoolean("noEnlarge", true))
                }
            )
            "editor" -> editor(job, o, run)
            else -> error("unknown tool $tool")
        }
    }

    private fun splitMode(o: JSONObject, pages: Int): SplitMode {
        val ranges = o.optString("ranges").takeIf { it.isNotEmpty() }?.let { (PageRanges.parse(it, pages) as RangeParse.Ok).ranges }.orEmpty()
        return when (o.getString("mode")) {
            "ranges" -> SplitMode.ByRanges(ranges)
            "every" -> SplitMode.EveryN(o.getInt("n"))
            "extract" -> SplitMode.Extract(ranges)
            "delete" -> SplitMode.Delete(ranges)
            else -> SplitMode.MaxSize(o.getLong("bytes"))
        }
    }

    /** The editor tiles (Organize, Edit, Sign): one session opened, edited and saved as the editor screens do. */
    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private suspend fun editor(job: JSONObject, o: JSONObject, run: File): ToolResult {
        val name = job.getJSONArray("in").getString(0)
        val signer = PdfSigner(context)
        val session = PdfEditorSession(
            context, reader, qpdf,
            PdfEditorEngine(qpdf, OverlayComposer(PageText(context), StampPress(context)), reader, FormFiller(FormAppearance(PageText(context))), dagger.Lazy { workspace }, context), signer, FormFiller(FormAppearance(PageText(context))),
            PrintReader(reader, PaddleLineReader(ocr), PageText(context))
        )
        var opened = session.open(Uri.fromFile(File(base, "in/$name")))
        val password = job.optJSONArray("pw")?.strings()?.firstOrNull()
        if (opened is PdfOpenResult.NeedsPassword && password != null) opened = session.unlock(password)
        check(opened is PdfOpenResult.Opened) { "editor open: $opened" }
        val document = checkNotNull(session.document.value)
        // What the canvas needs before the first page can be drawn on.
        checkNotNull(session.renderPage(0, 1080)) { "first page does not render" }.recycle()
        session.textSnapshot(0)

        val edits = o.optJSONArray("edits") ?: JSONArray()
        for (i in 0 until edits.length()) {
            val e = edits.getJSONObject(i)
            val page = e.optInt("page")
            val box = e.optJSONArray("box")?.let { Rect(it.f(0), it.f(1), it.f(2), it.f(3)) } ?: Rect.Zero
            session.edits.push(
                when (e.getString("kind")) {
                    "delete" -> PdfEdit.DeletePages(e.getJSONArray("pages").ints().toSet())
                    "order" -> PdfEdit.ReorderPages(e.getJSONArray("order").ints())
                    "rotate" -> PdfEdit.RotatePage(page, e.getInt("deg"))
                    "crop" -> PdfEdit.CropPage(page, box)
                    "ink" -> PdfEdit.Ink(page, listOf(InkStroke(listOf(box.topLeft, box.center, box.bottomRight), Color.Red, 3f)))
                    "highlight" -> PdfEdit.Highlight(page, listOf(box), Color.Yellow)
                    "underline" -> PdfEdit.Underline(page, listOf(box), Color.Blue, LineStyle.SOLID)
                    "text" -> PdfEdit.TextBox(page, box, e.getString("text"), OfficialFont.valueOf(e.optString("font", "SANS")).face, e.optDouble("size", 14.0).toFloat(), Color.Red)
                    "shape" -> PdfEdit.Shape(page, ShapeKind.valueOf(e.optString("shape", "RECTANGLE")), box, Color.Red, null, 2f)
                    "stamp" -> {
                        session.registerStamp("s$i", markBitmap())
                        PdfEdit.Stamp(page, box, "s$i")
                    }
                    else -> error("unknown edit")
                }
            )
        }
        val sign = o.optJSONObject("sign")
        val file = if (sign == null) {
            when (val result = session.applyEdits()) {
                is PdfEditResult.Saved -> result.file
                else -> throw IOException("edit: $result")
            }
        } else {
            val p12 = instrumentation.context.assets.open("signing/signer.p12").use { it.readBytes() }
            val identity = (Pkcs12Loader.load(context, p12, "scanly".toCharArray()) as Pkcs12Result.Loaded).identity
            val appearance = sign.optJSONArray("box")?.let {
                SignatureAppearance(sign.optInt("page"), Rect(it.f(0), it.f(1), it.f(2), it.f(3)), markBitmap())
            }
            when (val result = session.signDocument(SignRequest(identity, "Approved", "Rabat", appearance = appearance))) {
                is SignResult.Saved -> result.file
                else -> throw IOException("sign: $result")
            }
        }
        val output = File(run, "edited.pdf")
        withContext(Dispatchers.IO) { file.copyTo(output) }
        session.close()
        return ToolResult(listOf(ToolOutput(output, output.name, MIME_PDF, output.length(), password = document.password)), document.sizeBytes)
    }

    /** An arrow pointing up in solid green, so a misplaced or turned stamp shows in the render. */
    private fun markBitmap(): Bitmap = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).apply {
        for (y in 0 until 100) for (x in 0 until 200) setPixel(x, y, if (y < 50) 0xFF00A000.toInt() else 0xFFFF00FF.toInt())
    }

    private fun JSONArray.strings() = List(length()) { getString(it) }
    private fun JSONArray.ints() = List(length()) { getInt(it) }
    private fun JSONArray.f(i: Int) = getDouble(i).toFloat()

    private companion object {
        val UNPROBED = setOf("repair", "img2pdf", "imgcompress", "tojpg", "fromjpg", "resize", "html2pdf", "editor")
    }
}
