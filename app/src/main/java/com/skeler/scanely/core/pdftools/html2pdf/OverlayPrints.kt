/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.html2pdf

import android.util.Log
import java.io.File

private const val TAG = "HtmlRenderer"

/**
 * The prints after the first that Paged Media needs: running strings, then running elements, each
 * an overlay to stamp over the first print. Each empties the document, so they come last. [js]
 * runs a script in the page, [settle] waits for its layout, [printTo] prints it to a file.
 */
internal class OverlayPrints(
    private val js: suspend (String) -> String?,
    private val settle: suspend () -> Unit,
    private val printTo: suspend (PageGeometry, File) -> Int
) {
    /** The strings and elements overlays, either null when there is nothing (or nothing sound) to stamp. */
    suspend fun print(
        page: PageGeometry,
        paged: PagedMedia,
        output: File,
        pages: Int,
        pageTexts: suspend (File, Int) -> List<String>
    ): Pair<File?, File?> {
        if (paged.assignments.isEmpty() && paged.elements.isEmpty()) return null to null
        val texts = pageTexts(output, pages)
        val strings = paged.assignments.takeIf { it.isNotEmpty() }?.let { strings(page, paged.overlay(texts), output) }
        val elements = paged.elements.takeIf { it.isNotEmpty() }?.let { elements(page, paged, texts, output) }
        return strings to elements
    }

    /**
     * Second print of the same document, emptied to one named page per printed page that draws
     * only the running-string margin boxes ([RunningStrings]). The document is spent afterwards.
     * Null (nothing to stamp) when that print doesn't give exactly the same number of pages.
     */
    private suspend fun strings(
        page: PageGeometry,
        overlay: RunningStrings.Overlay,
        output: File
    ): File? {
        if (overlay.pageTexts.isEmpty()) return null
        js(RunningStrings.overlayScript(overlay.css(), overlay.pageTexts.size))
        settle()
        val file = File(output.parentFile, output.nameWithoutExtension + ".strings.pdf")
        val printed = printTo(page, file)
        if (printed == overlay.pageTexts.size) return file
        Log.w(TAG, "running strings printed $printed pages for ${overlay.pageTexts.size}; not stamped")
        file.delete()
        return null
    }

    /**
     * Third print, after the running strings': the document emptied to one margin-less page per
     * printed page carrying copies of its running elements where their margin boxes are
     * ([RunningElements]). Null when no page shows one, or the pages don't come out the same.
     */
    private suspend fun elements(
        page: PageGeometry,
        paged: PagedMedia,
        texts: List<String>,
        output: File
    ): File? {
        if (texts.isEmpty()) return null
        val pages = RunningElements.pagesOf(paged.elements, texts)
        val placed = RunningElements.place(paged.sheet, paged.elements, pages, texts.size, page)
        if (placed.all { it.isEmpty() }) return null
        js(RunningElements.overlayScript(placed, page, paged.sheet.pageFloats, paged.sheet.firstPageLeft))
        settle()
        val file = File(output.parentFile, output.nameWithoutExtension + ".elements.pdf")
        val printed = printTo(page.copy(marginPt = 0), file)
        if (printed == texts.size) return file
        Log.w(TAG, "running elements printed $printed pages for ${texts.size}; not stamped")
        file.delete()
        return null
    }
}
