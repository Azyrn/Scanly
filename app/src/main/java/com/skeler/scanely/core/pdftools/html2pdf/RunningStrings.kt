/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.html2pdf

import org.json.JSONArray
import kotlin.math.floor

/**
 * CSS GCPM running strings (`string-set` on an element, `string()` in an @page margin box), which
 * Chrome and WebView don't implement: they drop both declarations, so the margin box prints empty.
 *
 * The page's style sheets are read as text (the CSSOM has already dropped the declarations),
 * each assignment is found on the printed page it landed on, and every page's value is resolved
 * as GCPM says. A second print of the same document, emptied and given one named page per
 * printed page, then draws only those boxes, with the page's own fonts and Blink's own margin box
 * layout, and is stamped over the first print.
 */
object RunningStrings {

    /**
     * The text of every style sheet of the document, in order (linked ones are served locally).
     * @import'ed sheets come first, as in the cascade; the CSSOM gives their resolved URLs, while
     * its rules are useless here (Blink has dropped the declarations this reads).
     */
    const val CSS_SCRIPT = "(function(){var o=[],seen={},depth=0;" +
        "function get(u){if(!u||seen[u])return null;seen[u]=1;try{var x=new XMLHttpRequest();" +
        "x.open('GET',u,false);x.send();return x.status===200?x.responseText:null;}catch(e){return null;}}" +
        "function imports(sheet){if(!sheet||depth>8)return;depth++;var rs;try{rs=sheet.cssRules;}catch(e){rs=[];}" +
        "for(var i=0;i<rs.length;i++){var r=rs[i];if(r.type!==3)continue;imports(r.styleSheet);" +
        "var t=get(r.href&&new URL(r.href,sheet.href||document.baseURI).href);if(t)o.push(t);}depth--;}" +
        "document.querySelectorAll('style,link[rel~=stylesheet]').forEach(function(n){imports(n.sheet);" +
        "if(n.tagName==='STYLE'){o.push(n.textContent);return;}var t=get(n.href);if(t)o.push(t);});" +
        "return o.join('\\n');})()"

    /** A string-set rule: the selector and, per name, the value as tokens the page script evaluates. */
    data class SetRule(val selector: String, val sets: List<Pair<String, List<Pair<Char, String>>>>)

    /** One margin box rule: its @page selector, the box (top-right...) and its content value. */
    data class BoxRule(val pageSelector: String, val box: String, val content: String, val order: Int)

    data class Sheet(
        val sets: List<SetRule>,
        val boxes: List<BoxRule>,
        val pageSize: Pair<Double, Double>? = null,
        /** Selectors of elements with `float: footnote`. */
        val footnotes: List<String> = emptyList(),
        val margins: PageMargins? = null,
        /** `target-counter(attr(…), page)` rules on ::before/::after. */
        val crossRefs: List<CrossRefs.Rule> = emptyList(),
        val footnoteStyle: FootnoteStyle = FootnoteStyle(),
        val pageFloats: List<PageFloatRule> = emptyList(),
        /** `position: running(name)` rules, and the page margins by @page selector ("", ":left", …). */
        val running: List<RunningElements.Rule> = emptyList(),
        val pageMargins: Map<String, PageMargins> = emptyMap(),
        /** The root asks for a left first page (already swapped into the rules above). */
        val firstPageLeft: Boolean = false
    ) {
        /** Only boxes whose winning content uses string() need drawing. */
        val needed: Boolean get() = sets.isNotEmpty() && boxes.any { STRING_FN.containsMatchIn(it.content) }
    }

    /** What the second print needs: the rules, the assignments and the first print's page texts. */
    class Overlay(val sheet: Sheet, val assignments: List<Assignment>, val pageTexts: List<String>) {
        fun css(): String = OverlayPages.css(sheet, assignments, pagesOf(assignments, pageTexts), pageTexts.size)
    }

    /** One assignment on the page: name, value, place in the document (0..1) and its text. */
    data class Assignment(val name: String, val value: String, val at: Double, val text: String)

    private const val AT_INDEX = 2
    private const val TEXT_INDEX = 3
    internal val STRING_FN = Regex("""string\(\s*([A-Za-z_][\w-]*)\s*(?:,\s*([a-z-]+)\s*)?\)""")

    fun parse(css: String): Sheet = PagedCss.parse(css)

    /** The page script that evaluates the string-set rules, in document order. */
    fun assignmentsScript(sheet: Sheet): String {
        val rules = JSONArray()
        for (r in sheet.sets) {
            val sets = JSONArray()
            for ((name, tokens) in r.sets) {
                val t = JSONArray()
                tokens.forEach { (kind, arg) -> t.put(JSONArray().put(kind.toString()).put(arg)) }
                sets.put(JSONArray().put(name).put(t))
            }
            rules.put(JSONArray().put(r.selector).put(sets))
        }
        return "(function(R){var o=[],H=Math.max(1,document.documentElement.scrollHeight);" +
            "function txt(e){return (e.innerText||e.textContent||'').replace(/\\s+/g,' ').trim();}" +
            "function pc(e,p){var c=getComputedStyle(e,p).content;" +
            "return c&&c!=='none'&&c!=='normal'?c.replace(/^\"|\"$/g,''):'';}" +
            // <title> too (Prince's `title { string-set: … }`): no box, assigned at the start.
            "document.querySelectorAll('head title, body *').forEach(function(e){var w=null;" +
            "R.forEach(function(r){try{if(e.matches(r[0]))w=r[1];}catch(x){}});" +
            "if(!w)return;var hd=e.tagName==='TITLE'&&!!e.closest('head');var rc=e.getClientRects();" +
            "if(!rc.length&&!hd)return;var t=hd?(e.textContent||'').replace(/\\s+/g,' ').trim():txt(e);" +
            "var at=hd?0:(rc[0].top+window.scrollY)/H;w.forEach(function(s){var v=s[1].map(function(k){" +
            "return k[0]==='t'?t:k[0]==='s'?k[1]:k[0]==='a'?(e.getAttribute(k[1])||''):" +
            "k[0]==='b'?pc(e,'::before'):pc(e,'::after');}).join('');" +
            "if(o.length<5000)o.push([s[0],v,at,hd?'':t]);});});return JSON.stringify(o);})(" + rules + ")"
    }

    fun parseAssignments(raw: String?): List<Assignment> = runCatching {
        val array = JSONArray(JSONArray("[$raw]").getString(0))
        (0 until array.length()).map { i ->
            val a = array.getJSONArray(i)
            Assignment(
                name = a.getString(0),
                value = a.getString(1),
                at = a.optDouble(AT_INDEX, 0.0).coerceIn(0.0, 1.0),
                text = a.getString(TEXT_INDEX)
            )
        }
    }.getOrDefault(emptyList())

    /**
     * The page each assignment landed on: found by its text like a heading ([PdfOutline.place]),
     * else estimated from its place in the document, never before the previous assignment's page.
     */
    fun pagesOf(assignments: List<Assignment>, pageTexts: List<String>): List<Int> {
        val found = PdfOutline.locate(assignments.map { OutlineHeading(1, it.text, it.at) }, pageTexts)
        var last = 0
        return found.mapIndexed { i, page ->
            (page ?: floor(assignments[i].at * pageTexts.size).toInt().coerceIn(last, pageTexts.lastIndex))
                .also { last = it }
        }
    }

    /**
     * Each page's value of every name, as GCPM's `string(name, policy)` gives it: `first` (the
     * default) = the page's first assignment, else the value carried in from earlier pages;
     * `last` = the page's last; `start` = the value the page starts with (its first assignment
     * when none is carried in); `first-except` = empty on pages that assign it.
     */
    fun resolve(name: String, policy: String, assignments: List<Assignment>, pages: List<Int>, page: Int): String {
        val mine = assignments.indices.filter { assignments[it].name == name }
        val onPage = mine.filter { pages[it] == page }.map { assignments[it].value }
        val entry = mine.lastOrNull { pages[it] < page }?.let { assignments[it].value }
        val value = when (policy) {
            "last" -> onPage.lastOrNull() ?: entry
            "start" -> entry ?: onPage.firstOrNull()
            "first-except" -> entry.takeIf { onPage.isEmpty() }
            else -> onPage.firstOrNull() ?: entry
        }
        return value.orEmpty()
    }

    /** Replaces the document's body with [count] blocks, each on its own named page. */
    fun overlayScript(css: String, count: Int): String {
        val literal = JSONArray().put(css).toString().removePrefix("[").removeSuffix("]")
        return "(function(css,n){var b=document.body;while(b.firstChild)b.removeChild(b.firstChild);" +
            "b.removeAttribute('style');document.documentElement.removeAttribute('style');" +
            "var s=document.createElement('style');s.textContent=css;document.head.appendChild(s);" +
            "for(var i=0;i<n;i++){var d=document.createElement('scanly-pg');d.className='scanly-pg';" +
            "d.style.setProperty('page','scanly-s'+i);b.appendChild(d);}return n;})(" + literal + "," + count + ")"
    }
}

/** The second print's style sheet: one named page per printed page drawing only its string() boxes. */
internal object OverlayPages {
    val BOXES = listOf(
        "top-left-corner", "top-left", "top-center", "top-right", "top-right-corner",
        "right-top", "right-middle", "right-bottom", "bottom-right-corner", "bottom-right",
        "bottom-center", "bottom-left", "bottom-left-corner", "left-bottom", "left-middle", "left-top"
    )

    /**
     * Whether an @page selector matches printed page [index] (0-based; the first page is a right
     * page). Named pages aren't known after printing, so a named selector never matches.
     */
    fun pageMatches(selector: String, index: Int): Boolean {
        val tokens = Regex(""":?[\w-]+""").findAll(selector).map { it.value }.toList()
        return tokens.all {
            when (it) {
                ":first" -> index == 0
                ":left" -> index % 2 == 1
                ":right" -> index % 2 == 0
                else -> false
            }
        }
    }

    private fun specificity(selector: String): Int =
        Regex(""":?[\w-]+""").findAll(selector).count()

    /** The rule whose content the margin box [box] has on printed page [page], as the cascade picks it. */
    fun winner(sheet: RunningStrings.Sheet, box: String, page: Int): RunningStrings.BoxRule? =
        sheet.boxes.filter { it.box == box && pageMatches(it.pageSelector, page) }
            .maxWithOrNull(compareBy({ specificity(it.pageSelector) }, { it.order }))

    /** The overlay's style sheet: per printed page, a named page that draws only the string() boxes. */
    fun css(
        sheet: RunningStrings.Sheet,
        assignments: List<RunningStrings.Assignment>,
        pages: List<Int>,
        pageCount: Int
    ): String {
        val sb = StringBuilder(OVERLAY_BASE)
        for (p in 0 until pageCount) {
            sb.append("@page scanly-s").append(p).append("{")
            for (box in BOXES) {
                val content = winner(sheet, box, p)?.content?.takeIf { RunningStrings.STRING_FN.containsMatchIn(it) }
                    ?.let { resolveContent(it, assignments, pages, p) }
                sb.append('@').append(box).append("{content:").append(content ?: "none").append("}")
            }
            sb.append("}\n")
        }
        return sb.toString()
    }

    /** string() becomes the page's literal; counter(page), counter(pages) and quotes are left to Blink. */
    private fun resolveContent(
        content: String,
        assignments: List<RunningStrings.Assignment>,
        pages: List<Int>,
        page: Int
    ): String = RunningStrings.STRING_FN.replace(content) { m ->
        val policy = m.groupValues[2].ifEmpty { "first" }
        cssString(RunningStrings.resolve(m.groupValues[1], policy, assignments, pages, page))
    }

    private fun cssString(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""

    /** Emptied document: no backgrounds or generated content of its own, one 1 px block per page. */
    private const val OVERLAY_BASE = "html,body{background:none!important;border:0!important;" +
        "padding:0!important;margin:0!important;min-height:0!important;height:auto!important;" +
        "box-shadow:none!important}html::before,html::after,body::before,body::after{content:none!important;" +
        "display:none!important}.scanly-pg{display:block!important;height:1px;visibility:hidden}\n" +
        "@page{background:none!important;border:0!important;box-shadow:none!important}\n"
}
