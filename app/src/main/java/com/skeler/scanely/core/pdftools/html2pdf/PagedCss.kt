/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.html2pdf

/** Reads what [RunningStrings] needs from a style sheet's text: string-set rules, margin boxes, page size. */
internal object PagedCss {
    private val FOOTNOTE_FLOAT = Regex("""(?i)footnote(\s+(page|column))?""")
    private val SIDES = setOf("", ":left", ":right", ":first")
    private val ROOT = Regex("""(?i)html|:root|body""")
    private val SIDE_TOKEN = Regex(""":(left|right)\b""")
    private val COUNTER_NAME = Regex("""[A-Za-z_][\w-]*""")
    private val IMPORTANT = Regex("""\s*!important\s*$""")

    internal class Found {
        val sets = ArrayList<RunningStrings.SetRule>()
        val boxes = ArrayList<RunningStrings.BoxRule>()
        val sizes = ArrayList<String>()
        val margins = ArrayList<Pair<Pair<String, String>, String>>()
        val footnotes = ArrayList<String>()
        val crossRefs = ArrayList<CrossRefs.Rule>()
        val footnoteStyle = FootnoteStyle.Builder()
        val pageFloats = ArrayList<PageFloatRule>()
        val noteCounters = HashSet<String>()
        val running = ArrayList<RunningElements.Rule>()
        val sideMargins = LinkedHashMap<String, ArrayList<Pair<String, String>>>()
        var firstPageLeft = false
    }

    fun parse(css: String): RunningStrings.Sheet {
        val found = Found()
        walk(CssBlocks.parse(css), found)
        if (found.firstPageLeft) swapSides(found)
        return RunningStrings.Sheet(
            found.sets,
            found.boxes,
            found.sizes.lastOrNull()?.let(CssPageSize::parse),
            found.footnotes,
            PageMargins.parse(
                found.margins.sortedBy { it.first.first.isNotEmpty() }.map { it.first.second to it.second }
            ),
            found.crossRefs,
            found.footnoteStyle.build(found.noteCounters),
            found.pageFloats,
            found.running,
            found.sideMargins.mapNotNull { (sel, decls) -> PageMargins.parse(decls)?.let { sel to it } }.toMap(),
            found.firstPageLeft
        )
    }

    private fun walk(blocks: List<CssBlocks.Block>, found: Found) {
        for (b in blocks) {
            val prelude = b.prelude
            when {
                prelude.startsWith("@media") -> if (mediaApplies(prelude)) walk(b.children, found)
                prelude.startsWith("@supports") -> walk(b.children, found)
                prelude.startsWith("@page") -> PageRules.read(b, found)
                prelude.startsWith("@") -> Unit
                else -> styleRule(b, found)
            }
        }
    }

    private fun styleRule(b: CssBlocks.Block, found: Found) {
        declaration(b.body, "string-set")?.let(StringSetValue::parse)
            ?.let { found.sets += RunningStrings.SetRule(b.prelude, it) }
        footnoteRule(b, found)
        found.crossRefs += CrossRefs.rules(b.prelude, declaration(b.body, "content"))
        PageFloatRule.of(b.prelude, b.body)?.let { found.pageFloats += it }
        if (ROOT.matches(b.prelude.trim()) && leftFirst(b.body)) found.firstPageLeft = true
        RunningElements.rule(b.prelude, b.body)?.let { found.running += it }
        if ("::footnote-" in b.prelude) {
            for (selector in splitTopLevel(b.prelude, ',')) {
                val prefix = selector.substringBeforeLast("::footnote-").trim()
                when (val part = selector.substringAfterLast("::footnote-", "").trim()) {
                    "call", "marker" -> found.footnoteStyle.rule(prefix, part, b.body)
                }
            }
        }
    }

    private fun footnoteRule(b: CssBlocks.Block, found: Found) {
        // `float: footnote page | column` (Prince) is a footnote too.
        if (declaration(b.body, "float")?.let(FOOTNOTE_FLOAT::matches) != true) return
        found.footnotes += b.prelude
        declaration(b.body, "counter-increment")?.let { v ->
            COUNTER_NAME.findAll(v).forEach { found.noteCounters += it.value }
        }
    }

    /**
     * `html { break-before: left }` makes the first page a left page in Prince; Blink's first page
     * is always a right one, so the @page rules swap :left and :right instead (the page does the
     * same in the document, PagedMedia.swapSidesScript) and every page keeps its rules.
     */
    private fun swapSides(found: Found) {
        val boxes = found.boxes.map { it.copy(pageSelector = swapSide(it.pageSelector)) }
        found.boxes.clear()
        found.boxes += boxes
        val sides = found.sideMargins.entries.associate { (k, v) -> swapSide(k) to v }
        found.sideMargins.clear()
        found.sideMargins.putAll(sides)
        val margins = found.margins.map { (k, v) -> (swapSide(k.first) to k.second) to v }
        found.margins.clear()
        found.margins += margins
    }

    fun swapSide(selector: String): String =
        SIDE_TOKEN.replace(selector) { if (it.groupValues[1] == "left") ":right" else ":left" }

    private fun leftFirst(body: String): Boolean {
        val side = declaration(body, "break-before") ?: declaration(body, "page-break-before")
        return side == "left" || side == "verso"
    }

    private fun mediaApplies(prelude: String): Boolean {
        val q = prelude.removePrefix("@media").lowercase()
        return "print" in q || "all" in q || !("screen" in q || "speech" in q)
    }

    /** The last value of [name] in a declaration block (the cascade's winner within one rule). */
    fun declaration(body: String, name: String): String? =
        Regex("""(?:^|[;{\s])${Regex.escape(name)}\s*:\s*((?:"[^"]*"|'[^']*'|[^;}])+)""")
            .findAll(body).lastOrNull()?.groupValues?.get(1)?.replace(IMPORTANT, "")?.trim()
}

/** A small CSS block reader: rules and at-rules with their nested blocks, comments removed. */
internal object CssBlocks {
    class Block(val prelude: String, val body: String, val children: List<Block>)

    /** A block's own declarations: its body without the nested blocks (margin boxes and such). */
    fun ownDeclarations(b: Block): String {
        var own = b.body
        for (c in b.children) own = own.replace(c.prelude, "").replace("{" + c.body + "}", "")
        return own
    }

    fun parse(css: String): List<Block> {
        val text = css.replace(Regex("""/\*[\s\S]*?\*/"""), "")
        return blocks(text, 0, text.length)
    }

    private fun blocks(s: String, from: Int, to: Int): List<Block> {
        val out = ArrayList<Block>()
        var i = from
        var start = from
        while (i < to) {
            when (s[i]) {
                '"', '\'' -> i = skipString(s, i)
                ';' -> start = i + 1
                '{' -> {
                    val end = matching(s, i, to)
                    val prelude = s.substring(start, i).trim()
                    out += Block(prelude, s.substring(i + 1, end), blocks(s, i + 1, end))
                    i = end
                    start = end + 1
                }
            }
            i++
        }
        return out
    }

    private fun skipString(s: String, at: Int): Int {
        var i = at + 1
        while (i < s.length && s[i] != s[at]) i += if (s[i] == '\\') 2 else 1
        return minOf(i, s.length - 1)
    }

    private fun matching(s: String, open: Int, to: Int): Int {
        var depth = 0
        var i = open
        while (i < to) {
            when (s[i]) {
                '"', '\'' -> i = skipString(s, i)
                '{' -> depth++
                '}' -> if (--depth == 0) return i
            }
            i++
        }
        return to
    }
}

/**
 * A CSS `@page { size }` value in points (width, height), or null for `auto` and anything not
 * understood. Chrome's print dialog and Prince print at the size the page asks for; WebView's print
 * path only shrinks it onto the paper it is given, so the paper is set to it.
 */
internal object CssPageSize {
    private const val MM_PER_INCH = 25.4
    private const val PT_PER_INCH = 72.0
    private const val PX_PER_INCH = 96.0
    private const val PT_PER_PC = 12.0
    private const val Q_PER_MM = 4.0
    private const val CM_TO_MM = 10.0
    private const val MIN_PT = 36.0
    private const val MAX_PT = 14_400.0

    /** ISO and North American names, portrait, in millimetres. */
    private val NAMED = mapOf(
        "a5" to (148.0 to 210.0), "a4" to (210.0 to 297.0), "a3" to (297.0 to 420.0),
        "b5" to (176.0 to 250.0), "b4" to (250.0 to 353.0), "jis-b5" to (182.0 to 257.0),
        "jis-b4" to (257.0 to 364.0), "letter" to (215.9 to 279.4), "legal" to (215.9 to 355.6),
        "ledger" to (279.4 to 431.8)
    )
    private val LENGTH = Regex("""^(\d*\.?\d+)(mm|cm|in|pt|pc|px|q)$""")

    fun parse(value: String?): Pair<Double, Double>? {
        val words = value?.lowercase()?.split(Regex("""\s+"""))?.filter { it.isNotEmpty() }.orEmpty()
        val rest = words.filterNot { it == "landscape" || it == "portrait" }
        val named = rest.firstNotNullOfOrNull { NAMED[it] }?.let { (w, h) -> mm(w) to mm(h) }
        val lengths = rest.mapNotNull(::length)
        val size = named ?: when (lengths.size) {
            1 -> lengths[0] to lengths[0]
            2 -> lengths[0] to lengths[1]
            else -> null
        }
        return size?.let { orient(it, words) }?.takeIf { (w, h) -> w in MIN_PT..MAX_PT && h in MIN_PT..MAX_PT }
    }

    /** `landscape` makes the long side horizontal, `portrait` vertical; neither keeps the size as given. */
    private fun orient(size: Pair<Double, Double>, words: List<String>): Pair<Double, Double> {
        val (w, h) = size
        return when {
            "landscape" in words && w < h -> h to w
            "portrait" in words && w > h -> h to w
            else -> size
        }
    }

    private fun mm(v: Double) = v / MM_PER_INCH * PT_PER_INCH

    fun length(word: String): Double? {
        val m = LENGTH.find(word) ?: return null
        val v = m.groupValues[1].toDouble()
        return when (m.groupValues[2]) {
            "mm" -> mm(v)
            "cm" -> mm(v * CM_TO_MM)
            "q" -> mm(v / Q_PER_MM)
            "in" -> v * PT_PER_INCH
            "pc" -> v * PT_PER_PC
            "px" -> v / PX_PER_INCH * PT_PER_INCH
            else -> v
        }
    }
}

/**
 * A page margin's length: points, plus parts relative to the page, resolved once the paper is
 * known. In a page margin Blink takes `vw`/`vh` as 1% of the page's width/height (`10vw` on A4 is
 * 59.5 pt, whatever the window), and that is what the print gets.
 */
data class PageLength(
    val pt: Double,
    val vw: Double = 0.0,
    val vh: Double = 0.0,
    val vmin: Double = 0.0,
    val vmax: Double = 0.0
) {
    fun resolve(widthPt: Double, heightPt: Double): Double {
        val relative = vw * widthPt + vh * heightPt + vmin * minOf(widthPt, heightPt) + vmax * maxOf(widthPt, heightPt)
        return pt + relative / PERCENT
    }

    private companion object {
        const val PERCENT = 100.0
    }
}

/** The page box margins an `@page` rule sets; null sides keep the print setting's margin. */
data class PageMargins(val top: PageLength?, val right: PageLength?, val bottom: PageLength?, val left: PageLength?) {
    companion object {
        val PROPERTIES = listOf("margin", "margin-top", "margin-right", "margin-bottom", "margin-left")
        private const val TOP = 0
        private const val RIGHT = 1
        private const val BOTTOM = 2
        private const val LEFT = 3
        private const val SIDES = 4

        /** Declarations in source order, as (property, value); the shorthand expands like CSS's. */
        fun parse(declarations: List<Pair<String, String>>): PageMargins? {
            if (declarations.isEmpty()) return null
            val sides = arrayOfNulls<PageLength>(SIDES)
            for ((property, value) in declarations) {
                val v = value.lowercase().split(Regex("""\s+""")).filter { it.isNotEmpty() }.map(::points)
                when (property) {
                    "margin" -> expand(v)?.forEachIndexed { i, x -> sides[i] = x }
                    "margin-top" -> sides[TOP] = v.firstOrNull()
                    "margin-right" -> sides[RIGHT] = v.firstOrNull()
                    "margin-bottom" -> sides[BOTTOM] = v.firstOrNull()
                    "margin-left" -> sides[LEFT] = v.firstOrNull()
                }
            }
            return PageMargins(sides[TOP], sides[RIGHT], sides[BOTTOM], sides[LEFT])
        }

        private val VIEWPORT = Regex("""^(-?\d*\.?\d+)(vw|vh|vmin|vmax)$""")

        private fun points(word: String): PageLength? {
            val m = VIEWPORT.find(word)
            if (m != null) {
                val n = m.groupValues[1].toDouble()
                return when (m.groupValues[2]) {
                    "vw" -> PageLength(0.0, vw = n)
                    "vh" -> PageLength(0.0, vh = n)
                    "vmin" -> PageLength(0.0, vmin = n)
                    else -> PageLength(0.0, vmax = n)
                }
            }
            return (if (word == "0") 0.0 else CssPageSize.length(word))?.let { PageLength(it) }
        }

        /** CSS's 1–4 value shorthand: top, right (= top), bottom (= top), left (= right). */
        private fun expand(v: List<PageLength?>): List<PageLength?>? {
            if (v.size !in 1..SIDES) return null
            val top = v[TOP]
            val right = v.getOrElse(RIGHT) { top }
            return listOf(top, right, v.getOrElse(BOTTOM) { top }, v.getOrElse(LEFT) { right })
        }
    }
}

/**
 * Page-side placement Blink drops (pagefloats.js does it): `float: top | bottom | inside | outside`,
 * `margin-inside`, `margin-outside` (Prince) and `text-align: inside | outside`.
 */
data class PageFloatRule(
    val selector: String,
    val float: String?,
    val marginOutside: String?,
    val marginInside: String?,
    val textAlign: String?
) {
    fun json(): org.json.JSONArray = org.json.JSONArray().put(selector).put(
        org.json.JSONObject().put("float", float ?: org.json.JSONObject.NULL)
            .put("marginOutside", marginOutside ?: org.json.JSONObject.NULL)
            .put("marginInside", marginInside ?: org.json.JSONObject.NULL)
            .put("textAlign", textAlign ?: org.json.JSONObject.NULL)
    )

    companion object {
        private val FLOATS = setOf("top", "bottom", "inside", "outside")
        private val SIDES = setOf("inside", "outside")

        fun of(selector: String, body: String): PageFloatRule? {
            val float = PagedCss.declaration(body, "float")?.split(' ')?.firstOrNull()?.takeIf { it in FLOATS }
            val align = PagedCss.declaration(body, "text-align")?.takeIf { it in SIDES }
            val rule = PageFloatRule(
                selector,
                float,
                PagedCss.declaration(body, "margin-outside"),
                PagedCss.declaration(body, "margin-inside"),
                align
            )
            return rule.takeIf { listOf(float, rule.marginOutside, rule.marginInside, align).any { it != null } }
        }
    }
}

/** A `string-set` value: per name, the tokens the page script evaluates. */
internal object StringSetValue {
    private const val VALUE_AFTER = 'f'
    private const val VALUE_BEFORE = 'b'
    private const val VALUE_ATTR = 'a'
    private const val VALUE_LITERAL = 's'
    private const val VALUE_TEXT = 't'
    private const val G_ATTR = 4
    private const val G_CONTENT = 3
    private const val G_SINGLE = 2
    private const val G_DOUBLE = 1

    // `contents` is the older GCPM (and Prince) spelling of content(text).
    private val SET_TOKEN = Regex(
        """"([^"]*)"|'([^']*)'|content\(\s*([a-z-]*)\s*\)|attr\(\s*([\w-]+)\s*\)|(?<![\w(-])contents(?![\w-])"""
    )
    private val SET_ITEM = Regex("""^\s*([A-Za-z_][\w-]*)\s+(.+)$""")

    /** `name content(), other "x" attr(y)` → per name, its tokens; `none` or junk gives null. */
    fun parse(value: String): List<Pair<String, List<Pair<Char, String>>>>? =
        splitTopLevel(value, ',').mapNotNull { part ->
            val m = SET_ITEM.find(part)
            val tokens = m?.let { SET_TOKEN.findAll(it.groupValues[2]).map(::token).toList() }.orEmpty()
            if (m == null || tokens.isEmpty()) null else m.groupValues[1] to tokens
        }.ifEmpty { null }

    private fun token(t: MatchResult): Pair<Char, String> {
        val g = t.groupValues
        return when {
            t.value.startsWith("\"") -> VALUE_LITERAL to g[G_DOUBLE]
            t.value.startsWith("'") -> VALUE_LITERAL to g[G_SINGLE]
            t.value.startsWith("attr") -> VALUE_ATTR to g[G_ATTR]
            g[G_CONTENT] == "before" -> VALUE_BEFORE to ""
            g[G_CONTENT] == "after" -> VALUE_AFTER to ""
            else -> VALUE_TEXT to ""
        }
    }
}

/** Splits on [sep] outside quotes, escapes, parentheses and brackets (selector lists, value lists). */
private fun splitTopLevel(s: String, sep: Char): List<String> {
    val out = ArrayList<String>()
    val text = TextState()
    var depth = 0
    var start = 0
    s.forEachIndexed { i, c ->
        if (text.consumes(c)) return@forEachIndexed
        when (c) {
            '(', '[' -> depth++
            ')', ']' -> depth--
            sep -> if (depth == 0) {
                out += s.substring(start, i)
                start = i + 1
            }
        }
    }
    out += s.substring(start)
    return out
}

/** Whether a character belongs to a quoted string or an escape, read one character at a time. */
private class TextState {
    private var quote: Char? = null
    private var escaped = false

    fun consumes(c: Char): Boolean {
        val open = quote
        when {
            escaped -> escaped = false
            c == '\\' -> escaped = true
            open != null -> if (c == open) quote = null
            c == '"' || c == '\'' -> quote = c
            else -> return false
        }
        return true
    }
}

/** `@page` rules: size, margins by page side, footnote area, margin box contents. */
internal object PageRules {
    private val SIDES = setOf("", ":left", ":right", ":first")
    private val MARGIN_BOX = Regex("""@((?:top|bottom|left|right)-[a-z-]+)\s*$""")
    private val FOOTNOTE_WORD = Regex("""(?<![\w-])footnote(?![\w-])""")

    fun read(b: CssBlocks.Block, found: PagedCss.Found) {
        val selector = b.prelude.removePrefix("@page").trim()
        if (selector.isEmpty()) PagedCss.declaration(b.body, "size")?.let { found.sizes += it }
        // The page box the layout measures is the first page's, a right page: plain @page margins,
        // then :right's over them.
        if (selector.isEmpty() || selector == ":right") pageMargins(b, selector, found)
        // Each page's own margins, where running elements' boxes sit.
        if (selector in SIDES) {
            val own = CssBlocks.ownDeclarations(b)
            val list = found.sideMargins.getOrPut(selector) { ArrayList() }
            for (side in PageMargins.PROPERTIES) PagedCss.declaration(own, side)?.let { list += side to it }
        }
        b.children.forEach { pageChild(it, selector, found) }
    }

    private fun pageMargins(b: CssBlocks.Block, selector: String, found: PagedCss.Found) {
        val own = CssBlocks.ownDeclarations(b)
        if (PagedCss.declaration(own, "counter-reset")?.let { FOOTNOTE_WORD.containsMatchIn(it) } == true) {
            found.footnoteStyle.perPage = true
        }
        for (side in PageMargins.PROPERTIES) {
            PagedCss.declaration(own, side)?.let { found.margins += (selector to side) to it }
        }
    }

    private fun pageChild(c: CssBlocks.Block, selector: String, found: PagedCss.Found) {
        // `@footnotes` is Prince's older name for GCPM's `@footnote`.
        if (c.prelude == "@footnote" || c.prelude == "@footnotes") found.footnoteStyle.area(c.body)
        val box = MARGIN_BOX.find(c.prelude)?.groupValues?.get(1)
        val content = PagedCss.declaration(c.body, "content")
        if (box != null && content != null) {
            found.boxes += RunningStrings.BoxRule(selector, box, content, found.boxes.size)
        }
    }
}
