package com.skeler.scanely.core.text

private val HIDDEN_TAGS = setOf("script", "style", "title", "template")
private const val MAX_SPAN = 100

/** Reads a block of raw HTML in a Markdown document (a table with merged cells, a centred title) as blocks. */
internal class MarkdownHtmlBlocks(private val html: String) {
    private val blocks = mutableListOf<MdBlock>()

    /** Inline Markdown gathered for the block or cell being read. */
    private val text = StringBuilder()
    private val lists = HtmlLists()
    private var table: TableState? = null
    private var heading = 0
    private var quotes = 0
    private var item: MdBlock? = null

    fun read(): List<MdBlock> {
        var i = 0
        while (i < html.length) {
            val tagEnd = if (html[i] == '<') htmlTagEnd(html, i) else -1
            i = when {
                tagEnd > 0 -> tag(html.substring(i, tagEnd), tagEnd)
                else -> {
                    val next = html.indexOf('<', i + 1).let { if (it < 0) html.length else it }
                    literal(html.substring(i, next))
                    next
                }
            }
        }
        endTable()
        flush()
        return blocks
    }

    private fun literal(raw: String) {
        val words = MarkdownEntities.decode(raw.replace(SPACES, " "))
        val startsLine = text.isBlank() || text.endsWith("\n")
        text.append(Markdown.escape(if (startsLine) words.trimStart(' ') else words))
    }

    /** Handles [tag] and returns where to read on from. */
    private fun tag(tag: String, end: Int): Int {
        val name = tagName(tag)
        val opens = !tag.startsWith("</")
        if (opens && name in HIDDEN_TAGS) return after(html, "</$name", end)
        if (opens && name == "pre") return preformatted(end)
        if (name.isNotEmpty() && !tableTag(name, tag, opens) && !blockTag(name, tag, opens)) otherTag(name, tag)
        return end
    }

    private fun otherTag(name: String, tag: String) {
        when {
            !isHtmlName(name) -> literal(tag)
            htmlBlockType(tag) != HTML_ENDS_AT_BLANK -> text.append(tag)
            else -> flush()
        }
    }

    private fun preformatted(from: Int): Int {
        flush()
        val end = after(html, "</pre", from)
        val inside = html.substring(from, end)
        val language = LANGUAGE.find(inside.trimStart())?.groupValues?.get(1).orEmpty()
        blocks += MdBlock.Code(MarkdownEntities.decode(inside.replace(TAG, "")).trim('\n'), language.lowercase())
        return end
    }

    private fun blockTag(name: String, tag: String, opens: Boolean): Boolean {
        when (name) {
            "br" -> text.append('\n')
            "hr" -> put(MdBlock.Divider)
            // In its line, as in a row of badges; one by itself becomes a block when the line ends.
            "img" -> text.append(tag)
            "blockquote", "ul", "ol", "li", in HEADINGS -> {
                flush()
                container(name, tag, opens)
            }
            else -> return false
        }
        return true
    }

    private fun container(name: String, tag: String, opens: Boolean) {
        when (name) {
            "blockquote" -> quotes += if (opens) 1 else -1
            "li" -> item = if (opens) lists.item() else null
            in HEADINGS -> heading = if (opens) name[1].digitToInt() else 0
            else -> if (opens) lists.open(name == "ol", tag) else lists.close()
        }
    }

    private fun tableTag(name: String, tag: String, opens: Boolean): Boolean {
        when (name) {
            "table" -> {
                endTable()
                flush()
                if (opens) table = TableState()
            }
            "tr" -> endCell { if (opens) it.startRow() }
            "td", "th" -> endCell { if (opens) it.startCell(tag) }
            "thead", "tbody", "tfoot", "colgroup", "col" -> Unit
            else -> return false
        }
        return true
    }

    private fun endCell(then: (TableState) -> Unit) {
        val state = table ?: return
        if (state.endCell(text.toString().trim())) text.clear()
        then(state)
    }

    private fun endTable() {
        endCell { }
        table?.block()?.let { blocks += it }
        table = null
    }

    /** Ends the block being read. In a table there is none: its text belongs to a cell. */
    private fun flush() {
        if (table != null) {
            if (text.isNotBlank() && !text.endsWith("\n")) text.append('\n')
            return
        }
        val content = text.toString().trim()
        text.clear()
        if (content.isEmpty()) return
        val mark = item
        item = null
        put(blockOf(mark, content))
    }

    private fun blockOf(mark: MdBlock?, content: String): MdBlock = when {
        heading > 0 -> MdBlock.Heading(heading, content)
        mark is MdBlock.Bullet -> mark.copy(text = content)
        mark is MdBlock.Numbered -> mark.copy(text = content)
        isPicture(content) -> pictureOf(content)
        else -> MdBlock.Paragraph(content.lines())
    }

    private fun put(block: MdBlock) {
        if (text.isNotBlank()) flush()
        blocks += when {
            quotes <= 0 -> block
            block is MdBlock.Paragraph -> MdBlock.Quote(block.lines)
            else -> MdBlock.Quoted(block)
        }
    }

    /** The grid being read. A merged cell keeps its text once and leaves the places it covers empty. */
    private class TableState {
        private val rows = mutableListOf<MutableList<String>>()
        private val covered = HashMap<Int, Int>()
        private var columns = 0
        private var rowSpan = 0

        fun startRow() {
            rows += mutableListOf<String>()
        }

        fun startCell(tag: String) {
            if (rows.isEmpty()) startRow()
            columns = tagAttribute(tag, "colspan")?.toIntOrNull()?.coerceIn(1, MAX_SPAN) ?: 1
            rowSpan = tagAttribute(tag, "rowspan")?.toIntOrNull()?.coerceIn(1, MAX_SPAN) ?: 1
        }

        /** False when no cell was open. */
        fun endCell(text: String): Boolean {
            if (columns == 0) return false
            val row = rows.last()
            while ((covered[row.size] ?: 0) > 0) {
                covered[row.size] = (covered[row.size] ?: 0) - 1
                row += ""
            }
            repeat(columns) { index ->
                if (rowSpan > 1) covered[row.size] = rowSpan - 1
                row += if (index == 0) text else ""
            }
            columns = 0
            return true
        }

        fun block(): MdBlock? {
            val filled = rows.filter { it.isNotEmpty() }
            val width = filled.maxOfOrNull { it.size } ?: return null
            val grid = filled.map { row -> row + List(width - row.size) { "" } }
            return MdBlock.Table(grid.first(), grid.drop(1))
        }
    }

    private companion object {
        val SPACES = Regex("[ \\t\\n]+")
        val TAG = Regex("</?[a-zA-Z][^>]*>")
        val LANGUAGE = Regex("^<code[^>]*\\blang(?:uage)?-([\\w+#-]+)")
    }
}

private fun isPicture(content: String): Boolean =
    content.startsWith("<img", ignoreCase = true) && htmlTagEnd(content, 0) == content.length

private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")

/** The end of the tag [closing] begins, from [from] on; the end of [html] when it never comes. */
private fun after(html: String, closing: String, from: Int): Int {
    val at = html.indexOf(closing, from, ignoreCase = true)
    return if (at < 0) html.length else htmlTagEnd(html, at).takeIf { it > 0 } ?: html.length
}

/** The lists being read, outermost first, each with the number of its next item. */
private class HtmlLists {
    private class Level(val ordered: Boolean, var number: Int)

    private val levels = ArrayDeque<Level>()

    fun open(ordered: Boolean, tag: String) =
        levels.addLast(Level(ordered, tagAttribute(tag, "start")?.toIntOrNull() ?: 1))

    fun close() {
        levels.removeLastOrNull()
    }

    fun item(): MdBlock {
        val indent = (levels.size - 1).coerceAtLeast(0) * LIST_STEP
        val list = levels.lastOrNull()?.takeIf { it.ordered } ?: return MdBlock.Bullet("", indent, null)
        return MdBlock.Numbered("${list.number++}.", "", indent)
    }
}
