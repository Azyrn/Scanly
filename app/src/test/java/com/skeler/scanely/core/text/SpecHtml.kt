package com.skeler.scanely.core.text

/** Writes the syntax tree as the HTML the CommonMark and GitHub specs print beside their examples. */
internal class SpecHtml(private val document: MdDocument) {

    fun render(): String = document.root.children.joinToString("\n", transform = ::block) + "\n"

    private fun block(node: MdNode): String = when (node.kind) {
        MdKind.PARAGRAPH -> "<p>${inline(node.text)}</p>"
        MdKind.HEADING -> "<h${node.level}>${inline(node.text)}</h${node.level}>"
        MdKind.CODE -> "<pre><code>${escape(codeOf(node))}</code></pre>"
        MdKind.HTML -> node.text.toString().removeSuffix("\n")
        MdKind.RULE -> "<hr />"
        MdKind.QUOTE -> "<blockquote>\n${children(node)}\n</blockquote>"
        MdKind.LIST -> list(node)
        MdKind.ITEM -> "<li>${children(node)}</li>"
        MdKind.TABLE -> table(node)
        MdKind.EQUATION -> "<math>${escape(node.text)}</math>"
        MdKind.DOCUMENT -> children(node)
    }

    private fun children(node: MdNode) = node.children.joinToString("\n", transform = ::block)

    private fun list(node: MdNode): String {
        val number = node.marker?.number ?: return "<ul>\n${children(node)}\n</ul>"
        return "<ol${if (number == 1) "" else " start=\"$number\""}>\n${children(node)}\n</ol>"
    }

    private fun codeOf(node: MdNode): String {
        val block = MarkdownFlattener(MdDocument(MdNode(MdKind.DOCUMENT).apply { append(node) }, emptyMap())).blocks()
        val code = (block.single() as MdBlock.Code).text
        val empty = node.fence != null && node.text.toString() == "\n"
        return if (empty) "" else code + "\n"
    }

    private fun table(node: MdNode): String {
        val table = node.table!!
        fun row(cells: List<String>, tag: String) = cells.withIndex().joinToString("\n", "<tr>\n", "\n</tr>") { (i, cell) ->
            val align = table.aligns.getOrNull(i)?.takeIf { it != MdAlign.NONE }
            "<$tag${align?.let { " align=\"${it.name.lowercase()}\"" }.orEmpty()}>${inline(cell)}</$tag>"
        }
        val width = table.rows.maxOf { it.size }
        val rows = table.rows.map { it + List(width - it.size) { "" } }
        val body = rows.drop(1).joinToString("\n") { row(it, "td") }
        return "<table>\n<thead>\n${row(rows.first(), "th")}\n</thead>\n" +
            (if (rows.size > 1) "<tbody>\n$body\n</tbody>\n" else "") + "</table>"
    }

    private fun inline(text: CharSequence): String {
        val out = StringBuilder()
        val outer = ArrayDeque<StringBuilder>()
        val images = ArrayDeque<MdToken.ImageOpen>()
        var plain = 0
        var links = 0
        var target = out
        fun tag(html: String) {
            if (plain == 0) target.append(html)
        }
        MarkdownInlineParser(text.toString(), document.references).parse().forEach { token ->
            when (token) {
                is MdToken.Text -> target.append(mails(token.text, plain > 0 || links > 0))
                is MdToken.Code -> {
                    tag("<code>")
                    target.append(escape(token.text))
                    tag("</code>")
                }
                is MdToken.Math -> target.append("$").append(escape(token.latex)).append("$")
                is MdToken.Html -> tag(token.tag)
                is MdToken.Footnote -> target.append("[^${token.label}]")
                is MdToken.LineBreak -> target.append(if (token.hard && plain == 0) "<br />\n" else "\n")
                is MdToken.Open -> tag("<${TAGS[token.style]}>")
                is MdToken.Close -> tag("</${TAGS[token.style]}>")
                is MdToken.LinkOpen -> {
                    links++
                    tag("<a href=\"${url(token.url)}\"${title(token.title)}>")
                }
                MdToken.LinkClose -> {
                    links--
                    tag("</a>")
                }
                is MdToken.ImageOpen -> {
                    images.addLast(token)
                    outer.addLast(target)
                    target = StringBuilder()
                    plain++
                }
                MdToken.ImageClose -> {
                    val image = images.removeLast()
                    val alt = target
                    target = outer.removeLast()
                    plain--
                    target.append(
                        if (plain > 0) alt else "<img src=\"${url(image.url)}\" alt=\"$alt\"${title(image.title)} />"
                    )
                }
            }
        }
        return out.toString()
    }

    private fun mails(text: String, plain: Boolean): String {
        if (plain) return escape(text)
        var from = 0
        val out = StringBuilder()
        text.indices.filter { text[it] == '@' }.forEach { at ->
            val mail = MarkdownAutolink.mail(text, at, from) ?: return@forEach
            val address = escape(text.substring(mail))
            out.append(escape(text.substring(from, mail.first))).append("<a href=\"mailto:$address\">$address</a>")
            from = mail.last + 1
        }
        return out.append(escape(text.substring(from))).toString()
    }

    private fun title(title: String) = if (title.isEmpty()) "" else " title=\"${escape(title)}\""

    private fun escape(text: CharSequence) = text.toString()
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** As the reference renderer writes an address: what a URL cannot hold as %XX, and no `%XX` twice. */
    private fun url(url: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < url.length) {
            val code = url.codePointAt(i)
            val char = String(Character.toChars(code))
            val encoded = url[i] == '%' && ENCODED.matchesAt(url, i)
            val plain = char.length == 1 && (char[0].isAsciiLetterOrDigit() || char[0] in ";/?:@&=+$,-_.!~*'()#")
            if (encoded || plain) {
                out.append(char)
            } else {
                char.toByteArray().forEach { out.append("%%%02X".format(it)) }
            }
            i += char.length
        }
        return escape(out)
    }

    private companion object {
        val ENCODED = Regex("%[0-9a-fA-F]{2}")
        val TAGS = mapOf(
            MdStyle.BOLD to "strong", MdStyle.ITALIC to "em", MdStyle.STRIKE to "del", MdStyle.HIGHLIGHT to "mark"
        )
    }
}
