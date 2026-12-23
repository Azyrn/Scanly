package com.skeler.scanely.core.ocr.paddle

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.skeler.scanely.R
import com.skeler.scanely.core.ocr.OcrResult
import com.skeler.scanely.core.ocr.OcrSource
import com.skeler.scanely.core.ocr.PdfRendererHelper
import com.skeler.scanely.core.ocr.TextBlockData
import com.skeler.scanely.settings.data.SettingsKeys
import com.skeler.scanely.settings.domain.repository.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

private const val TAG = "PaddleOcrService"
private const val DET_LIMIT = 960
private const val HALF_TURN_DEGREES = 180
private const val MIN_CONFIDENCE = 0.3f
private const val MIN_TABLE_SIDE = 32

// Lines sampled to settle upright vs upside-down, widest first: a long line carries the
// most evidence, and one batch of them costs a fraction of the full recognition pass.
private const val ORIENTATION_SAMPLE = 5

// A flipped read has to beat the upright one by this much before the page is turned over.
private const val FLIP_MARGIN = 1.15f

// Below this, neither orientation read as text (wrong script, or an unreadable page):
// there is nothing to base a decision on, so the page is left as it is.
private const val ORIENTATION_MIN_SCORE = 3f

// At or above this confident-character density (per detected line) the page is a genuine Latin
// read the universal pack has nothing better to offer, so the other bundled packs are skipped.
// A real Latin page runs 40+; an Arabic page misread on the universal pack stays under 10.
private const val DENSE_CHARS_PER_LINE = 25

// A candidate read only displaces the primary when this much of its directional text is RTL. The
// universal model can misread an Arabic scan as confident Latin or CJK that a line count cannot
// tell from real text; a page's worth of RTL is the one thing a real Latin page cannot fake. A
// bilingual ID card sits near 0.5, a genuine Arabic page at 0.75+.
private const val MIN_RTL_FRACTION = 0.6f
private const val SCRIPT_SAMPLE = 12

// Share of a page's long lines that must be curled ([Detection.curledShare]) before it is worth
// dewarping. Curled book photos measured 17-60%, flat pages at most 11%.
private const val MIN_CURLED_SHARE = 0.15f

// The flattened read must recover this much more confident text to replace the page as shot. A
// flat table read 0.8% "better" flattened while its rows came out scrambled; the curled pages that
// dewarping rescues gain 6-60%.
private const val UNWARP_MARGIN = 1.05f

/** Offline PP-OCR pipeline: orient -> detect -> deskew lines -> recognize, dewarping curled pages. */
@Singleton
class PaddleOcrService @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val engine: PaddleOcrEngine,
    private val settings: SettingsRepository,
    private val pdfRendererHelper: PdfRendererHelper
) {

    // One page at a time: a scan started while a cancelled one finishes its last inference waits for
    // it, instead of both holding page-sized buffers and competing for the same cores.
    private val oneAtATime = Mutex()

    suspend fun recognize(bitmap: Bitmap): OcrResult = oneAtATime.withLock { recognizePage(bitmap) }

    // Throwable on purpose: ORT runs native code, and an OutOfMemoryError on a huge page must end
    // as a failed scan rather than a crash.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun recognizePage(bitmap: Bitmap): OcrResult = withContext(Dispatchers.Default) {
        val derived = mutableListOf<Bitmap>()
        try {
            val options = ReadOptions(
                pack = ScriptPack.fromId(settings.getString(SettingsKeys.PADDLE_SCRIPT).first()),
                docOrientation = settings.getBoolean(SettingsKeys.PADDLE_DOC_ORIENTATION).first(),
                unwarp = settings.getBoolean(SettingsKeys.PADDLE_DOC_UNWARP).first(),
                lineOrientation = settings.getBoolean(SettingsKeys.PADDLE_LINE_ORIENTATION).first()
            )
            val structure = settings.getBoolean(SettingsKeys.PADDLE_STRUCTURE).first()
            runInterruptible {
                bestRead(orientedPage(bitmap, options, derived), options, derived)
                    ?.let { toResult(it, structure) }
                    ?: OcrResult.Empty
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Paddle recognition failed", e)
            OcrResult.Error(e.message ?: context.getString(R.string.ocr_err_recognition))
        } finally {
            // Never recycles [bitmap] itself: the caller owns it.
            derived.forEach { it.recycle() }
        }
    }

    /** [bitmap] turned a quarter when the classifier finds it sideways; a new page goes to [derived]. */
    private fun orientedPage(bitmap: Bitmap, options: ReadOptions, derived: MutableList<Bitmap>): Bitmap {
        if (!options.docOrientation) return bitmap
        // Only the sideways decision comes from the classifier. It centre-crops to 224,
        // so on a photo where the page does not fill the frame it judges mostly margin
        // and answers "180" whichever way up the page is (0.90 confidence on both a real
        // upright photo and its flip). The 90/270 axis survives that framing; the
        // upright-vs-upside-down call does not, and acting on it reverses the reading
        // order of the whole page. That call is settled below, by recognition, which is
        // the only signal here that knows what text is supposed to look like.
        val degrees = engine.detectPageRotation(bitmap)
        if (degrees % HALF_TURN_DEGREES == 0) return bitmap
        return BitmapRotation.rotate(bitmap, degrees).also { derived.add(it) }
    }

    /** The page read as shot, or flattened when that reads clearly better. */
    private fun bestRead(page: Bitmap, options: ReadOptions, derived: MutableList<Bitmap>): PageRead? {
        val detection = engine.detectPage(page, DET_LIMIT)
        val read = readPage(page, detection.quads, options, derived) ?: return null

        // Dewarping bends straight lines as readily as it straightens curled ones (on flat
        // photos it cost 7-15 points of word accuracy), so only a page whose lines are curled
        // gets it, and the flattened read must beat the page as shot to be kept.
        if (!options.unwarp || !engine.canUnwarp() || detection.curledShare < MIN_CURLED_SHARE) return read
        val flat = engine.unwarp(read.page)
        derived.add(flat)
        val flatRead = readPage(flat, engine.detect(flat, DET_LIMIT), options, derived) ?: return read
        return if (confidentText(flatRead.lines) > confidentText(read.lines) * UNWARP_MARGIN) flatRead else read
    }

    /** [read]'s lines in reading order, low-confidence ones dropped, as the scan's result. */
    private fun toResult(read: PageRead, structure: Boolean): OcrResult {
        val quads = read.quads
        val recognized = read.lines

        // Direction is a property of the text, not of the installed pack: an English
        // table must not reverse just because the Arabic pack is selected.
        val pageRtl = RtlText.isRtlDominant(recognized.joinToString(" ") { it.text })
        val orderedLines = ReadingOrder.orderedLines(quads, pageRtl)
        val order = orderedLines.flatMap { line ->
            val text = line.joinToString("") { recognized[it].text }
            if (RtlText.isRtlDominant(text)) line.asReversed() else line
        }
        val ordered = order.map { quads[it] }
        val lines = order.map { recognized[it] }

        val kept = lines.indices.filter {
            lines[it].text.isNotBlank() && lines[it].confidence >= MIN_CONFIDENCE
        }
        if (kept.isEmpty()) return OcrResult.Empty

        val markdown = if (structure) {
            structuredMarkdown(read.page, ordered, kept, lines)
        } else {
            null
        }

        val blocks = kept.map { i ->
            val q = ordered[i]
            TextBlockData(
                text = lines[i].text,
                boundingBoxLeft = q.minX.toInt(),
                boundingBoxTop = q.minY.toInt(),
                boundingBoxRight = q.maxX.toInt(),
                boundingBoxBottom = q.maxY.toInt(),
                confidence = lines[i].confidence
            )
        }
        return OcrResult.Success(
            text = groupIntoLines(ordered, kept, lines),
            blocks = blocks,
            confidence = kept.map { lines[it].confidence }.average().toFloat(),
            source = OcrSource.PADDLE,
            markdown = markdown
        )
    }

    private class ReadOptions(
        val pack: ScriptPack,
        val docOrientation: Boolean,
        val unwarp: Boolean,
        val lineOrientation: Boolean
    )

    /** One page read: the (possibly turned) page it was read from, its quads and their text. */
    private class PageRead(val page: Bitmap, val quads: List<Quad>, val lines: List<RecLine>)

    /**
     * Crops and recognises [quads] on [page], turning the page over first when it reads better
     * upside down. Pages made along the way go to [derived] for the caller to recycle.
     */
    private fun readPage(
        page: Bitmap,
        quads: List<Quad>,
        options: ReadOptions,
        derived: MutableList<Bitmap>
    ): PageRead? {
        if (quads.isEmpty()) return null
        var current = page
        var currentQuads = quads
        var crops = cropLines(current, currentQuads)
        try {
            if (options.docOrientation && isUpsideDown(crops, options.pack)) {
                // Turned as a page, never per line: the quads carry the reading order, so a page
                // read bottom-up has to be re-detected on the corrected page, not patched crop by
                // crop.
                crops.forEach { it.recycle() }
                crops = emptyList()
                current = BitmapRotation.rotate(current, 180)
                derived.add(current)
                currentQuads = engine.detect(current, DET_LIMIT)
                if (currentQuads.isEmpty()) return null
                crops = cropLines(current, currentQuads)
            }

            if (options.lineOrientation) crops = turnFlippedLines(crops)

            val recognized = engine.recognizeWithLatin(crops, options.pack)
            return PageRead(current, currentQuads, preferBundledScript(crops, options.pack, recognized))
        } finally {
            crops.forEach { it.recycle() }
        }
    }

    suspend fun recognizeFromPdf(pdfUri: Uri, pageIndex: Int? = null, onPage: (Int) -> Unit = {}): OcrResult =
        withContext(Dispatchers.IO) {
            val pages = PdfPages()

            suspend fun process(index: Int, bitmap: Bitmap) {
                try {
                    pages.add(index, recognize(bitmap))
                } finally {
                    bitmap.recycle()
                }
            }

            if (pageIndex != null) {
                val bitmap = pdfRendererHelper.renderPage(pdfUri, pageIndex)
                    ?: return@withContext OcrResult.Error(context.getString(R.string.ocr_err_render_pdf))
                process(pageIndex, bitmap)
            } else {
                val opened = pdfRendererHelper.forEachPage(pdfUri) { i, bmp ->
                    process(i, bmp)
                    onPage(i)
                }
                if (!opened) return@withContext OcrResult.Error(context.getString(R.string.ocr_err_render_pdf))
            }

            pages.result()
        }

    /** Turns upside-down line crops upright; the crops it replaces are recycled. */
    private fun turnFlippedLines(crops: List<Bitmap>): List<Bitmap> {
        val flipped = engine.detectFlippedLines(crops)
        return crops.mapIndexed { i, crop ->
            if (flipped[i]) BitmapRotation.rotate180(crop).also { crop.recycle() } else crop
        }
    }

    private fun cropLines(page: Bitmap, ordered: List<Quad>): List<Bitmap> {
        val pixels = ImageOps.Page(page)
        return ordered.map { ImageOps.cropQuad(pixels, it) }
    }

    /**
     * Whether the page reads better turned over. Recognition decides, not the orientation
     * classifier: only the recogniser knows what text should look like, and it scores an
     * upside-down page about a third of an upright one.
     *
     * Every bundled pack votes rather than the first over the floor — the selected pack may be the
     * wrong script and score confident nonsense one way up. The pack that truly reads this script
     * scores far higher, so the strongest read wins. Needs a clear margin to act.
     */
    @VisibleForTesting
    internal fun isUpsideDown(crops: List<Bitmap>, pack: ScriptPack): Boolean {
        val sample = crops
            .sortedByDescending { it.width.toFloat() / it.height }
            .take(ORIENTATION_SAMPLE)
        if (sample.isEmpty()) return false

        val flipped = sample.map { BitmapRotation.rotate180(it) }
        try {
            val reads = (listOf(pack) + ScriptPack.entries.filter { it.isBundled && it != pack })
                .map { candidate ->
                    OrientationRead(
                        orientationScore(engine.recognize(sample, candidate)),
                        orientationScore(engine.recognize(flipped, candidate))
                    )
                }
            val flip = isPageUpsideDown(reads)
            if (flip) Log.d(TAG, "Page is upside down; rotating 180")
            return flip
        } finally {
            flipped.forEach { it.recycle() }
        }
    }

    /**
     * The chosen pack can misread a page in the wrong alphabet — the universal model turns an
     * Arabic scan into confident Latin or CJK nonsense a line count cannot distinguish.
     *
     * So unless the primary is already a dense Latin read, the other bundled packs get a turn and
     * the strongest right-to-left read wins. A real Latin page keeps its own read, since no
     * alternative clears the RTL bar. Both packs are on-device: a second pass, never a download.
     */
    private fun preferBundledScript(
        crops: List<Bitmap>,
        used: ScriptPack,
        primary: List<RecLine>
    ): List<RecLine> = preferBundledScript(engine, crops, used, primary)

    /**
     * The PP-StructureV3 subset that fits on a phone: layout regions from PP-DocLayout-S,
     * table grids from SLANet when it's installed. A failure here only costs the Markdown,
     * never the scan, so it degrades to null rather than throwing.
     */
    private fun structuredMarkdown(
        page: Bitmap,
        quads: List<Quad>,
        kept: List<Int>,
        lines: List<RecLine>
    ): String? = runCatching {
        val regions = engine.detectLayout(page)
        if (regions.isEmpty()) return null

        val positioned = kept.map { i ->
            PositionedLine(text = lines[i].text, quad = quads[i], confidence = lines[i].confidence)
        }

        val tables = if (engine.canRecognizeTables()) {
            regions.filter { it.label == LayoutLabel.TABLE }.associateWith { region ->
                cropRegion(page, region)?.let { crop ->
                    try {
                        // Cell boxes come back in crop space; matching runs in page space,
                        // offset by the clamped crop origin, not the raw region box.
                        val structure = engine.recognizeTable(crop.bitmap)
                        structure.copy(
                            cells = structure.cells.map { cell ->
                                cell.copy(
                                    left = cell.left + crop.left,
                                    top = cell.top + crop.top,
                                    right = cell.right + crop.left,
                                    bottom = cell.bottom + crop.top
                                )
                            }
                        )
                    } finally {
                        // createBitmap returns the page itself for a full-page region.
                        if (crop.bitmap !== page) crop.bitmap.recycle()
                    }
                }
            }
        } else {
            emptyMap()
        }

        DocumentStructure.markdown(regions, positioned) { tables[it] }
            .takeIf { it.isNotBlank() }
    }.onFailure { Log.w(TAG, "Structure analysis failed; keeping plain text", it) }.getOrNull()

    private class RegionCrop(val bitmap: Bitmap, val left: Float, val top: Float)

    private fun cropRegion(page: Bitmap, region: LayoutRegion): RegionCrop? {
        val left = region.left.toInt().coerceIn(0, page.width - 1)
        val top = region.top.toInt().coerceIn(0, page.height - 1)
        val right = region.right.toInt().coerceIn(left + 1, page.width)
        val bottom = region.bottom.toInt().coerceIn(top + 1, page.height)
        val width = right - left
        val height = bottom - top
        if (width < MIN_TABLE_SIDE || height < MIN_TABLE_SIDE) return null
        val crop = Bitmap.createBitmap(page, left, top, width, height)
        return RegionCrop(crop, left.toFloat(), top.toFloat())
    }
}

/** See [PaddleOcrService.preferBundledScript]'s contract above: shared with [PaddleLineReader]. */
internal fun preferBundledScript(
    engine: PaddleOcrEngine,
    crops: List<Bitmap>,
    used: ScriptPack,
    primary: List<RecLine>
): List<RecLine> {
    if (crops.isEmpty() || isDenseLatinRead(primary, crops.size)) return primary
    var best = primary
    for (pack in ScriptPack.entries.filter { it.isBundled && it != used }) {
        if (!mayBeRightToLeft(engine, crops, pack)) continue
        val candidate = engine.recognizeWithLatin(crops, pack)
        if (isBetterScriptRead(best, candidate)) {
            best = candidate
            Log.d(TAG, "Script switch: ${used.id} -> ${pack.id}")
        }
    }
    return best
}

/**
 * Whether a few of the page's widest lines, read with [pack], leave [isBetterScriptRead] a chance. Tables
 * of figures are never a dense Latin read, and reading a whole page of them twice more, to find no Arabic,
 * took most of the time a balance sheet took.
 */
private fun mayBeRightToLeft(engine: PaddleOcrEngine, crops: List<Bitmap>, pack: ScriptPack): Boolean {
    if (crops.size < SCRIPT_SAMPLE * 2) return true
    val sample = crops.sortedByDescending { it.width }.take(SCRIPT_SAMPLE)
    val text = engine.recognize(sample, pack).joinToString("") { it.text }
    return RtlText.rtlFraction(text) >= MIN_RTL_FRACTION / 2
}

internal class OrientationRead(val upright: Float, val flipped: Float)

/**
 * A 180 flip decided from every bundled pack's upright/flipped score. Taken over the strongest
 * read of each orientation across packs, so a wrong-script pack scoring confident nonsense in one
 * orientation cannot turn the page over on its own; only a clear margin acts, so an ambiguous or
 * unreadable page is left as it was shot.
 */
internal fun isPageUpsideDown(reads: List<OrientationRead>): Boolean {
    val upright = reads.maxOfOrNull { it.upright } ?: 0f
    val flipped = reads.maxOfOrNull { it.flipped } ?: 0f
    if (maxOf(upright, flipped) < ORIENTATION_MIN_SCORE) return false
    return flipped > upright * FLIP_MARGIN
}

/** Confidence-weighted characters of the lines kept: how much text a read really recovered. */
internal fun confidentText(lines: List<RecLine>): Float =
    lines.sumOf { if (it.confidence >= MIN_CONFIDENCE) (it.confidence * it.text.trim().length).toDouble() else 0.0 }
        .toFloat()

/** Confident characters in a read: a garbled or wrong-script line is both shorter and less certain. */
internal fun recognizedChars(lines: List<RecLine>): Int =
    lines.sumOf { if (it.confidence >= MIN_CONFIDENCE) it.text.trim().length else 0 }

/** A dense confident read is a genuine Latin page; the universal pack has nothing better to offer. */
internal fun isDenseLatinRead(primary: List<RecLine>, detectedLines: Int): Boolean =
    recognizedChars(primary) >= DENSE_CHARS_PER_LINE * detectedLines

/**
 * Whether [candidate] should replace [current]: it must recover more confident text *and* be
 * substantially right-to-left. The extra-text test alone would flip a bilingual card onto the
 * Arabic pack; the RTL test is the guard a real Latin page can never clear.
 */
internal fun isBetterScriptRead(current: List<RecLine>, candidate: List<RecLine>): Boolean =
    recognizedChars(candidate) > recognizedChars(current) &&
        RtlText.rtlFraction(candidate.joinToString("") { it.text }) >= MIN_RTL_FRACTION

/** A PDF's page results joined into one, with page markers between the pages that read. */
private class PdfPages {
    private val text = StringBuilder()
    private val markdown = StringBuilder()
    private val blocks = mutableListOf<TextBlockData>()
    private var confidence = 0f
    private var pages = 0

    fun add(index: Int, result: OcrResult) {
        when (result) {
            is OcrResult.Success -> {
                if (text.isNotEmpty()) text.append("\n\n--- Page ${index + 1} ---\n\n")
                text.append(result.text)
                result.markdown?.let { page ->
                    if (markdown.isNotEmpty()) markdown.append("\n\n---\n\n")
                    markdown.append(page.trimEnd())
                }
                blocks.addAll(result.blocks.map { it.copy(page = index + 1) })
                confidence += result.confidence
                pages++
            }
            is OcrResult.Error -> Log.w(TAG, "Page $index: ${result.message}")
            OcrResult.Empty -> Unit
        }
    }

    fun result(): OcrResult = if (text.isEmpty()) {
        OcrResult.Empty
    } else {
        OcrResult.Success(
            text = text.toString(),
            blocks = blocks,
            confidence = if (pages > 0) confidence / pages else 0f,
            source = OcrSource.PADDLE,
            markdown = markdown.toString().ifBlank { null }
        )
    }
}

/** Confident characters per line: a garbled read is both shorter and less certain. */
private fun orientationScore(lines: List<RecLine>): Float {
    if (lines.isEmpty()) return 0f
    val score = lines.sumOf { (it.confidence * it.text.trim().length).toDouble() }
    return (score / lines.size).toFloat()
}

private fun groupIntoLines(
    quads: List<Quad>,
    kept: List<Int>,
    lines: List<RecLine>
): String {
    val sb = StringBuilder()
    var previous: Quad? = null
    for (i in kept) {
        val q = quads[i]
        val prev = previous
        if (prev != null) {
            val sameLine = abs(
                (q.minY + q.maxY) / 2f - (prev.minY + prev.maxY) / 2f
            ) < (prev.maxY - prev.minY) * 0.6f
            sb.append(if (sameLine) " " else "\n")
        }
        sb.append(lines[i].text)
        previous = q
    }
    return sb.toString()
}
