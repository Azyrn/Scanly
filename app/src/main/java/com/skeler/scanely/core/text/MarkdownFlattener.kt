package com.skeler.scanely.core.text

/** How far one list level is set in, in [MdBlock.Bullet.indent]'s units. */
internal const val LIST_STEP = 2

private val CHECKBOX = Regex("^\\[([ xX])]\\s+(.*)$", RegexOption.DOT_MATCHES_ALL)
private val ALERT = Regex("^\\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)]$", RegexOption.IGNORE_CASE)

/** Lays the block tree out as the flat list the screen and the exports draw. */
internal class MarkdownFlattener(private val document: MdDocument) {

    fun blocks(): List<MdBlock> = document.root.children.flatMap { blocks(it, 0) }

    private fun blocks(node: MdNode, depth: Int): List<MdBlock> = when (node.kind) {
        MdKind.PARAGRAPH -> paragraph(node)
        MdKind.HEADING -> listOf(MdBlock.Heading(node.level, inline(node.text)))
        MdKind.QUOTE -> quote(node.children.flatMap { blocks(it, 0) })
        MdKind.LIST -> list(node, depth)
        MdKind.HTML -> MarkdownHtmlBlocks(node.text.toString()).read()
        MdKind.TABLE -> listOfNotNull(table(node))
        else -> listOf(verbatim(node))
    }

    /** What is shown as it is written, without inline Markdown. */
    private fun verbatim(node: MdNode): MdBlock = when (node.kind) {
        MdKind.CODE -> code(node)
        MdKind.EQUATION -> MdBlock.Equation(node.text.lines().joinToString("\n") { it.trim() }.trim())
        else -> MdBlock.Divider
    }

    private fun inline(text: CharSequence): String =
        MarkdownInlineParser(text.toString(), document.references).withAddresses()

    /** A picture on a line of its own is drawn as one, whatever text stands under it. */
    private fun paragraph(node: MdNode): List<MdBlock> {
        val lines = inline(node.text).lines().map { it.trimEnd() }
        val blocks = mutableListOf<MdBlock>()
        var from = 0
        lines.forEachIndexed { index, line ->
            val image = image(line) ?: return@forEachIndexed
            if (index > from) blocks += MdBlock.Paragraph(lines.subList(from, index))
            blocks += image
            from = index + 1
        }
        if (from < lines.size) blocks += MdBlock.Paragraph(lines.subList(from, lines.size))
        return blocks
    }

    private fun image(line: String): MdBlock.Image? {
        if (!line.startsWith("![")) return null
        val tokens = MarkdownInlineParser(line).parse()
        val open = tokens.first() as? MdToken.ImageOpen ?: return null
        if (tokens.indexOf(MdToken.ImageClose) != tokens.lastIndex) return null
        val alt = MarkdownSpans(tokens.subList(1, tokens.lastIndex)).build().joinToString("") { it.text }
        return MdBlock.Image(alt.trim(), open.url)
    }

    private fun code(node: MdNode): MdBlock {
        val text = node.text.toString()
        val language = node.fence?.language
        // GitHub draws what is fenced as math.
        if (language == "math" && text.isNotBlank()) return MdBlock.Equation(text.trim())
        if (language != null) return MdBlock.Code(text.removePrefix("\n").removeSuffix("\n"), language)
        return MdBlock.Code(text.lines().dropLastWhile { it.isBlank() }.joinToString("\n"))
    }

    private fun table(node: MdNode): MdBlock.Table? {
        val table = node.table ?: return null
        val rows = table.rows.filter { it.isNotEmpty() }.map { row -> row.map(::inline) }
        val width = rows.maxOfOrNull { it.size } ?: return null
        val padded = rows.map { row -> row + List(width - row.size) { "" } }
        return MdBlock.Table(padded.first(), padded.drop(1), table.aligns)
    }

    /** Paragraphs in a row are one quote, with a blank line between them; anything else is quoted by itself. */
    private fun quote(inside: List<MdBlock>): List<MdBlock> {
        val blocks = mutableListOf<MdBlock>()
        inside.forEach { block ->
            val last = blocks.lastOrNull()
            blocks += when {
                block !is MdBlock.Paragraph -> MdBlock.Quoted(block)
                last is MdBlock.Quote -> {
                    blocks.removeAt(blocks.lastIndex)
                    MdBlock.Quote(last.lines + "" + block.lines)
                }
                else -> MdBlock.Quote(withAlertName(block.lines))
            }
        }
        return blocks.mapIndexed { index, block -> if (index < blocks.lastIndex) goingOn(block) else block }
    }

    /** GitHub's `> [!NOTE]`. */
    private fun withAlertName(lines: List<String>): List<String> {
        val name = ALERT.find(lines.first())?.groupValues?.get(1) ?: return lines
        return listOf("**${name.lowercase().replaceFirstChar { it.uppercase() }}**") + lines.drop(1)
    }

    private fun list(node: MdNode, depth: Int): List<MdBlock> {
        val numbers = numbers(node.children.map { it.marker?.number })
        return node.children.flatMapIndexed { index, item -> item(item, numbers[index], depth) }
    }

    /** "1. 1. 1." counts on, as Markdown has it; other numbers stay as the page has them, gaps included. */
    private fun numbers(written: List<Int?>): List<Int?> {
        val first = written.firstOrNull() ?: return written
        return if (written.size > 1 && written.all { it == first }) written.indices.map { first + it } else written
    }

    private fun item(node: MdNode, number: Int?, depth: Int): List<MdBlock> {
        val indent = depth * LIST_STEP
        val first = node.children.firstOrNull()?.takeIf { it.kind == MdKind.PARAGRAPH }?.let(::paragraph).orEmpty()
        val opening = first.firstOrNull() as? MdBlock.Paragraph
        val rest = first.drop(if (opening == null) 0 else 1)
        val others = if (first.isEmpty()) node.children else node.children.drop(1)

        val blocks = mutableListOf<MdBlock>()
        blocks += marked(node.marker, number, opening?.text.orEmpty(), indent)
        rest.mapTo(blocks) { MdBlock.InItem(it, indent) }
        others.forEach { child ->
            val inside = blocks(child, depth + 1)
            if (child.kind == MdKind.LIST) blocks += inside else inside.mapTo(blocks) { MdBlock.InItem(it, indent) }
        }
        return blocks
    }

    private fun marked(marker: MdMarker?, number: Int?, text: String, indent: Int): MdBlock {
        val box = CHECKBOX.find(text)
        val checked = box?.let { it.groupValues[1].isNotBlank() }
        val rest = box?.groupValues?.get(2) ?: text
        if (number == null) return MdBlock.Bullet(rest, indent, checked)
        val mark = when (checked) {
            true -> "☑ "
            false -> "☐ "
            null -> ""
        }
        return MdBlock.Numbered("$number${marker?.sign ?: '.'}", mark + rest, indent)
    }
}

private fun goingOn(block: MdBlock): MdBlock = when (block) {
    is MdBlock.Quote -> block.copy(goesOn = true)
    is MdBlock.Quoted -> block.copy(goesOn = true)
    else -> block
}
