package com.skeler.scanely.core.text

import com.skeler.scanely.core.text.math.MathEquation

private enum class SpanStyle { BOLD, ITALIC, STRIKE, HIGHLIGHT, UNDERLINE, SUPERSCRIPT, SUBSCRIPT, CODE }

private val STYLE_TAGS = mapOf(
    "b" to SpanStyle.BOLD, "strong" to SpanStyle.BOLD,
    "i" to SpanStyle.ITALIC, "em" to SpanStyle.ITALIC, "cite" to SpanStyle.ITALIC, "var" to SpanStyle.ITALIC,
    "s" to SpanStyle.STRIKE, "del" to SpanStyle.STRIKE, "strike" to SpanStyle.STRIKE,
    "u" to SpanStyle.UNDERLINE, "ins" to SpanStyle.UNDERLINE,
    "mark" to SpanStyle.HIGHLIGHT, "sup" to SpanStyle.SUPERSCRIPT, "sub" to SpanStyle.SUBSCRIPT,
    "code" to SpanStyle.CODE, "kbd" to SpanStyle.CODE, "samp" to SpanStyle.CODE, "tt" to SpanStyle.CODE
)

private fun MdStyle.span() = when (this) {
    MdStyle.BOLD -> SpanStyle.BOLD
    MdStyle.ITALIC -> SpanStyle.ITALIC
    MdStyle.STRIKE -> SpanStyle.STRIKE
    MdStyle.HIGHLIGHT -> SpanStyle.HIGHLIGHT
}

/** Turns inline tokens into styled runs of text, reading the HTML that Markdown writers use for the rest. */
internal class MarkdownSpans(private val tokens: List<MdToken>) {
    private val spans = mutableListOf<MdSpan>()
    private val on = IntArray(SpanStyle.entries.size)
    private val links = ArrayDeque<String?>()
    private val pairedTags = pairedTags()

    /** The text of the picture being read, whose own styles do not matter. */
    private var alt: StringBuilder? = null
    private var address = ""
    private var pictures = 0

    fun build(): List<MdSpan> {
        tokens.forEachIndexed { index, token -> add(index, token) }
        return spans
    }

    private fun add(index: Int, token: MdToken) {
        when (token) {
            is MdToken.Text -> text(token.text)
            is MdToken.Code -> put(token.text, SpanStyle.CODE)
            is MdToken.Math -> math(token.latex)
            is MdToken.Footnote -> put(token.label, SpanStyle.SUPERSCRIPT)
            is MdToken.LineBreak -> put("\n")
            is MdToken.Html -> tag(token.tag, index in pairedTags)
            else -> mark(token)
        }
    }

    private fun mark(token: MdToken) {
        when (token) {
            is MdToken.Open -> on[token.style.span().ordinal]++
            is MdToken.Close -> on[token.style.span().ordinal]--
            is MdToken.LinkOpen -> links.addLast(token.url)
            is MdToken.ImageOpen -> if (pictures++ == 0) {
                alt = StringBuilder()
                address = token.url
            }
            MdToken.ImageClose -> if (--pictures == 0) {
                val image = MdBlock.Image(alt.toString().trim(), address)
                alt = null
                put(image)
            }
            else -> links.removeLastOrNull()
        }
    }

    private fun put(image: MdBlock.Image) = put(image.label, image = image)

    private fun put(text: String, extra: SpanStyle? = null, image: MdBlock.Image? = null) {
        alt?.let {
            it.append(text)
            return
        }
        fun has(style: SpanStyle) = on[style.ordinal] > 0 || extra == style
        val span = MdSpan(
            text = text,
            bold = has(SpanStyle.BOLD),
            italic = has(SpanStyle.ITALIC),
            strike = has(SpanStyle.STRIKE),
            underline = has(SpanStyle.UNDERLINE),
            code = has(SpanStyle.CODE),
            link = links.lastOrNull { it != null },
            highlight = has(SpanStyle.HIGHLIGHT),
            superscript = has(SpanStyle.SUPERSCRIPT),
            subscript = has(SpanStyle.SUBSCRIPT),
            image = image
        )
        val last = spans.lastOrNull()
        val isOneText = last?.copy(text = text) == span && last.math == null && image == null
        when {
            text.isEmpty() -> Unit
            isOneText -> spans[spans.lastIndex] = span.copy(text = last.text + text)
            else -> spans += span
        }
    }

    /** Text, with the mail addresses in it linked. */
    private fun text(text: String) {
        var from = 0
        var at = if (links.isEmpty() && alt == null) text.indexOf('@') else -1
        while (at >= 0) {
            val mail = MarkdownAutolink.mail(text, at, from)
            if (mail != null) {
                put(text.substring(from, mail.first))
                val address = text.substring(mail)
                links.addLast("mailto:$address")
                put(address)
                links.removeLast()
                from = mail.last + 1
            }
            at = text.indexOf('@', maxOf(at + 1, from))
        }
        put(text.substring(from))
    }

    private fun math(latex: String) {
        val equation = MathEquation.read(latex)
        val pretty = equation.text
        val from = spans.size
        put(pretty, SpanStyle.ITALIC.takeIf { pretty.any(Char::isLetter) })
        if (equation.needsDrawing && spans.size > from) spans[from] = spans[from].copy(math = equation)
    }

    private fun tag(tag: String, paired: Boolean) {
        val name = tagName(tag)
        val style = STYLE_TAGS[name]
        when {
            name == "br" -> put("\n")
            name == "img" -> put(pictureOf(tag))
            paired -> pairedTag(tag, style)
            // A tag that opens nothing was written as text: "a <u> b", "<name>".
            style != null || (name.isNotEmpty() && !isHtmlName(name)) -> put(tag)
        }
    }

    private fun pairedTag(tag: String, style: SpanStyle?) {
        val opens = !tag.startsWith("</")
        when {
            style != null -> on[style.ordinal] += if (opens) 1 else -1
            !isHtmlName(tagName(tag)) -> put(tag)
            tagName(tag) != "a" -> Unit
            opens -> links.addLast(tagAttribute(tag, "href"))
            else -> links.removeLastOrNull()
        }
    }

    /** The places of the tags that have their other half. */
    private fun pairedTags(): Set<Int> {
        val paired = HashSet<Int>()
        val open = HashMap<String, ArrayDeque<Int>>()
        tokens.forEachIndexed { index, token ->
            val tag = (token as? MdToken.Html)?.tag ?: return@forEachIndexed
            val name = tagName(tag)
            when {
                name.isEmpty() || tag.endsWith("/>") -> Unit
                !tag.startsWith("</") -> open.getOrPut(name) { ArrayDeque() }.addLast(index)
                else -> open[name]?.removeLastOrNull()?.let {
                    paired += it
                    paired += index
                }
            }
        }
        return paired
    }
}
