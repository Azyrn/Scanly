/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.html2pdf

import org.json.JSONArray
import org.json.JSONObject

/**
 * CSS GCPM generated cross-reference text in ::before/::after content, which Blink drops whole:
 * `target-counter(attr(href), page)`, `target-text(attr(href))` and `leader()`
 * (assets/html2pdf/xrefs.js does the page side).
 *
 * The text is put into the document as real spans (a two-digit placeholder for page numbers) and
 * each target gets an out-of-flow marker; the page is printed, each marker is found on its printed
 * page, then the markers go, the numbers replace the placeholders and the page is printed again.
 * A number narrower or wider than the placeholder can rewrap its line; a target that this moves to
 * another page is not corrected.
 */
object CrossRefs {
    /** One rule: the element selector, whether the text goes before or after, and its parts. */
    data class Rule(val selector: String, val before: Boolean, val parts: List<Part>)

    /**
     * [kind]: 's' a literal, 'n' the page number of the element attribute [value] points at,
     * 't' that element's text, 'l' a leader filled with [value].
     */
    data class Part(val kind: Char, val value: String)

    /** What the page script found: the references it added and every target, in document order. */
    data class Layout(val refs: Int, val targets: List<Target>)

    /** A referenced element: its id, the marker printed at its start in the first print, its text. */
    data class Target(val id: String, val text: String, val at: Double, val title: String = "")

    const val SCRIPT_ASSET = "html2pdf/xrefs.js"
    private val PSEUDO = Regex("""::?(after|before)\s*$""")
    private val PART = Regex(
        """"([^"]*)"|'([^']*)'|target-(counter|text)\(\s*attr\(\s*([\w-]+)[^)]*\)\s*(?:,\s*([\w-]+)[^)]*)?\)|""" +
            """leader\(\s*(?:"([^"]*)"|'([^']*)'|(dotted|solid|space))\s*\)"""
    )
    private const val G_DOUBLE = 1
    private const val G_SINGLE = 2
    private const val G_TARGET = 3
    private const val G_ATTR = 4
    private const val G_COUNTER = 5
    private const val G_LEADER_DOUBLE = 6
    private const val G_LEADER_SINGLE = 7
    private const val G_LEADER_KEYWORD = 8
    const val PLACEHOLDER = "00"
    private const val MARK = "qzxref"
    private const val TITLE_INDEX = 3
    private const val TITLE_MATCH = 60
    private val LEADERS = mapOf("dotted" to ". ", "solid" to "_", "space" to " ")

    /** The rules a style rule holds; empty unless its content uses target-counter(…, page) or target-text(). */
    fun rules(prelude: String, content: String?): List<Rule> {
        if (content == null || "target-" !in content) return emptyList()
        val parts = PART.findAll(content).mapNotNull(::part).toList()
        if (parts.none { it.kind == 'n' || it.kind == 't' }) return emptyList()
        return prelude.split(',').mapNotNull { sel ->
            val m = PSEUDO.find(sel.trim()) ?: return@mapNotNull null
            Rule(sel.trim().removeRange(m.range).trim().ifEmpty { "*" }, m.groupValues[1] == "before", parts)
        }
    }

    private fun part(m: MatchResult): Part? {
        val g = m.groupValues
        return when {
            m.value.startsWith("\"") -> Part('s', g[G_DOUBLE])
            m.value.startsWith("'") -> Part('s', g[G_SINGLE])
            m.value.startsWith("leader") -> Part('l', leaderFill(g))
            g[G_TARGET] == "text" -> Part('t', g[G_ATTR])
            g[G_COUNTER] == "page" -> Part('n', g[G_ATTR])
            else -> null
        }
    }

    private fun leaderFill(g: List<String>): String =
        g[G_LEADER_DOUBLE].ifEmpty { g[G_LEADER_SINGLE] }.ifEmpty { LEADERS[g[G_LEADER_KEYWORD]].orEmpty() }

    /** Calls xrefs.js (loaded before it) to add the references' text; returns what it found. */
    fun insertCall(rules: List<Rule>): String {
        val json = JSONArray()
        for (r in rules) {
            val parts = JSONArray()
            r.parts.forEach { parts.put(JSONArray().put(it.kind.toString()).put(it.value)) }
            json.put(JSONArray().put(r.selector).put(r.before).put(parts))
        }
        val opts = JSONObject().put("rules", json).put("placeholder", PLACEHOLDER).put("mark", MARK)
        return "__scanlyXref.insert($opts)"
    }

    /** Lays out leaders at the printed body width, in CSS px. */
    fun leadersCall(widthPx: Double): String = "__scanlyXref.leaders($widthPx)"

    fun parse(raw: String?): Layout? = runCatching {
        val o = JSONObject(JSONArray("[$raw]").getString(0))
        val t = o.getJSONArray("targets")
        val targets = (0 until t.length()).map { i ->
            val a = t.getJSONArray(i)
            Target(a.getString(0), a.getString(1), a.optDouble(2, 0.0).coerceIn(0.0, 1.0), a.optString(TITLE_INDEX))
        }
        Layout(o.getInt("refs"), targets)
    }.getOrNull()?.takeIf { it.refs > 0 && it.targets.isNotEmpty() }

    /**
     * Each target's printed page, 1-based, from its marker; a target whose marker isn't printed
     * (hidden by print styles) is left out. Markers exist only until [updateCall] runs, so later
     * rounds keep the pages of the first.
     */
    fun pages(layout: Layout, pageTexts: List<String>): Map<String, Int> {
        val pages = pageTexts.map { t -> t.filterNot { it.isWhitespace() } }
        return layout.targets.mapNotNull { t ->
            val p = pages.indexOfFirst { t.text in it }
            if (p >= 0) t.id to p + 1 else null
        }.toMap()
    }

    /**
     * After the numbers went in (and the markers out): each target's page again, by its text, on
     * its previous page or the next one (wider numbers push text on), else the one before.
     */
    fun pagesByText(layout: Layout, pageTexts: List<String>, previous: Map<String, Int>): Map<String, Int> {
        val pages = pageTexts.map { t -> t.lowercase().filterNot { it.isWhitespace() } }
        return previous.mapValues { (id, page) ->
            val title = layout.targets.firstOrNull { it.id == id }?.title
                ?.lowercase()?.filterNot { it.isWhitespace() }?.take(TITLE_MATCH).orEmpty()
            if (title.isEmpty()) return@mapValues page
            listOf(page, page + 1, page - 1).firstOrNull { p -> p in 1..pages.size && title in pages[p - 1] } ?: page
        }
    }

    /** Writes the numbers into the reference spans ("?" where the target wasn't found), redoes leaders. */
    fun updateCall(pages: Map<String, Int>, widthPx: Double): String =
        "__scanlyXref.update(" + JSONObject(pages.mapValues { it.value }).toString() + "," + widthPx + ")"
}
