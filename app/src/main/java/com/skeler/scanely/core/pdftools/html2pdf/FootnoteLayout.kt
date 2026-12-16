/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.html2pdf

import org.json.JSONObject

/**
 * What footnotes.js did with the page's `float: footnote` elements (CSS GCPM footnotes, which
 * Blink prints inline): how many it found and placed, and per note the text just before its call
 * (ending in the call's number) and the note's own start, to check the printed PDF with.
 */
data class FootnoteLayout(val notes: Int, val placed: Int, val checks: List<Check>) {

    /** Per note: the text just before its call, the note's own text, the text just after the call. */
    data class Check(val before: String, val text: String, val after: String = "")

    /**
     * Notes whose text the printed PDF shows on the page of their call: the page of the text
     * before the call or, as repeated paragraphs make that ambiguous, of the text after it.
     */
    fun verified(pageTexts: List<String>): Int {
        fun pages(of: (Check) -> String) = PdfOutline.locate(checks.map { OutlineHeading(1, of(it)) }, pageTexts)
        val before = pages { it.before }
        val texts = pages { it.text }
        val after = pages { it.after }
        return texts.indices.count { i -> texts[i] != null && (texts[i] == before[i] || texts[i] == after[i]) }
    }

    companion object {
        const val SCRIPT_ASSET = "html2pdf/footnotes.js"

        /** The page box in CSS px: the paper less the page's own margins, else the chosen ones. */
        fun pageBoxPx(paper: PageGeometry, margins: PageMargins?): Pair<Double, Double> {
            val m = paper.marginPt.toDouble()
            val w = paper.widthPt.toDouble()
            val h = paper.heightPt.toDouble()
            fun side(l: PageLength?) = l?.resolve(w, h) ?: m
            val width = w - side(margins?.left) - side(margins?.right)
            val height = h - side(margins?.top) - side(margins?.bottom)
            return width * PageGeometry.PX_PER_PT to height * PageGeometry.PX_PER_PT
        }

        /** [raw] is evaluateJavascript's result: the JSON of a string that holds the JSON object. */
        fun parse(raw: String?): FootnoteLayout? = runCatching {
            val o = JSONObject(org.json.JSONArray("[$raw]").getString(0))
            val check = o.optJSONArray("check")
            val checks = (0 until (check?.length() ?: 0)).map { i ->
                val c = check!!.getJSONArray(i)
                Check(c.getString(0), c.getString(1), c.optString(2))
            }
            FootnoteLayout(o.optInt("notes"), o.optInt("placed"), checks)
        }.getOrNull()?.takeIf { it.notes > 0 }
    }
}

/**
 * The page's own footnote styling: `::footnote-call`, `::footnote-marker` (declarations and a
 * `content` of strings and counter(footnote)) and `@page { @footnote { … } }` for the area.
 */
data class FootnoteStyle(
    val rules: List<Rule> = emptyList(),
    val areaCss: String = "",
    val counterStyles: String = "",
    val perPage: Boolean = false,
    private val noteCounters: Set<String> = emptySet()
) {
    /** One `X::footnote-call` or `X::footnote-marker` rule: X, which part, its declarations, its content. */
    data class Rule(val selector: String, val part: String, val css: String, val content: String?)

    val callCss get() = rules.filter { it.part == "call" }.joinToString("") { it.css }
    val markerCss get() = rules.filter { it.part == "marker" }.joinToString("") { it.css }
    val callContent get() = commonContent("call")
    val markerContent get() = commonContent("marker")
    private fun commonContent(part: String) = rules.filter { it.part == part }.mapNotNull { it.content }
        .distinct().singleOrNull()?.let { css(it, noteCounters) }

    fun json(): JSONObject {
        val list = org.json.JSONArray()
        for (rule in rules) {
            val item = JSONObject().put("selector", rule.selector).put("part", rule.part)
            list.put(item.put("css", rule.css).put("content", rule.content))
        }
        return JSONObject().put("areaCss", areaCss).put("counterStyles", counterStyles)
            .put("perPage", perPage).put("rules", list)
    }

    class Builder {
        private val rules = ArrayList<Rule>()
        private val styles = StringBuilder()
        private var areaCss = ""
        var perPage = false

        fun rule(selector: String, part: String, body: String) {
            val content = PagedCss.declaration(body, "content")?.let { symbolsToStyles(css(it, emptySet()), styles) }
            rules += Rule(selector.ifEmpty { "*" }, part, withoutContent(body), content)
        }

        fun area(body: String) {
            areaCss += withoutContent(body)
        }

        fun build(noteCounters: Set<String>) =
            FootnoteStyle(rules.toList(), areaCss, styles.toString(), perPage, noteCounters)
    }

    companion object {
        private val CONTENT = Regex("""(^|;)\s*content\s*:[^;]*""")
        private val COUNTER = Regex("""(counters?\(\s*)([\w-]+)""")
        const val NOTE_COUNTER = "scanly-fn"
        const val PAGE_COUNTER = "scanly-page"
        private val SYMBOLS = Regex("""symbols\(\s*((?:cyclic|numeric|alphabetic|symbolic|fixed)\s+)?([^)]*)\)""")
        private val STRING = Regex(""""[^"]*"|'[^']*'""")

        private fun withoutContent(body: String) = body.replace(CONTENT, "$1").trim().trimEnd(';') + ";"

        /**
         * `counter(footnote)` and the note's own counters name [NOTE_COUNTER], which each call and
         * marker sets to its note's number, so any counter style still applies (symbols('*', '†'),
         * lower-roman); `counter(chapter)` and the like stay, so `counter(chapter) "." counter(footnote)`
         * reads "3.7", not "7.7".
         */
        fun css(content: String, noteCounters: Set<String>): String =
            if (content.trim() == "none") {
                "none"
            } else {
                COUNTER.replace(content) { m ->
                    when (val name = m.groupValues[2]) {
                        "footnote", in noteCounters -> m.groupValues[1] + NOTE_COUNTER
                        // In the text, Blink's page counter is 0 (it counts only in margin boxes).
                        "page" -> m.groupValues[1] + PAGE_COUNTER
                        else -> m.value
                    }
                }
            }

        /**
         * `symbols(cyclic '*' '†')` (Prince also takes commas between the symbols) becomes a named
         * `@counter-style`, appended to [out]; the default type is symbolic, as CSS says.
         */
        fun symbolsToStyles(content: String, out: StringBuilder): String = SYMBOLS.replace(content) { m ->
            val name = "scanly-sym-" + (out.count { it == '@' } + 1)
            val system = m.groupValues[1].trim().ifEmpty { "symbolic" }
            val symbols = STRING.findAll(m.groupValues[2]).joinToString(" ") { it.value }
            out.append("@counter-style ").append(name).append("{system:").append(system)
                .append(";symbols:").append(symbols).append("}")
            name
        }
    }
}
