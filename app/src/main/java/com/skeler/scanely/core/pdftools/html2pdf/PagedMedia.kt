/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.html2pdf

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.math.roundToInt

/** What CSS Paged Media asks of one render that WebView's own print path leaves out. */
internal class PagedMedia(
    val headings: List<OutlineHeading>,
    val sheet: RunningStrings.Sheet,
    val assignments: List<RunningStrings.Assignment>,
    val paper: PageGeometry,
    val footnotes: FootnoteLayout?,
    val crossRefs: CrossRefs.Layout?,
    /** The printed page box width in CSS px (leaders are laid out at it). */
    val boxWidthPx: Double = 0.0,
    /** Running elements, captured and taken out of the flow before printing. */
    val elements: List<RunningElements.Element> = emptyList()
) {
    fun overlay(texts: List<String>) = RunningStrings.Overlay(sheet, assignments, texts)

    companion object {
        /**
         * `html { break-before: left }`: Prince starts on a left page, Blink on a right one, so every
         * @page rule trades :left for :right (and back) in the CSSOM; Blink then puts the left
         * page's boxes, margins and backgrounds on page 1, as Prince does.
         */
        const val SWAP_SIDES_SCRIPT = "(function(){var n=0;function walk(rs){for(var i=0;i<rs.length;i++){" +
            "var r=rs[i];if(r.type===6&&/:(left|right)/.test(r.selectorText)){r.selectorText=r.selectorText" +
            ".replace(/:(left|right)/g,function(m){return m===':left'?':right':':left';});n++;}" +
            "else if(r.type===3&&r.styleSheet){try{walk(r.styleSheet.cssRules);}catch(e){}}" +
            "else if(r.cssRules){walk(r.cssRules);}}}for(var j=0;j<document.styleSheets.length;j++){" +
            "try{walk(document.styleSheets[j].cssRules);}catch(e){}}return n;})()"

        /**
         * The page's own size rounded to the whole points WebView prints at, so WebView has
         * nothing to shrink or centre (a 841.89 pt A4 on 842 pt paper moved every line).
         */
        fun exactSize(paper: PageGeometry): String =
            "(function(){var s=document.createElement('style');s.textContent=" +
                "'@page{size:${paper.widthPt}pt ${paper.heightPt}pt}';" +
                "(document.head||document.documentElement).appendChild(s);return 1;})()"
    }
}

/**
 * Reads what CSS Paged Media asks of the print from the loaded page, and lays out what has to be
 * in the document before printing (the page's own size, footnotes, cross-reference text).
 * [js] runs a script in the page, [settle] waits for its layout, [asset] reads an app asset.
 */
internal class PagedMediaReader(
    private val js: suspend (String) -> String?,
    private val settle: suspend () -> Unit,
    private val asset: (String) -> String
) {
    /** Everything is measured under the page's print rules (prepare.js swaps them in, then back). */
    suspend fun read(options: HtmlToPdfOptions, chosen: PageGeometry): PagedMedia {
        js("window.__scanly && __scanly.printRules(true)")
        try {
            return readUnderPrintRules(options, chosen)
        } finally {
            js("window.__scanly && __scanly.printRules(false)")
        }
    }

    private suspend fun readUnderPrintRules(options: HtmlToPdfOptions, chosen: PageGeometry): PagedMedia {
        val headings = PdfOutline.parseHeadings(js(PdfOutline.HEADINGS_SCRIPT))
        val sheet = RunningStrings.parse(decodeString(js(RunningStrings.CSS_SCRIPT)).orEmpty())
        val assignments = if (sheet.needed && !options.onePage) {
            RunningStrings.parseAssignments(js(RunningStrings.assignmentsScript(sheet)))
        } else {
            emptyList()
        }
        val paper = paperFor(sheet, options, chosen)
        if (paper != chosen) js(PagedMedia.exactSize(paper))
        if (sheet.firstPageLeft) js(PagedMedia.SWAP_SIDES_SCRIPT)
        if (options.onePage) return PagedMedia(headings, sheet, assignments, paper, null, null)
        // Out of the flow before anything measures pages.
        val elements = captureRunningElements(sheet)
        val box = FootnoteLayout.pageBoxPx(paper, sheet.margins)
        // Generated text first: it is part of the text the footnote layout measures.
        val crossRefs = sheet.crossRefs.takeIf { it.isNotEmpty() }?.let { insertCrossRefs(it, box.first) }
        if (sheet.pageFloats.isNotEmpty()) placePageFloats(sheet.pageFloats, box, sheet.firstPageLeft)
        val footnotes = sheet.footnotes.takeIf { it.isNotEmpty() }
            ?.let { layOutFootnotes(it, box, sheet.footnoteStyle) }
        return PagedMedia(headings, sheet, assignments, paper, footnotes, crossRefs, box.first, elements)
    }

    /** A page that sets its own size is printed at it; one long page keeps the chosen width. */
    private fun paperFor(sheet: RunningStrings.Sheet, options: HtmlToPdfOptions, chosen: PageGeometry): PageGeometry =
        sheet.pageSize?.takeUnless { options.onePage }?.let { (w, h) ->
            chosen.copy(widthPt = w.roundToInt(), heightPt = h.roundToInt())
        } ?: chosen

    private suspend fun captureRunningElements(sheet: RunningStrings.Sheet): List<RunningElements.Element> =
        if (RunningElements.needed(sheet)) {
            val script = asset(RunningElements.SCRIPT_ASSET)
            RunningElements.parse(js(script + "(" + RunningElements.captureOpts(sheet.running) + ")"))
        } else {
            emptyList()
        }

    private suspend fun insertCrossRefs(rules: List<CrossRefs.Rule>, widthPx: Double): CrossRefs.Layout? {
        val found = CrossRefs.parse(js(asset(CrossRefs.SCRIPT_ASSET) + ";" + CrossRefs.insertCall(rules)))
        js(CrossRefs.leadersCall(widthPx))
        return found
    }

    private suspend fun placePageFloats(rules: List<PageFloatRule>, box: Pair<Double, Double>, firstLeft: Boolean) {
        val opts = JSONObject().put("rules", JSONArray(rules.map { it.json() }))
            .put("width", box.first).put("height", box.second).put("firstLeft", firstLeft)
        js(asset(MEASURE_ASSET) + ";" + asset(PAGE_FLOATS_ASSET) + "($opts)")
        settle()
    }

    private suspend fun layOutFootnotes(
        selectors: List<String>,
        box: Pair<Double, Double>,
        style: FootnoteStyle
    ): FootnoteLayout? {
        val opts = JSONObject().put("selectors", JSONArray(selectors)).put("width", box.first).put("height", box.second)
            .put("style", style.json())
        val script = asset(MEASURE_ASSET) + ";" + asset(FootnoteLayout.SCRIPT_ASSET)
        val layout = FootnoteLayout.parse(js("$script($opts)"))
        settle()
        return layout
    }

    private companion object {
        const val MEASURE_ASSET = "html2pdf/measure.js"
        const val PAGE_FLOATS_ASSET = "html2pdf/pagefloats.js"
    }

    private fun decodeString(raw: String?): String? = runCatching { JSONTokener(raw).nextValue() as String }.getOrNull()
}
