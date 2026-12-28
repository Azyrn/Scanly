/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

sealed interface QpdfResult {
    data object Ok : QpdfResult

    /** The file is encrypted and the supplied password (or its absence) didn't open it. */
    data object WrongPassword : QpdfResult

    data class Failed(val message: String) : QpdfResult

    /** Malformed argv — a bug in the caller, never something the user did. */
    data class BadUsage(val message: String) : QpdfResult
}

/**
 * Raw JNI surface over libqpdf. Callers should use [QpdfEngine] instead; this is internal so an
 * argv typo can't leak past the typed layer.
 */
@Suppress("TooManyFunctions")
internal object Qpdf {

    private const val OK = 0
    private const val ERR_USAGE = -1
    internal const val ERR_PASSWORD = -3

    init {
        System.loadLibrary("scanlypdf")
    }

    @JvmStatic external fun nativeRun(argv: Array<String>): Int

    @JvmStatic external fun nativeStripMetadata(
        inPath: String,
        outPath: String,
        password: String,
        stripXmp: Boolean
    ): Int

    /** A copy of [inPath] at [outPath] without the ToUnicode maps of glyph-id fonts; maps removed, or < 0. */
    @JvmStatic external fun nativeWithoutToUnicode(inPath: String, outPath: String, password: String): Int

    /**
     * A tagged PDF's structure tree: type names, each node's type and parent, and (page, mcid, node)
     * triples; null when the PDF has none. See [structure].
     */
    @JvmStatic external fun nativeStructure(path: String, password: String): Array<Any>?

    /** What a tagged PDF says its content is ([PdfStructure]); null for an untagged or unreadable one. */
    fun structure(path: String, password: String): PdfStructure? {
        val raw = runCatching { nativeStructure(path, password) }.getOrNull() ?: return null
        val names = (raw[0] as Array<*>).map { it as String }
        val typeOf = raw[1] as IntArray
        val marks = raw[STRUCTURE_MARKS] as IntArray
        val pages = HashMap<Int, HashMap<Int, Int>>()
        for (i in marks.indices step MARK_FIELDS) {
            val mcid = marks[i + 1]
            if (mcid in 0 until MAX_MCID) pages.getOrPut(marks[i]) { HashMap() }[mcid] = marks[i + 2]
        }
        val pageNodes = arrayOfNulls<IntArray>((pages.keys.maxOrNull() ?: -1) + 1)
        pages.forEach { (page, ids) -> pageNodes[page] = IntArray(ids.keys.max() + 1) { ids[it] ?: -1 } }
        return PdfStructure(Array(typeOf.size) { names[typeOf[it]] }, raw[2] as IntArray, pageNodes)
    }

    private const val STRUCTURE_MARKS = 3
    private const val MARK_FIELDS = 3

    /** A page's marked-content ids are small and dense; a wild one in a damaged file must not size an array. */
    private const val MAX_MCID = 1_000_000

    @JvmStatic external fun nativeSetCropBoxes(
        inPath: String,
        outPath: String,
        password: String,
        pageIndices: IntArray,
        boxes: FloatArray
    ): Int

    /** The document's form as JSON for `PdfForm.parse`: empty when it has none, null when it can't be read. */
    @JvmStatic external fun nativeFormFields(path: String, password: String): String?

    /**
     * Writes [values] into the fields [names]. Page i of [looksPath] (empty for none) becomes the look of the
     * box at page `widgets[2i]`, annotation `widgets[2i + 1]`, for a button under its state `states[i]`.
     * The fields [shown] come out of hiding and those of [hidden] go into it.
     * [lock] turns the fields into page content; [onlyPage] at 0 or more writes just that page.
     */
    @Suppress("LongParameterList")
    @JvmStatic
    external fun nativeFillForm(
        inPath: String,
        looksPath: String,
        outPath: String,
        password: String,
        names: Array<String>,
        values: Array<String>,
        widgets: IntArray,
        states: Array<String>,
        shown: Array<String>,
        hidden: Array<String>,
        lock: Boolean,
        onlyPage: Int
    ): Int

    /** Writes [outPath] and returns 1 when an emoji got its text back, 0 when there was nothing to do. */
    @JvmStatic external fun nativeNameEmoji(inPath: String, outPath: String): Int

    // Page numbers below are 0-based; [control] comes from [cancellable].

    @JvmStatic external fun nativeMerge(
        paths: Array<String>,
        passwords: Array<String>,
        outPath: String,
        keepLock: Boolean,
        control: ByteBuffer
    ): Int

    /** One file per entry of [counts], each taking that many of [pages], in order. */
    @Suppress("LongParameterList")
    @JvmStatic
    external fun nativeSplit(
        inPath: String,
        password: String,
        outPaths: Array<String>,
        pages: IntArray,
        counts: IntArray,
        control: ByteBuffer
    ): Int

    /** Parts of at most [maxBytes] as `0.pdf`, `1.pdf` … in [directory]; their page counts, null on failure. */
    @JvmStatic external fun nativeSplitBySize(
        inPath: String,
        password: String,
        directory: String,
        maxBytes: Long,
        control: ByteBuffer
    ): IntArray?

    /** The same document with only [pages], in that order. */
    @JvmStatic external fun nativeSelectPages(
        inPath: String,
        outPath: String,
        password: String,
        pages: IntArray,
        control: ByteBuffer
    ): Int

    /** Page `stampPages[i]` of [stampPath] over (or [under]) page `pages[i]`, filling it as shown. */
    @Suppress("LongParameterList")
    @JvmStatic
    external fun nativeStamp(
        inPath: String,
        stampPath: String,
        outPath: String,
        password: String,
        pages: IntArray,
        stampPages: IntArray,
        under: Boolean,
        control: ByteBuffer
    ): Int

    @Suppress("LongParameterList")
    @JvmStatic
    external fun nativeCompress(
        inPath: String,
        outPath: String,
        password: String,
        quality: Int,
        targetDpi: Int,
        minEdge: Int,
        flateLevel: Int,
        control: ByteBuffer
    ): Int

    /**
     * Runs a native [block] that stops soon after this coroutine is cancelled and says how far it
     * is: the buffer it gets holds a stop flag and the progress in thousandths.
     */
    suspend fun <T> cancellable(onProgress: (Float) -> Unit = {}, block: (ByteBuffer) -> T): T = coroutineScope {
        val control = ByteBuffer.allocateDirect(2 * Int.SIZE_BYTES).order(ByteOrder.nativeOrder())
        val watcher = launch {
            try {
                while (true) {
                    delay(PROGRESS_INTERVAL_MS)
                    onProgress(control.getInt(Int.SIZE_BYTES) / PROGRESS_SCALE)
                }
            } finally {
                control.putInt(0, 1)
            }
        }
        try {
            withContext(Dispatchers.IO) { block(control) }
        } finally {
            watcher.cancel()
        }
    }

    private const val PROGRESS_INTERVAL_MS = 100L
    private const val PROGRESS_SCALE = 1000f

    @JvmStatic external fun nativeEncryptionState(path: String, password: String): Int

    /** JSON array of signature dictionaries; null when the document couldn't be opened. */
    @JvmStatic external fun nativeExtractSignatures(path: String, password: String): String?

    /**
     * Saves the images on pages [firstPage] until [endPage] into [outDir]: JPEGs as their own bytes,
     * plain RGB/grey images as raw 8-bit samples, anything else as a one-page PDF to be drawn at
     * w x h. Returns JSON
     * `{"images":[{"kind":"jpeg"|"raw"|"page","path",("w","h","comps"|"photo")}],"ids":[...],"skipped":n}`;
     * null when the document couldn't be opened or a write failed ([nativeLastError] says why).
     * [seen] are ids from earlier calls, so an image repeated across pages is saved once.
     */
    @JvmStatic external fun nativeExtractImages(
        path: String,
        password: String,
        outDir: String,
        firstPage: Int,
        endPage: Int,
        seen: LongArray,
        maxPixels: Long
    ): String?

    @JvmStatic external fun nativeLastError(): String

    fun run(vararg args: String): QpdfResult = toResult(nativeRun(arrayOf(*args)))

    fun toResult(code: Int): QpdfResult = when (code) {
        OK -> QpdfResult.Ok
        ERR_PASSWORD -> QpdfResult.WrongPassword
        ERR_USAGE -> QpdfResult.BadUsage(nativeLastError())
        else -> QpdfResult.Failed(nativeLastError().ifBlank { "PDF operation failed." })
    }
}
