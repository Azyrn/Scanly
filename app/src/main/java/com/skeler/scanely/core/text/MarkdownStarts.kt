package com.skeler.scanely.core.text

private const val MAX_HEADING = 6
private const val MIN_FENCE = 3

private val STARTS: List<MarkdownBlockParser.(MdNode) -> MdStart> = listOf(
    { table(it) },
    { quote() },
    { heading() },
    { fence() },
    { equation() },
    { html(it) },
    { underlinedHeading(it) },
    { rule() },
    { footnote() },
    { listItem(it) },
    { indentedCode() }
)

/** Opens the block the current line starts inside [container], if it starts one. */
internal fun MarkdownBlockParser.startBlock(container: MdNode): MdStart {
    if (line.isBlank) return MdStart.NONE
    STARTS.forEach { start ->
        val result = start(container)
        if (result != MdStart.NONE) return result
    }
    return MdStart.NONE
}

private fun MarkdownBlockParser.quote(): MdStart {
    if (line.first != '>' || !canNest() || !takeQuoteMark()) return MdStart.NONE
    open(MdKind.QUOTE)
    return MdStart.CONTAINER
}

private fun MarkdownBlockParser.heading(): MdStart {
    if (line.isIndented || line.first != '#') return MdStart.NONE
    val rest = line.rest
    val level = rest.indexOfFirst { it != '#' }.let { if (it < 0) rest.length else it }
    if (level > MAX_HEADING || rest.getOrNull(level)?.isSpaceOrTab() == false) return MdStart.NONE
    val node = open(MdKind.HEADING)
    node.level = level
    node.text.append(withoutClosingMarks(rest.substring(level)))
    line.skipToEnd()
    return MdStart.LEAF
}

/** `## Title ##` -> `Title`; the marks at the end count only after a space. */
private fun withoutClosingMarks(text: String): String {
    val trimmed = text.trim(' ', '\t')
    val marks = trimmed.length - trimmed.trimEnd('#').length
    if (marks == 0) return trimmed
    val before = trimmed.dropLast(marks)
    return if (before.isEmpty() || before.last().isSpaceOrTab()) before.trimEnd(' ', '\t') else trimmed
}

private fun MarkdownBlockParser.fence(): MdStart {
    val char = line.first
    if (line.isIndented || (char != '`' && char != '~')) return MdStart.NONE
    val rest = line.rest
    val length = rest.length - rest.trimStart(char).length
    if (length < MIN_FENCE || (char == '`' && '`' in rest.substring(length))) return MdStart.NONE
    val indent = line.indent
    open(MdKind.CODE).fence = MdFence(char, length, indent, language(rest.substring(length)))
    line.skipToEnd()
    return MdStart.LEAF
}

/** The first word after a fence: `kotlin` of "kotlin title=…", and of R's and Pandoc's `{.kotlin}`. */
private fun language(info: String): String =
    info.trim().trimStart('{', '.').takeWhile { !it.isWhitespace() && it !in ",{}:" }.lowercase()

private fun MarkdownBlockParser.html(container: MdNode): MdStart {
    if (line.isIndented || line.first != '<') return MdStart.NONE
    val type = htmlBlockType(line.rest)
    // A lone tag may stand inside a paragraph, so only the block-level ones end one.
    val interrupts = type != HTML_ANY_TAG || (container.kind != MdKind.PARAGRAPH && !mayGoOnWithParagraph())
    if (type == 0 || !interrupts) return MdStart.NONE
    open(MdKind.HTML).htmlType = type
    return MdStart.LEAF
}

private fun MarkdownBlockParser.underlinedHeading(container: MdNode): MdStart {
    if (line.isIndented || container.kind != MdKind.PARAGRAPH) return MdStart.NONE
    val mark = line.first
    val rule = line.rest.trimEnd(' ', '\t')
    if ((mark != '=' && mark != '-') || rule.any { it != mark }) return MdStart.NONE
    takeReferences(container.text)
    if (container.text.isBlank()) return MdStart.NONE
    val node = MdNode(MdKind.HEADING)
    node.level = if (mark == '=') 1 else 2
    node.text.append(container.text.trim())
    container.text.clear()
    replaceParagraph(container, node)
    line.skipToEnd()
    return MdStart.LEAF
}

private fun MarkdownBlockParser.rule(): MdStart {
    val mark = line.first
    if (line.isIndented || mark == null || mark !in "*-_") return MdStart.NONE
    val rest = line.rest
    if (rest.any { it != mark && !it.isSpaceOrTab() } || rest.count { it == mark } < MIN_FENCE) return MdStart.NONE
    open(MdKind.RULE)
    line.skipToEnd()
    return MdStart.LEAF
}

/** `[^1]: note` is a paragraph of its own that opens with its number, even right under another one. */
private fun MarkdownBlockParser.footnote(): MdStart {
    if (line.isIndented || line.first != '[') return MdStart.NONE
    val label = MarkdownLinks.footnoteLabel(line.rest, 0) ?: return MdStart.NONE
    val after = label.length + FOOTNOTE_MARKS
    if (line.rest.getOrNull(after) != ':') return MdStart.NONE
    val text = line.rest.substring(after + 1).trim()
    val node = open(MdKind.PARAGRAPH)
    node.text.append("[^").append(label).append("] ").append(text).append('\n')
    line.skipToEnd()
    return MdStart.LEAF
}

private fun MarkdownBlockParser.indentedCode(): MdStart {
    if (!line.isIndented || tip.kind == MdKind.PARAGRAPH) return MdStart.NONE
    line.advanceColumns(CODE_INDENT)
    open(MdKind.CODE)
    return MdStart.LEAF
}

/**
 * A pipe table, found at its second line. The ruler (`|---|`) makes any two lines with a pipe a table;
 * lines that begin with a pipe are one without it, since scanned tables often come back that way.
 */
private fun MarkdownBlockParser.table(container: MdNode): MdStart {
    if (line.isIndented || container.kind != MdKind.PARAGRAPH || '|' !in line.rest) return MdStart.NONE
    val second = line.rest.trim()
    val above = container.text.trimEnd('\n')
    val headerStart = above.lastIndexOf('\n') + 1
    val header = above.substring(headerStart).trim()
    val bordered = header.startsWith("|") && second.startsWith("|")
    val ruler = MarkdownTables.isRuler(second)
    if ('|' !in header || (!ruler && !bordered)) return MdStart.NONE

    val node = MdNode(MdKind.TABLE)
    node.table = if (ruler) {
        MdTableRows(bordered, MarkdownTables.aligns(second), mutableListOf(MarkdownTables.cells(header)))
    } else {
        // A table that begins with its ruler has no header above it.
        val rows = listOf(header, second).filterNot(MarkdownTables::isRuler)
        MdTableRows(bordered, emptyList(), rows.mapTo(mutableListOf(), MarkdownTables::cells))
    }
    container.text.setLength(headerStart)
    takeReferences(container.text)
    replaceParagraph(container, node)
    line.skipToEnd()
    return MdStart.LEAF
}
