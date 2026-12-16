/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

import com.skeler.scanely.core.pdfeditor.engine.PdfiumLink

/**
 * A paragraph's lines as one line of Markdown: emphasis, code spans and links from how the text
 * looks and what its link annotations say, words split at a line end joined again, and every
 * character Markdown would read as syntax escaped, so the text reads back exactly as on the page.
 *
 * [vocabulary] holds the document's words seen whole (lowercase), which decides whether a hyphen at
 * a line end split a word ("conver-" "sion") or belongs to it ("well-" "known"). [target] gives an
 * internal link's destination (a heading's anchor), or null to leave the text unlinked.
 */
internal class MdInline(private val vocabulary: Set<String>, private val target: (PdfiumLink) -> String?) {

    private class Piece(val text: String, val span: MdSpan, val spaceBefore: Boolean, val startsLine: Boolean) {
        inline fun continuesLink(previous: Piece, href: (PdfiumLink) -> String?): Boolean {
            val before = previous.span.link
            val after = span.link
            if (before === after) return true
            if (!startsLine || before == null || after == null) return false
            val destination = href(before)
            return destination != null && destination == href(after)
        }
    }

    @Suppress("CyclomaticComplexMethod")
    fun render(lines: List<MdLine>, table: Boolean = false): String {
        val pieces = pieces(lines)
        if (pieces.isEmpty()) return ""
        val out = StringBuilder()
        var i = 0
        while (i < pieces.size) {
            val link = pieces[i].span.link
            val j = linkEnd(pieces, i)
            if (i > 0 && pieces[i].spaceBefore) out.append(' ')
            val group = pieces.subList(i, j)
            val destination = link?.let(::destination)
            if (destination == null) {
                out.append(styled(group, table, linked = false))
            } else {
                val plain = group.joinToString(
                    ""
                ) { (if (it === group.first() || !it.spaceBefore) "" else " ") + it.text }
                // Browsers write "https://host" as "https://host/" in the annotation: the same address.
                if ((plain == link.uri || plain == link.uri?.let(::canonical)) && autolinkable(plain)) {
                    out.append('<').append(plain).append('>')
                } else {
                    out.append(
                        '['
                    ).append(styled(group, table, linked = true)).append("](").append(destination).append(')')
                }
            }
            i = j
        }
        return if (table) out.toString() else escapeStart(out.toString())
    }

    private fun linkEnd(pieces: List<Piece>, start: Int): Int {
        var end = start + 1
        while (end < pieces.size && pieces[end].continuesLink(pieces[end - 1], ::href)) end++
        return end
    }

    private fun href(link: PdfiumLink): String? =
        link.uri?.takeIf(String::isNotBlank)?.let(::canonical) ?: target(link)

    /** The same text as HTML: strong, em and code for how it looks, a for its links, the rest escaped. */
    @Suppress("CyclomaticComplexMethod")
    fun html(lines: List<MdLine>, bold: Boolean = true): String {
        val pieces = pieces(lines)
        val out = StringBuilder()
        var i = 0
        while (i < pieces.size) {
            val link = pieces[i].span.link
            val j = linkEnd(pieces, i)
            if (i > 0 && pieces[i].spaceBefore) out.append(' ')
            val href = link?.let(::href)
            if (href != null) out.append("<a href=\"").append(escapeHtml(href)).append("\">")
            var k = i
            while (k < j) {
                val look = pieces[k].span
                var m = k + 1
                while (m < j && sameLook(pieces[m].span, look)) m++
                if (k > i && pieces[k].spaceBefore) out.append(' ')
                val text = pieces.subList(
                    k,
                    m
                ).mapIndexed { n, p -> (if (n > 0 && p.spaceBefore) " " else "") + p.text }
                    .joinToString("")
                val tags = listOfNotNull(
                    "strong".takeIf { look.bold && bold },
                    "em".takeIf { look.italic },
                    "code".takeIf { look.mono }
                )
                tags.forEach { out.append('<').append(it).append('>') }
                out.append(escapeHtml(text))
                tags.asReversed().forEach { out.append("</").append(it).append('>') }
                k = m
            }
            if (href != null) out.append("</a>")
            i = j
        }
        return out.toString()
    }

    /** The lines' spans as pieces, line ends joined with a space or, where a word was split, without. */
    @Suppress("CyclomaticComplexMethod")
    private fun pieces(lines: List<MdLine>): List<Piece> {
        val pieces = ArrayList<Piece>()
        var joinNext = false
        lines.forEachIndexed { n, line ->
            line.spans.forEachIndexed { i, span ->
                var text = span.text
                val lineEnd = i == line.spans.size - 1 && n < lines.size - 1
                val space = if (i == 0) n > 0 && !joinNext else span.spaceBefore
                if (i == 0) joinNext = false
                if (lineEnd) {
                    val next = lines[n + 1].spans.first().text
                    when (val split = split(text, next)) {
                        null -> Unit
                        else -> {
                            text = split
                            joinNext = true
                        }
                    }
                }
                text = text.replace(SOFT_HYPHEN_TEXT, "")
                if (text.isNotEmpty()) pieces += Piece(text, span, space && pieces.isNotEmpty(), i == 0)
            }
        }
        return pieces
    }

    /**
     * [text] ends a line and [next] starts the next one: the text to keep when the two join without a
     * space (a soft hyphen dropped, a split word's hyphen dropped, a compound's hyphen kept), or null
     * when the line simply ends between words.
     */
    @Suppress("CyclomaticComplexMethod")
    private fun split(text: String, next: String): String? {
        if (text.endsWith(SOFT_HYPHEN_TEXT)) return text.dropLast(1)
        // A range broken after its dash ("376–" "386"): one number range, no space.
        if (text.endsWith('–') && next.firstOrNull()?.isDigit() == true) return text
        if (text.length < 2 || text.last() !in HYPHENS) return null
        val before = text[text.length - 2]
        val after = next.firstOrNull() ?: return null
        if (!before.isLetter() || !after.isLetter()) return null
        // "-" "Smith" or a word that is a dash itself: a compound or a name, the hyphen stays.
        if (!before.isLowerCase() || !after.isLowerCase()) return text
        val head = text.dropLast(1).takeLastWhile { it.isLetter() }.lowercase()
        val tail = next.takeWhile { it.isLetter() }.lowercase()
        val compound = when {
            "$head-$tail" in vocabulary -> true
            head + tail in vocabulary -> false
            // Two words of the document on either side ("well-" "known"): a compound split after its hyphen.
            else -> head.length >= 2 && tail.length >= 2 && head in vocabulary && tail in vocabulary
        }
        return if (compound) text else text.dropLast(1)
    }

    private fun styled(group: List<Piece>, table: Boolean, linked: Boolean): String {
        val out = StringBuilder()
        var i = 0
        while (i < group.size) {
            val look = group[i].span
            var j = i + 1
            while (j < group.size && sameLook(group[j].span, look)) j++
            if (i > 0 && group[i].spaceBefore) out.append(' ')
            val text = group.subList(i, j).mapIndexed { k, p -> (if (k > 0 && p.spaceBefore) " " else "") + p.text }
                .joinToString("")
            out.append(run(text, look, table, linked))
            i = j
        }
        return out.toString()
    }

    private fun sameLook(a: MdSpan, b: MdSpan) = a.bold == b.bold && a.italic == b.italic && a.mono == b.mono

    private fun run(text: String, look: MdSpan, table: Boolean, linked: Boolean): String {
        val body = if (look.mono) codeSpan(text, table) else escapeText(text, table, linked)
        val mark = when {
            look.bold && look.italic -> "***"
            look.bold -> "**"
            look.italic -> "*"
            else -> ""
        }
        if (mark.isEmpty() || text.isBlank()) return body
        // Punctuation at the edge of emphasis next to a letter would stop "*" from opening or closing.
        return mark + body + mark
    }

    private fun codeSpan(text: String, table: Boolean): String {
        val longest = Regex("`+").findAll(text).maxOfOrNull { it.value.length } ?: 0
        val fence = "`".repeat(longest + 1)
        val pad = text.startsWith('`') || text.endsWith('`') || (text.startsWith(' ') && text.endsWith(' '))
        val body = if (table) text.replace("|", "\\|") else text
        return if (pad) "$fence $body $fence" else "$fence$body$fence"
    }

    /** [text] with what Markdown would read as syntax escaped; bare web addresses become autolinks. */
    private fun escapeText(text: String, table: Boolean, linked: Boolean): String {
        if (linked) return escape(text, table, inLink = true)
        val out = StringBuilder()
        var last = 0
        for (match in URL.findAll(text)) {
            val url = match.value.trimEnd('.', ',', ';', ':', ')', '!', '?', '\'', '"')
            if (url.length < MIN_URL) continue
            out.append(escape(text.substring(last, match.range.first), table, inLink = false))
            out.append('<').append(url).append('>')
            last = match.range.first + url.length
        }
        out.append(escape(text.substring(last), table, inLink = false))
        return out.toString()
    }

    @Suppress("CyclomaticComplexMethod")
    private fun escape(text: String, table: Boolean, inLink: Boolean): String {
        val out = StringBuilder(text.length + 8)
        for ((i, c) in text.withIndex()) {
            val prev = text.getOrNull(i - 1)
            val next = text.getOrNull(i + 1)
            val escaped = when (c) {
                '\\', '*', '`', '~' -> true
                '_' -> prev?.isLetterOrDigit() != true || next?.isLetterOrDigit() != true
                '[' -> inLink
                ']' -> inLink || next == '(' || next == '[' || next == ':'
                '<' -> next != null && (next.isLetter() || next == '/' || next == '!' || next == '?')
                '&' -> next == '#' || next != null && next.isLetter() && ENTITY.matchesAt(text, i)
                '|' -> table
                else -> false
            }
            if (escaped) out.append('\\')
            out.append(c)
        }
        return out.toString()
    }

    /** A paragraph must not start the way a heading, list, quote, rule or fence does. */
    private fun escapeStart(text: String): String {
        val start = LINE_START.find(text) ?: return text
        val at = start.range.last
        return text.substring(0, at) + "\\" + text.substring(at)
    }

    private fun destination(link: PdfiumLink): String? {
        val uri = link.uri?.takeIf { it.isNotBlank() }?.let(::canonical) ?: return target(link)
        return if (uri.any { it in NEEDS_BRACKETS }) {
            "<" + uri.replace("<", "%3C").replace(">", "%3E") + ">"
        } else {
            uri
        }
    }

    companion object {
        private fun autolinkable(uri: String): Boolean =
            SCHEME.containsMatchIn(uri) && uri.none { it.isWhitespace() || it == '<' || it == '>' }

        /** "https://host/" as "https://host": browsers add the slash to a bare host, and both are one address. */
        fun canonical(uri: String): String = if (BARE_HOST.matches(uri)) uri.dropLast(1) else uri

        private val BARE_HOST = Regex("""^[A-Za-z][A-Za-z0-9+.-]*://[^/?#]+/$""")

        fun escapeHtml(text: String): String =
            text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

        private const val SOFT_HYPHEN_TEXT = "­"
        private const val MIN_URL = 10
        private const val NEEDS_BRACKETS = " ()<>"
        private val HYPHENS = setOf('-', '‐')
        private val URL = Regex("""(?:https?|ftp)://[^\s<>"]+""")
        private val SCHEME = Regex("""^(?:https?|ftp|mailto):""", RegexOption.IGNORE_CASE)
        private val ENTITY = Regex("""&(?:[A-Za-z][A-Za-z0-9]{1,31});""")

        // The last character of each match is the one to escape: "#" of a heading, ">" of a quote, a
        // list's "-" "+" or the "." ")" after its number, a rule or setext "=", a fence's first mark.
        private val LINE_START = Regex(
            """^(?:#{1,6}(?=\s|$)|>|[-+](?=\s|$)|\d{1,9}[.)](?=\s|$)|=+(?=\s*$)|-(?=-*\s*$))"""
        )

        /** The words of [lines] that sit whole inside a line (not split at its end), lowercased. */
        fun words(lines: List<MdLine>, into: MutableSet<String>) {
            for (line in lines) {
                val text = line.text
                val parts = text.split(' ')
                parts.forEachIndexed { i, word ->
                    if (i == parts.size - 1 && word.endsWith('-')) return@forEachIndexed
                    val clean = word.trim { !it.isLetterOrDigit() && it != '-' }
                    if (clean.isNotEmpty()) into += clean.lowercase()
                }
            }
        }
    }
}
