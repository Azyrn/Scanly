package com.skeler.scanely.core.text

/** Characters that may begin something other than text; `h`, `f` and `w` begin a web address. */
private const val SPECIAL = "\n\\`*_~=[]!<&\$hfwHF"

/**
 * One pass over a block's inline Markdown by the algorithm of the CommonMark spec, with GitHub's
 * strikethrough and bare addresses, `==highlight==`, `$math$` and `[^1]` added. Never fails: what
 * is not Markdown is text.
 */
internal class MarkdownInlineParser(
    source: String,
    private val references: Map<String, MdReference> = emptyMap()
) {
    private val source = source.trim(' ', '\t', '\n')
    private val emphasis = MarkdownEmphasis()
    private val out = MarkdownInlineOutput(this.source)
    private val brackets = MarkdownBrackets(this.source, references, emphasis, out)
    private val ticks = MarkdownTicks(this.source)
    private val i: Int get() = out.at

    fun parse(): List<MdToken> {
        while (i < source.length) step()
        emphasis.process(null)
        return out.slots.tokens()
    }

    /** The source with every `[text][label]` written as `[text](address)`, so that it stands on its own. */
    fun withAddresses(): String {
        if (references.isEmpty() || '[' !in source) return source
        parse()
        val text = StringBuilder(source)
        brackets.resolved.sortedByDescending { it.first.first }.forEach { (range, url) ->
            val address = url.replace("\\", "\\\\").replace("<", "\\<").replace(">", "\\>")
            text.replace(range.first, range.last + 1, "(<$address>)")
        }
        return text.toString()
    }

    private fun step() {
        val c = source[i]
        when {
            c == '\n' -> newline()
            c == '\\' -> backslash()
            c == '`' -> code()
            c in "*_~=" -> run(c)
            c in "[]!" -> bracket(c)
            c == '<' -> angle()
            c in "&$" -> sign(c)
            else -> text()
        }
    }

    private fun sign(c: Char) {
        val entity = MarkdownEntities.at(source, i)
        when {
            entity != null -> out.add(MdToken.Text(entity.first), entity.second)
            c == '&' -> out.literal()
            source.startsWith(MATH_FENCE, i) -> math(MATH_FENCE, MATH_FENCE)
            else -> math("$", "$")
        }
    }

    private fun text() {
        val web = if (!brackets.isInside) MarkdownAutolink.webEnd(source, i) else -1
        if (web > 0) {
            val address = MarkdownLinks.unescape(source.substring(i, web))
            out.link(address, if (address.startsWith("www.")) "http://$address" else address, web)
            return
        }
        var end = i + 1
        while (end < source.length && source[end] !in SPECIAL) end++
        // Spaces before a line end are its break, not text.
        val stop = if (source.getOrNull(end) == '\n') endOfText(end) else end
        out.add(MdToken.Text(source.substring(i, stop)), end)
    }

    private fun endOfText(lineEnd: Int): Int {
        var end = lineEnd
        while (end > i && source[end - 1] == ' ') end--
        return end
    }

    private fun newline() {
        val hard = source.startsWith("  ", i - 2)
        var end = i + 1
        while (source.getOrNull(end)?.isSpaceOrTab() == true) end++
        out.add(MdToken.LineBreak(hard), end)
    }

    private fun backslash() {
        val next = source.getOrNull(i + 1)
        when {
            next == '\n' -> {
                var end = i + 2
                while (source.getOrNull(end)?.isSpaceOrTab() == true) end++
                out.add(MdToken.LineBreak(hard = true), end)
            }
            next == '(' && math("\\(", "\\)") -> Unit
            next?.isMarkdownPunctuation() == true -> out.add(MdToken.Text(next.toString()), i + 2)
            else -> out.literal()
        }
    }

    private fun code() {
        val length = ticks.runLength('`', i)
        val end = ticks.end(i + length, length)
        if (end < 0) {
            out.literal(length)
            return
        }
        val inside = source.substring(i + length, end).replace('\n', ' ')
        val padded = inside.isNotBlank() && inside.startsWith(' ') && inside.endsWith(' ')
        out.add(MdToken.Code(if (padded) inside.substring(1, inside.length - 1) else inside), end + length)
    }

    private fun run(char: Char) {
        val length = ticks.runLength(char, i)
        if (char in "~=" && length != 2) {
            out.literal(length)
            return
        }
        val side = MarkdownFlanking(source, i, i + length)
        val slot = MdSlot.Run(char, length)
        val canOpen = if (char == '_') side.opensWord else side.left
        val canClose = if (char == '_') side.closesWord else side.right
        if (canOpen || canClose) emphasis.push(slot, canOpen, canClose)
        out.add(slot, i + length)
    }

    /** Math between [open] and [close] on one line; false, or the literal mark, when there is none. */
    private fun math(open: String, close: String): Boolean {
        val start = i + open.length
        val end = MarkdownMath.end(source, start, close)
        val before = source.getOrNull(i - 1)
        val inside = if (end > start) source.substring(start, end) else ""
        val money = open == "$" && before?.isLetterOrDigit() == true && !MathText.isSurelyMath(inside)
        if (!money && MathText.looksLikeMath(inside)) {
            out.add(MdToken.Math(inside), end + close.length)
            return true
        }
        if (open.startsWith("$")) out.literal(open.length)
        return false
    }

    private fun angle() {
        val end = source.indexOf('>', i)
        val inside = if (end < 0) "" else source.substring(i + 1, end)
        val tagEnd = if (end < 0) -1 else htmlTagEnd(source, i)
        when {
            isAddress(inside) -> out.link(inside, inside, end + 1)
            isMail(inside) -> out.link(inside, "mailto:$inside", end + 1)
            tagEnd > 0 -> out.add(MdToken.Html(source.substring(i, tagEnd)), tagEnd)
            else -> out.literal()
        }
    }

    private fun bracket(c: Char) {
        val image = c == '!' && source.getOrNull(i + 1) == '['
        val footnote = if (c == '[') MarkdownLinks.footnoteLabel(source, i) else null
        when {
            footnote != null -> out.add(MdToken.Footnote(footnote), i + footnote.length + FOOTNOTE_MARKS)
            c == '[' || image -> brackets.open(image)
            c == ']' -> brackets.close()
            else -> out.literal()
        }
    }
}
