/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.html2pdf

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.floor

/**
 * CSS GCPM running elements: `position: running(name)` takes an element out of the flow and
 * `content: element(name)` shows it, as rich HTML, in a page margin box. Blink has neither: it
 * leaves the element in the text, its margin boxes take only text, and its print path clips
 * anything painted in the page margin.
 *
 * So the elements are captured (with the print styles they had) and removed from the flow before
 * the print; afterwards a third print of the emptied document, with no page margins, puts a copy
 * of each page's element where its margin box is, and that print is stamped over the first, as
 * the running strings are.
 */
object RunningElements {
    /** A `position: running(name)` rule. */
    data class Rule(val selector: String, val name: String)

    /** One running element: its name, its HTML, where it was (0..1), the text after it and before it. */
    data class Element(val name: String, val html: String, val at: Double, val anchor: String, val before: String = "")

    /** One page's margin box with its element and the box's rectangle on the page, in CSS px. */
    data class Placed(val box: String, val html: String, val rect: Rect)

    data class Rect(val x: Double, val y: Double, val w: Double, val h: Double)

    private val RUNNING = Regex("""running\(\s*([\w-]+)\s*\)""")
    internal val ELEMENT_FN = Regex("""element\(\s*([\w-]+)\s*(?:,\s*([a-z-]+)\s*)?\)""")
    private const val ANCHOR_INDEX = 3
    private const val BEFORE_INDEX = 4
    private const val PX_PER_PT = 4.0 / 3.0

    fun rule(selector: String, body: String): Rule? =
        PagedCss.declaration(body, "position")?.let(RUNNING::find)?.let { Rule(selector, it.groupValues[1]) }

    fun needed(sheet: RunningStrings.Sheet): Boolean =
        sheet.running.isNotEmpty() && sheet.boxes.any { ELEMENT_FN.containsMatchIn(it.content) }

    const val SCRIPT_ASSET = "html2pdf/running.js"

    /** The arguments for running.js, which captures the elements and takes them out of the flow. */
    fun captureOpts(rules: List<Rule>): String {
        val json = JSONArray()
        rules.forEach { json.put(JSONArray().put(it.selector).put(it.name)) }
        return JSONObject().put("rules", json).toString()
    }

    fun parse(raw: String?): List<Element> = runCatching {
        val array = JSONArray(JSONArray("[$raw]").getString(0))
        (0 until array.length()).map { i ->
            val a = array.getJSONArray(i)
            Element(
                name = a.getString(0),
                html = a.getString(1),
                at = a.optDouble(2, 0.0).coerceIn(0.0, 1.0),
                anchor = a.optString(ANCHOR_INDEX),
                before = a.optString(BEFORE_INDEX)
            )
        }
    }.getOrDefault(emptyList())

    /**
     * The page each element belongs to: where the text that followed it was printed (the
     * element itself no longer is), else where the text before it was, else its place in the
     * document.
     */
    fun pagesOf(elements: List<Element>, pageTexts: List<String>): List<Int> {
        val after = PdfOutline.locate(elements.map { OutlineHeading(1, it.anchor, it.at) }, pageTexts)
        // Nothing after it (the document's last element): the page of the text before it.
        val before = PdfOutline.locate(elements.map { OutlineHeading(1, it.before, it.at) }, pageTexts)
        val found = after.mapIndexed { i, p -> if (elements[i].anchor.isBlank()) before[i] else p ?: before[i] }
        var last = 0
        return found.mapIndexed { i, page ->
            val estimate = floor(elements[i].at * pageTexts.size).toInt()
            (page ?: estimate.coerceIn(last, pageTexts.lastIndex.coerceAtLeast(0)))
                .also { last = it }
        }
    }

    /**
     * Per printed page, the element boxes it shows: the winning margin box rule (as for running
     * strings) whose content is `element(name[, policy])`, resolved like string().
     */
    fun place(
        sheet: RunningStrings.Sheet,
        elements: List<Element>,
        pages: List<Int>,
        pageCount: Int,
        paper: PageGeometry
    ): List<List<Placed>> {
        val values = elements.mapIndexed { i, e -> RunningStrings.Assignment(e.name, i.toString(), e.at, "") }
        return (0 until pageCount).map { p ->
            val margins = ElementBoxes.marginsPx(sheet, paper, p)
            OverlayPages.BOXES.mapNotNull { box ->
                val content = OverlayPages.winner(sheet, box, p)?.content ?: return@mapNotNull null
                val m = ELEMENT_FN.find(content) ?: return@mapNotNull null
                val policy = m.groupValues[2].ifEmpty { "first" }
                val index = RunningStrings.resolve(m.groupValues[1], policy, values, pages, p)
                index.toIntOrNull()?.let { Placed(box, elements[it].html, ElementBoxes.rect(box, paper, margins)) }
            }
        }
    }

    /**
     * Empties the document into one margin-less page per printed page, each with its boxes. Each
     * page resets `page` and `pages`, so counter(page) inside an element reads its page (in the
     * flow Blink's page counter is 0), and [sideFloats] (`float: inside | outside`) turn left or
     * right by the page's side, as pagefloats.js does for the document.
     */
    fun overlayScript(
        placed: List<List<Placed>>,
        paper: PageGeometry,
        sideFloats: List<PageFloatRule> = emptyList(),
        firstLeft: Boolean = false
    ): String {
        val w = paper.widthPt * PX_PER_PT
        val h = paper.heightPt * PX_PER_PT
        val pages = JSONArray()
        for (page in placed) {
            val boxes = JSONArray()
            page.forEach { b ->
                val box = JSONObject().put("box", b.box).put("html", b.html)
                boxes.put(box.put("x", b.rect.x).put("y", b.rect.y).put("w", b.rect.w).put("h", b.rect.h))
            }
            pages.put(boxes)
        }
        val css = ElementBoxes.overlayCss(paper, w, h)
        val floats = JSONArray()
        sideFloats.filter { it.float == "inside" || it.float == "outside" }
            .forEach { floats.put(JSONArray().put(it.selector).put(it.float)) }
        return "(function(P,css,F,FL){var b=document.body;while(b.firstChild)b.removeChild(b.firstChild);" +
            "b.removeAttribute('style');document.documentElement.removeAttribute('style');" +
            "var s=document.createElement('style');s.textContent=css;document.head.appendChild(s);" +
            "P.forEach(function(boxes,i){var pg=document.createElement('scanly-el-pg');pg.className='scanly-el-pg';" +
            "pg.style.counterReset='page '+(i+1)+' pages '+P.length;" +
            "boxes.forEach(function(x){var d=document.createElement('scanly-el-box');d.className='scanly-el-box';" +
            "d.style.cssText='left:'+x.x+'px;top:'+x.y+'px;width:'+x.w+'px;height:'+x.h+'px;'+align(x.box);" +
            "d.innerHTML=x.html;pg.appendChild(d);});b.appendChild(pg);" +
            "var out=(i%2===0)!==FL?'right':'left',inn=out==='right'?'left':'right';F.forEach(function(f){var es;" +
            "try{es=pg.querySelectorAll(f[0]);}catch(e){return;}es.forEach(function(e){" +
            "e.style.setProperty('float',f[1]==='outside'?out:inn,'important');});});});return P.length;" +
            // GCPM's default alignment of each box.
            "function align(n){var v=n.indexOf('top')===0||n.indexOf('bottom')===0||n.indexOf('-corner')>0?" +
            "'align-items:center;':(/-top$/.test(n)?'align-items:flex-start;':/-bottom$/.test(n)?" +
            "'align-items:flex-end;':'align-items:center;');var hz=/-left$|^left-|left-corner$/.test(n)&&" +
            "n.indexOf('right')<0?(n.indexOf('corner')>0?'flex-end':'flex-start'):/-right$|^right-/.test(n)||" +
            "n==='top-right-corner'||n==='bottom-right-corner'?(n.indexOf('corner')>0?'flex-start':'flex-end')" +
            ":'center';return v+'justify-content:'+hz+';';}})(" +
            pages + "," + JSONObject.quote(css) + "," + floats + "," + firstLeft + ")"
    }
}

/** Where running elements' margin boxes sit on a page, and the overlay print's style sheet. */
internal object ElementBoxes {
    private const val PX_PER_PT = 4.0 / 3.0
    private const val TOP = 0
    private const val RIGHT = 1
    private const val BOTTOM = 2
    private const val LEFT = 3

    /** Page margins in px (top, right, bottom, left): plain @page, the page's side, :first on page 0. */
    fun marginsPx(sheet: RunningStrings.Sheet, paper: PageGeometry, page: Int): DoubleArray {
        val chosen = paper.marginPt.toDouble()
        // Sides as Blink numbers them: the rules were swapped already for a left first page.
        val side = if (page % 2 == 0) ":right" else ":left"
        val first = sheet.pageMargins[":first"].takeIf { page == 0 }
        val layers = listOfNotNull(sheet.pageMargins[""], sheet.pageMargins[side], first)
        fun pick(get: (PageMargins) -> PageLength?) =
            layers.mapNotNull(get).lastOrNull()?.resolve(paper.widthPt.toDouble(), paper.heightPt.toDouble()) ?: chosen
        return doubleArrayOf(pick { it.top }, pick { it.right }, pick { it.bottom }, pick { it.left })
            .map { it * PX_PER_PT }.toDoubleArray()
    }

    /**
     * The GCPM margin box areas: corners, the top/bottom bands between the side margins, the
     * left/right bands between the top and bottom margins.
     */
    fun rect(box: String, paper: PageGeometry, m: DoubleArray): RunningElements.Rect {
        val (x, width) = horizontal(box, paper.widthPt * PX_PER_PT, m[LEFT], m[RIGHT])
        val (y, height) = vertical(box, paper.heightPt * PX_PER_PT, m[TOP], m[BOTTOM])
        return RunningElements.Rect(x, y, width, height)
    }

    /** x and width: the left/right bands and corners by their side, else the band between the margins. */
    private fun horizontal(box: String, w: Double, l: Double, r: Double): Pair<Double, Double> {
        val band = box.substringBefore('-') // top, bottom, left, right
        val side = when {
            band == "left" || band == "right" -> band
            box.endsWith("-corner") -> box.substringAfter('-').substringBefore('-')
            else -> "" // a top or bottom band's box
        }
        return when (side) {
            "left" -> 0.0 to l
            "right" -> w - r to r
            else -> l to w - l - r
        }
    }

    /** y and height: the top and bottom bands, else the band between them. */
    private fun vertical(box: String, h: Double, t: Double, b: Double): Pair<Double, Double> =
        when (box.substringBefore('-')) {
            "top" -> 0.0 to t
            "bottom" -> h - b to b
            else -> t to h - t - b
        }

    fun overlayCss(paper: PageGeometry, w: Double, h: Double): String {
        val none = OverlayPages.BOXES.joinToString("") { "@$it{content:none!important}" }
        return "@page{size:${paper.widthPt}pt ${paper.heightPt}pt;margin:0!important;background:none!important;" +
            "border:0!important;$none}\n" +
            "html,body{margin:0!important;padding:0!important;border:0!important;background:none!important;" +
            "min-height:0!important;height:auto!important;columns:auto!important}" +
            "html::before,html::after,body::before,body::after{content:none!important;display:none!important}" +
            // A hair under a page tall, so rounding never spills a box onto an extra page.
            ".scanly-el-pg{display:block;position:relative;width:${w}px;height:${h - 1}px;overflow:hidden;" +
            "break-after:page;" +
            "break-inside:avoid;margin:0;padding:0}.scanly-el-pg:last-child{break-after:auto}" +
            ".scanly-el-box{position:absolute;display:flex;box-sizing:border-box;overflow:visible}\n"
    }
}
