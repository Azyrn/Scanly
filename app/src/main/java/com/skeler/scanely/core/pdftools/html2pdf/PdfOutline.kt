/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.html2pdf

import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs

/** One heading of the page: its level (1 = h1), its text, and where it starts as a fraction of the document. */
data class OutlineHeading(val level: Int, val title: String, val at: Double = 0.0)

/** A heading placed on the printed page it landed on (0-based). */
data class OutlineEntry(val level: Int, val title: String, val page: Int)

/**
 * PDF bookmarks for printed HTML. WebView's print path writes none, while Prince (and the CSS GCPM
 * `bookmark-level` defaults) give h1–h6 one each. The headings are found in the printed text, page
 * by page in document order, and written as an outline in an incremental update, so the printed
 * bytes stay exactly as WebView wrote them.
 */
object PdfOutline {

    /**
     * Collects h1–h6 in document order with where each starts, as a fraction of the document's
     * height; headings with no box (display:none) are left out.
     */
    const val HEADINGS_SCRIPT = "(function(){var o=[],H=Math.max(1,document.documentElement.scrollHeight);" +
        "document.querySelectorAll('h1,h2,h3,h4,h5,h6').forEach(function(h){var r=h.getClientRects();" +
        "if(!r.length)return;var t=(h.innerText||h.textContent||'').replace(/\\s+/g,' ').trim();" +
        "if(t)o.push([+h.tagName.charAt(1),t,(r[0].top+window.scrollY)/H]);});" +
        "return JSON.stringify(o.slice(0,2000));})()"

    private const val MAX_TITLE = 200
    private const val MATCH_PREFIX = 60
    private const val HALF_PAGE = 0.5
    private val LEVELS = 1..6

    /** [raw] is evaluateJavascript's result: the JSON of a string that holds the JSON array. */
    fun parseHeadings(raw: String?): List<OutlineHeading> = runCatching {
        val array = JSONArray(JSONArray("[$raw]").getString(0))
        (0 until array.length()).mapNotNull { i ->
            val item = array.getJSONArray(i)
            val level = item.getInt(0)
            val title = item.getString(1).take(MAX_TITLE)
            val at = item.optDouble(2, 0.0).coerceIn(0.0, 1.0)
            if (level in LEVELS && title.isNotBlank()) OutlineHeading(level, title, at) else null
        }
    }.getOrDefault(emptyList())

    /**
     * Places each heading on a page, at or after the previous heading's, whose text holds it (case
     * and whitespace ignored, as print styles may change both). Of several such pages (a table of
     * contents repeats every heading) the one nearest the heading's place in the document wins. A
     * heading not found (hidden by print styles) is left out rather than guessed.
     */
    fun place(headings: List<OutlineHeading>, pageTexts: List<String>): List<OutlineEntry> =
        locate(headings, pageTexts).zip(headings).mapNotNull { (page, h) ->
            page?.let { OutlineEntry(h.level, h.title, it) }
        }

    /** [place]'s page for each heading, null where it isn't found. */
    fun locate(headings: List<OutlineHeading>, pageTexts: List<String>): List<Int?> {
        val pages = pageTexts.map(::norm)
        var cursor = 0 to 0
        return headings.map { h ->
            val needle = norm(h.title).take(MATCH_PREFIX)
            val expected = h.at * pages.size
            val hit = needle.takeIf { it.isNotEmpty() }?.let { hits(pages, it, cursor) }
                ?.minByOrNull { abs(it.first + HALF_PAGE - expected) }
            if (hit != null) cursor = hit.first to hit.second + needle.length
            hit?.first
        }
    }

    /** The first occurrence on each page from [from] on. */
    private fun hits(pages: List<String>, needle: String, from: Pair<Int, Int>): List<Pair<Int, Int>> =
        (from.first until pages.size).mapNotNull { p ->
            pages[p].indexOf(needle, if (p == from.first) from.second else 0).takeIf { it >= 0 }?.let { p to it }
        }

    // Hyphens go too: a justified, hyphenated page prints "pa-riatur" where the page's text has
    // "pariatur" (and a heading's own hyphens are dropped on both sides alike).
    private fun norm(s: String) = s.lowercase().filterNot { it.isWhitespace() || it in HYPHENS }

    private const val HYPHENS = "-\u2010\u2011\u00AD"

    /**
     * Appends the outline to [pdf]. Returns false, leaving the file untouched, when the file isn't
     * the shape WebView writes (one classic xref table, plain catalog and page tree objects) or
     * already has an outline.
     */
    fun write(pdf: File, entries: List<OutlineEntry>): Boolean {
        val doc = entries.takeIf { it.isNotEmpty() }?.let { PdfTail.read(pdf) }
        val pageRefs = doc?.takeUnless { it.catalog.contains("/Outlines") }?.pageRefs().orEmpty()
        if (doc == null || pageRefs.isEmpty() || entries.any { it.page !in pageRefs.indices }) return false
        val update = OutlineUpdate(doc, entries, pageRefs).bytes()
        RandomAccessFile(pdf, "rw").use { f ->
            f.seek(f.length())
            f.write(update)
        }
        return true
    }
}

/** The objects an outline adds, and the update section (objects, xref, trailer) that holds them. */
private class OutlineUpdate(
    private val doc: PdfTail,
    entries: List<OutlineEntry>,
    private val pageRefs: List<Int>
) {
    private class Node(val entry: OutlineEntry?, val id: Int) {
        val kids = ArrayList<Node>()
        var parent: Node? = null
        fun count(): Int = kids.size + kids.sumOf { it.count() }
    }

    private var next = doc.size
    private val root = tree(entries)
    private val objects = sortedMapOf<Int, String>()

    private fun tree(entries: List<OutlineEntry>): Node {
        val root = Node(null, next++)
        val stack = arrayListOf(root)
        for (e in entries) {
            while (stack.size > 1 && stack.last().entry!!.level >= e.level) stack.removeAt(stack.lastIndex)
            val node = Node(e, next++)
            node.parent = stack.last()
            stack.last().kids += node
            stack += node
        }
        return root
    }

    fun bytes(): ByteArray {
        objects[doc.root] = doc.catalog.substring(0, doc.catalog.lastIndexOf(">>")) +
            "/Outlines ${root.id} 0 R /PageMode /UseOutlines>>"
        objects[root.id] = "<</Type /Outlines /First ${root.kids.first().id} 0 R " +
            "/Last ${root.kids.last().id} 0 R /Count ${root.count()}>>"
        root.kids.forEach(::emit)
        return serialize()
    }

    private fun emit(node: Node) {
        val parent = node.parent!!
        val siblings = parent.kids
        val i = siblings.indexOf(node)
        val e = node.entry!!
        val sb = StringBuilder("<</Title ").append(pdfString(e.title)).append(" /Parent ${parent.id} 0 R")
        if (i > 0) sb.append(" /Prev ${siblings[i - 1].id} 0 R")
        if (i < siblings.lastIndex) sb.append(" /Next ${siblings[i + 1].id} 0 R")
        if (node.kids.isNotEmpty()) {
            // A negative count shows the item closed: only top-level items start open, as Prince's do.
            val open = if (parent === root) node.count() else -node.count()
            sb.append(" /First ${node.kids.first().id} 0 R /Last ${node.kids.last().id} 0 R /Count $open")
        }
        sb.append(" /Dest [${pageRefs[e.page]} 0 R /XYZ null null null]>>")
        objects[node.id] = sb.toString()
        node.kids.forEach(::emit)
    }

    private fun serialize(): ByteArray {
        val out = ByteArrayOutputStream()
        fun w(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
        val base = doc.length
        w("\n")
        val offsets = LinkedHashMap<Int, Long>()
        for ((num, body) in objects) {
            offsets[num] = base + out.size()
            w("$num 0 obj\n$body\nendobj\n")
        }
        val xrefAt = base + out.size()
        w("xref\n0 1\n0000000000 65535 f \n")
        for (run in runs(offsets.keys.toList())) {
            w("${run.first()} ${run.size}\n")
            for (num in run) w("%010d 00000 n \n".format(offsets[num]))
        }
        val info = doc.info?.let { " /Info $it 0 R" }.orEmpty()
        w("trailer\n<</Size $next /Root ${doc.root} 0 R$info /Prev ${doc.startXref}>>\nstartxref\n$xrefAt\n%%EOF\n")
        return out.toByteArray()
    }

    /** Consecutive object numbers share one xref subsection. */
    private fun runs(sorted: List<Int>): List<List<Int>> {
        val out = ArrayList<MutableList<Int>>()
        for (n in sorted) {
            if (out.isNotEmpty() && out.last().last() == n - 1) out.last() += n else out += mutableListOf(n)
        }
        return out
    }

    /** UTF-16BE with a byte order mark, as hex: any script, nothing to escape. */
    private fun pdfString(s: String): String = s.toList().joinToString("", "<FEFF", ">") { "%04X".format(it.code) }
}

/** What an update needs from the file: its trailer, xref offsets, catalog and page objects. */
private class PdfTail(
    private val bytes: ByteArray,
    val startXref: Long,
    val size: Int,
    val root: Int,
    val info: Int?,
    private val offsets: Map<Int, Long>
) {
    val length: Long get() = bytes.size.toLong()
    val catalog: String = objectBody(root)?.takeIf { it.startsWith("<<") && it.endsWith(">>") }.orEmpty()

    fun objectBody(num: Int): String? {
        val at = offsets[num]?.toInt() ?: return null
        val text = String(bytes, at, minOf(bytes.size - at, MAX_OBJECT), Charsets.ISO_8859_1)
        val start = text.indexOf("obj")
        val stop = listOf(text.indexOf("endobj"), text.indexOf("stream")).filter { it > start }.minOrNull()
        return if (start < 0 || stop == null) null else text.substring(start + "obj".length, stop).trim()
    }

    fun pageRefs(): List<Int> {
        val out = ArrayList<Int>()
        REF_PAGES.find(catalog)?.let { collect(it.groupValues[1].toInt(), out, 0) }
        return out
    }

    private fun collect(num: Int, out: MutableList<Int>, depth: Int) {
        val body = objectBody(num)?.takeIf { depth <= MAX_DEPTH } ?: return
        if (TYPE_PAGES.containsMatchIn(body)) {
            val kids = KIDS.find(body)?.groupValues?.get(1).orEmpty()
            REF.findAll(kids).forEach { collect(it.groupValues[1].toInt(), out, depth + 1) }
        } else if (TYPE_PAGE.containsMatchIn(body)) {
            out += num
        }
    }

    companion object {
        private const val MAX_OBJECT = 1 shl 16
        private const val MAX_DEPTH = 32
        private const val TAIL = 4096
        private const val ENTRY_KIND = 2
        private const val ENTRIES_GROUP = 3
        private val REF = Regex("""(\d+)\s+0\s+R""")
        private val REF_PAGES = Regex("""/Pages\s+(\d+)\s+0\s+R""")
        private val KIDS = Regex("""/Kids\s*\[([^\]]*)]""")
        private val TYPE_PAGES = Regex("""/Type\s*/Pages\b""")
        private val TYPE_PAGE = Regex("""/Type\s*/Page\b(?!s)""")
        private val START_XREF = Regex("""startxref\s+(\d+)\s+%%EOF\s*$""")
        private val SUBSECTION = Regex("""(\d+) (\d+)\r?\n((?:\d{10} \d{5} [nf]\s*\r?\n)*)""")

        /** Null for anything but one classic xref table with no earlier updates or encryption. */
        fun read(file: File): PdfTail? {
            val bytes = file.readBytes()
            val tail = String(bytes, maxOf(0, bytes.size - TAIL), minOf(TAIL, bytes.size), Charsets.ISO_8859_1)
            val startXref = START_XREF.find(tail)?.groupValues?.get(1)?.toLongOrNull()
            val trailer = tail.substringAfterLast("trailer", "")
            if (startXref == null || "/Prev" in trailer || "/Encrypt" in trailer) return null
            fun ref(key: String) = Regex("""/$key\s+(\d+)(?:\s+0\s+R)?""").find(trailer)?.groupValues?.get(1)?.toInt()
            val size = ref("Size")
            val root = ref("Root")
            val offsets = xref(bytes, startXref)
            if (size == null || root == null || offsets == null) return null
            return PdfTail(bytes, startXref, size, root, ref("Info"), offsets).takeIf { it.catalog.isNotEmpty() }
        }

        private fun xref(bytes: ByteArray, at: Long): Map<Int, Long>? {
            if (at !in 0 until bytes.size) return null
            val text = String(bytes, at.toInt(), bytes.size - at.toInt(), Charsets.ISO_8859_1)
            if (!text.startsWith("xref")) return null
            val table = text.substring("xref".length, text.indexOf("trailer").takeIf { it > 0 } ?: return null)
            val out = HashMap<Int, Long>()
            for (m in SUBSECTION.findAll(table.trimStart())) {
                val first = m.groupValues[1].toInt()
                m.groupValues[ENTRIES_GROUP].lines().filter { it.isNotBlank() }.forEachIndexed { k, line ->
                    val parts = line.trim().split(' ')
                    if (parts.getOrNull(ENTRY_KIND) == "n") out[first + k] = parts[0].toLong()
                }
            }
            return out.takeIf { it.isNotEmpty() }
        }
    }
}
