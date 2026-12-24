/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.organize

import com.skeler.scanely.R
import com.skeler.scanely.core.pdfeditor.engine.Qpdf
import com.skeler.scanely.core.pdfeditor.engine.QpdfEngine
import com.skeler.scanely.core.pdftools.ToolDocument
import com.skeler.scanely.core.pdftools.ToolException
import com.skeler.scanely.core.pdftools.ToolFailure
import com.skeler.scanely.core.pdftools.ToolNote
import com.skeler.scanely.core.pdftools.ToolOutput
import com.skeler.scanely.core.pdftools.ToolResult
import com.skeler.scanely.core.pdftools.ToolWorkspace
import com.skeler.scanely.core.pdftools.engineFailure
import com.skeler.scanely.core.pdftools.requireOk
import com.skeler.scanely.core.pdftools.toPdfOutput
import kotlinx.coroutines.ensureActive
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/** What Split makes of one document. Ranges are already validated against its page count. */
sealed interface SplitMode {
    /** One file per range, in the order typed. */
    data class ByRanges(val ranges: List<PageRange>) : SplitMode

    /** A file for every [pages] pages; the last one takes what is left. */
    data class EveryN(val pages: Int) : SplitMode

    /** One file holding the named pages, in the order typed. */
    data class Extract(val ranges: List<PageRange>) : SplitMode

    /** One file without the named pages; naming every page is refused. */
    data class Delete(val ranges: List<PageRange>) : SplitMode

    /** Consecutive pages grouped into files of at most [maxBytes] each, where a page allows it. */
    data class MaxSize(val maxBytes: Long) : SplitMode
}

/**
 * Splits one PDF into new ones. Pages keep their content byte for byte and a locked document's outputs stay locked with the same password
 * — splitting is not a way around a password.
 *
 * Every file this job creates is tracked from the moment it is named, and all of them are deleted
 * unless the whole run succeeds: a half-split document is never offered as a result.
 */
@Singleton
class SplitJob @Inject constructor(
    private val qpdf: QpdfEngine,
    private val workspace: ToolWorkspace
) {

    suspend fun split(
        document: ToolDocument,
        mode: SplitMode,
        run: File,
        onProgress: (Float?) -> Unit
    ): ToolResult {
        validate(document, mode)
        val created = mutableListOf<File>()
        var delivered = false
        try {
            val result = when (mode) {
                is SplitMode.ByRanges -> byRanges(document, mode.ranges, run, created, onProgress)
                is SplitMode.EveryN -> everyN(document, mode.pages, run, created, onProgress)
                is SplitMode.Extract -> single(document, mode.ranges, SUFFIX_EXTRACTED, run, created, onProgress)
                is SplitMode.Delete -> {
                    val removed = PageRanges.pagesOf(mode.ranges)
                    val kept = PageRanges.compact((1..document.pageCount).filterNot { it in removed })
                    single(document, kept, SUFFIX_DELETED, run, created, onProgress)
                }
                is SplitMode.MaxSize -> bySize(document, mode.maxBytes, run, created, onProgress)
            }
            delivered = true
            return result
        } finally {
            if (!delivered) created.forEach { it.deleteRecursively() }
        }
    }

    /** The options screen validates too; this is the guard for callers that skipped it. */
    private fun validate(document: ToolDocument, mode: SplitMode) {
        val ranges = rangesOf(mode)
        require(ranges.all { it.last <= document.pageCount }) { "range past the last page" }
        if (mode !is SplitMode.EveryN && mode !is SplitMode.MaxSize) {
            require(ranges.isNotEmpty()) { "no pages named" }
        }
        if (mode is SplitMode.Delete && PageRanges.pagesOf(ranges).size >= document.pageCount) {
            // Nothing would be left; refusing is kinder than an empty document.
            throw ToolException(ToolFailure.Failed("delete would remove every page"))
        }
    }

    /** The ranges [mode] names; checks the modes that name none instead. */
    private fun rangesOf(mode: SplitMode): List<PageRange> = when (mode) {
        is SplitMode.ByRanges -> mode.ranges
        is SplitMode.Extract -> mode.ranges
        is SplitMode.Delete -> mode.ranges
        is SplitMode.EveryN -> {
            require(mode.pages >= 1) { "pages per file must be at least 1" }
            emptyList()
        }
        is SplitMode.MaxSize -> {
            require(mode.maxBytes > 0) { "size limit must be positive" }
            emptyList()
        }
    }

    private suspend fun byRanges(
        document: ToolDocument,
        ranges: List<PageRange>,
        run: File,
        created: MutableList<File>,
        onProgress: (Float?) -> Unit
    ): ToolResult {
        workspace.requireSpace(estimate(document, ranges.sumOf { it.size }))
        val base = baseName(document.displayName)
        val files = ranges.map { range ->
            val label = if (range.first == range.last) "_page_${range.first}" else "_pages_${range.spec}"
            uniqueFile(run, base + label, created).also { created += it }
        }
        return parts(document, files, ranges.map { it.first..it.last }, onProgress)
    }

    /** Writes [files] in one pass over the document, each holding the 1-based pages beside it. */
    private suspend fun parts(
        document: ToolDocument,
        files: List<File>,
        pages: List<IntRange>,
        onProgress: (Float?) -> Unit
    ): ToolResult {
        val result = Qpdf.cancellable(onProgress) { control ->
            Qpdf.toResult(
                Qpdf.nativeSplit(
                    document.file.absolutePath,
                    document.password,
                    Array(files.size) { files[it].absolutePath },
                    pages.flatMap { range -> range.map { it - 1 } }.toIntArray(),
                    IntArray(pages.size) { pages[it].count() },
                    control
                )
            )
        }
        coroutineContext.ensureActive()
        result.requireOk("split")
        onProgress(1f)
        return ToolResult(files.map { it.toPdfOutput("split", document.password) }, document.sizeBytes)
    }

    private suspend fun single(
        document: ToolDocument,
        ranges: List<PageRange>,
        suffix: String,
        run: File,
        created: MutableList<File>,
        onProgress: (Float?) -> Unit
    ): ToolResult {
        workspace.requireSpace(estimate(document, ranges.sumOf { it.size }))
        val file = uniqueFile(run, baseName(document.displayName) + suffix, created)
        created += file
        val pages = ranges.flatMap { range -> (range.first..range.last).map { it - 1 } }
        val result = qpdf.selectPages(document.file, file, pages, document.password, onProgress)
        coroutineContext.ensureActive()
        result.requireOk("split")
        onProgress(1f)
        return ToolResult(listOf(file.toPdfOutput("split", document.password)), document.sizeBytes)
    }

    private suspend fun everyN(
        document: ToolDocument,
        pagesPerFile: Int,
        run: File,
        created: MutableList<File>,
        onProgress: (Float?) -> Unit
    ): ToolResult {
        workspace.requireSpace(estimate(document, document.pageCount))
        val pages = (1..document.pageCount step pagesPerFile).map { first ->
            first..minOf(first + pagesPerFile - 1, document.pageCount)
        }
        val files = pages.indices.map { partFile(document, it, pages.size, run) }
        created += files
        return parts(document, files, pages, onProgress)
    }

    /**
     * Greedy grouping: each part takes as many following pages as fit under [maxBytes]. Size isn't
     * additive (pages share fonts and images), so the engine measures what it wrote.
     *
     * A page that alone is over the limit becomes a part of its own; the limit can't be met
     * without changing the page, which Split never does, and the result says so.
     */
    private suspend fun bySize(
        document: ToolDocument,
        maxBytes: Long,
        run: File,
        created: MutableList<File>,
        onProgress: (Float?) -> Unit
    ): ToolResult {
        // Every part plus one live trial at a time.
        workspace.requireSpace(estimate(document, document.pageCount) + maxBytes)
        val staging = File(run, ".split-${System.nanoTime()}").apply { mkdirs() }
        created += staging
        val counts = Qpdf.cancellable(onProgress) { control ->
            Qpdf.nativeSplitBySize(
                document.file.absolutePath,
                document.password,
                staging.absolutePath,
                maxBytes,
                control
            ) ?: throw engineFailure("split", Qpdf.nativeLastError())
        }
        coroutineContext.ensureActive()

        val parts = counts.indices.map { File(staging, "$it$PDF_EXTENSION") }
        val oversized = parts.count { it.length() > maxBytes }
        val outputs = moveParts(document, parts, run, created)
        staging.deleteRecursively()
        onProgress(1f)
        val notes = if (oversized > 0) {
            listOf(ToolNote(R.plurals.pdf_tool_split_oversized_pages, oversized, plural = true))
        } else {
            emptyList()
        }
        return ToolResult(outputs, document.sizeBytes, notes)
    }

    /** Renames the finished parts into the run, numbered in page order. */
    private suspend fun moveParts(
        document: ToolDocument,
        parts: List<File>,
        run: File,
        created: MutableList<File>
    ): List<ToolOutput> {
        return parts.mapIndexed { index, part ->
            coroutineContext.ensureActive()
            val target = partFile(document, index, parts.size, run)
            created += target
            if (!part.renameTo(target)) throw ToolException(ToolFailure.Failed("could not move a split part"))
            target.toPdfOutput("split", document.password)
        }
    }

    private fun partFile(document: ToolDocument, index: Int, count: Int, run: File) =
        File(run, baseName(document.displayName) + SUFFIX_PART + partNumber(index, count) + PDF_EXTENSION)

    /** Pages × the average page, with headroom; shared fonts and images make it a guess either way. */
    private fun estimate(document: ToolDocument, pages: Int): Long =
        (document.sizeBytes.toDouble() / document.pageCount * pages * SPACE_FACTOR).toLong()

    /** The same range typed twice must not overwrite the first file. */
    private fun uniqueFile(run: File, base: String, taken: List<File>): File {
        var file = File(run, base + PDF_EXTENSION)
        var copy = 2
        while (file in taken || file.exists()) file = File(run, "${base}_${copy++}$PDF_EXTENSION")
        return file
    }

    private companion object {
        const val SUFFIX_PART = "_part-"
        const val SUFFIX_EXTRACTED = "_extracted"
        const val SUFFIX_DELETED = "_pages_deleted"
    }
}
