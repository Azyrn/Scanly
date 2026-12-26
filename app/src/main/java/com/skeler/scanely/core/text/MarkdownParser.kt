package com.skeler.scanely.core.text

/** Markdown as the app reads it everywhere: CommonMark and GitHub's tables, tasks, strikethrough and addresses. */
object MarkdownParser {

    /** Longer than this above a fenced answer is content, not the model clearing its throat. */
    private const val MAX_LEAD_IN = 200

    /** Whether [text] says anything in Markdown that its own characters do not show already. */
    fun looksLikeMarkdown(text: String): Boolean =
        parse(text).any { it !is MdBlock.Paragraph || saysMore(it.text) }

    private fun saysMore(text: String): Boolean = plain(text) != text || parseInline(text).any(::isStyled)

    // An address is a link in any text, so one alone does not make it Markdown.
    private fun isStyled(span: MdSpan): Boolean {
        val named = span.link != null && !span.link.endsWith(span.text)
        return named || span.copy(link = null) != MdSpan(span.text)
    }

    /**
     * A translated document the model answered with inside a ``` fence, plus whatever lead-in it
     * wrote above it ("Here is the translation:"). Left alone when [source] was itself one fenced
     * block, since then the fence is the document and not a wrapper around it.
     */
    fun unwrapAddedFence(source: String, translated: String): String {
        val trimmed = translated.trim()
        if (source.trim().startsWith("```")) return trimmed

        val lines = trimmed.lines()
        val fences = lines.indices.filter { lines[it].trimStart().startsWith("```") }
        if (fences.size != 2 || fences.last() != lines.lastIndex) return trimmed

        val (open, close) = fences
        val lead = lines.take(open).joinToString("\n").trim()
        if (lead.length > MAX_LEAD_IN) return trimmed

        return lines.subList(open + 1, close).joinToString("\n").trim()
    }

    fun parse(source: String): List<MdBlock> {
        val header = frontMatter(source) ?: return parseBody(source)
        return listOf(MdBlock.Code(header.text, "yaml")) + parseBody(source.substring(header.end))
    }

    /** Reading view: same content, Markdown syntax taken back out, tables aligned with spaces. */
    fun toPlainText(source: String): String = buildString {
        parse(source).forEach { block -> append(plainBlock(block)) }
    }.trim()

    /** [block] and the blank line that sets it apart; list items follow each other without one. */
    private fun plainBlock(block: MdBlock): String = when (block) {
        is MdBlock.Bullet -> plainBullet(block) + "\n"
        is MdBlock.Numbered -> " ".repeat(block.indent) + block.marker + " " + plain(block.text) + "\n"
        is MdBlock.Table -> alignTable(block) + "\n"
        is MdBlock.Quoted -> plainBlock(block.block)
        is MdBlock.InItem -> plainBlock(block.block).prependIndent(" ".repeat(block.indent + LIST_STEP))
        MdBlock.Divider -> "\n"
        else -> plainBlockText(block) + "\n\n"
    }

    fun parseInline(source: String): List<MdSpan> = if (isPlain(source)) {
        source.trim(' ', '\t').let { if (it.isEmpty()) emptyList() else listOf(MdSpan(it)) }
    } else {
        parseMarks(source)
    }

    /** The text of a line with its inline Markdown markers taken out. */
    fun plain(text: String): String = parseInline(text).joinToString("") { it.text }
}

private fun parseBody(source: String): List<MdBlock> = MarkdownFlattener(MarkdownBlockParser(source).parse()).blocks()

/** Every character that can begin inline Markdown; the slash is an address's. */
private const val MARKS = "\n\\`*_~=[]!<&\$@/"

/** Most lines and nearly every table cell of a scan: nothing in them to parse. */
private fun isPlain(source: String): Boolean = source.none { it in MARKS } && "www." !in source

internal fun parseMarks(source: String): List<MdSpan> = MarkdownSpans(MarkdownInlineParser(source).parse()).build()

private fun plainBullet(block: MdBlock.Bullet): String {
    val box = when (block.checked) {
        true -> "☑ "
        false -> "☐ "
        null -> ""
    }
    return " ".repeat(block.indent) + "• " + box + MarkdownParser.plain(block.text)
}

/** The text of a block that stands as its own paragraph in the reading view. */
private fun plainBlockText(block: MdBlock): String = when (block) {
    is MdBlock.Heading -> MarkdownParser.plain(block.text)
    is MdBlock.Paragraph -> MarkdownParser.plain(block.text)
    is MdBlock.Quote -> MarkdownParser.plain(block.text)
    is MdBlock.Code -> block.text
    is MdBlock.Equation -> MathText.prettify(block.latex)
    is MdBlock.Image -> block.label
    else -> ""
}

private fun alignTable(table: MdBlock.Table): String {
    val rows = listOf(table.header) + table.rows
    val widths = table.header.indices.map { column ->
        rows.maxOf { cellText(it, column).length }
    }
    return rows.joinToString("\n") { row ->
        table.header.indices.joinToString("   ") { column ->
            cellText(row, column).padEnd(widths[column])
        }.trimEnd()
    } + "\n"
}

/** Kept on one line: a cell's own line break would tear the row apart. */
private fun cellText(row: List<String>, column: Int): String =
    MarkdownParser.plain(row.getOrElse(column) { "" }).replace('\n', ' ')
