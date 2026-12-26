package com.skeler.scanely.core.text.math

/** `\begin{…}`: matrices, cases, tables and equations over several lines. */
internal object MathGrids {

    private val FENCES = mapOf(
        "pmatrix" to listOf("(", ")"),
        "bmatrix" to listOf("[", "]"),
        "Bmatrix" to listOf("{", "}"),
        "vmatrix" to listOf("|", "|"),
        "Vmatrix" to listOf("‖", "‖"),
        "cases" to listOf("{", ""),
        "dcases" to listOf("{", ""),
        "rcases" to listOf("", "}")
    )
    private val CENTERED = setOf("gather", "gathered", "multline", "equation", "displaymath", "math")
    private val WITH_COLUMNS = setOf("array", "tabular", "darray", "subarray")

    /** The length of `\\[2pt]`. */
    private val LINE_GAP = Regex("\\[\\s*-?[0-9.]+\\s*[a-z]{2}\\s*\\]")

    fun read(parser: MathParser): MathNode {
        val name = parser.reader.raw().trim().removeSuffix("*")
        if (parser.reader.peek() == '[') parser.reader.optional()
        val rules = mutableSetOf<Int>()
        val form = form(name, parser)
        var rows = rows(parser, rules) { parser.reader.command() == "end" }
        if (parser.reader.command() == "end") {
            parser.reader.skipCommand()
            parser.reader.raw()
        }
        if (form.kind == GridKind.LINES && form.columns.isEmpty()) rows = rows.map(::spacedCells)
        val grid = MathNode.Grid(rows, form.copy(rules = rules))
        return FENCES[name]?.let { MathNode.Fenced(it, listOf(grid)) } ?: grid
    }

    @Suppress("CyclomaticComplexMethod")
    private fun form(name: String, parser: MathParser): GridForm = when {
        name in WITH_COLUMNS -> columns(parser.reader.raw())
        name == "smallmatrix" -> GridForm(GridKind.SMALL)
        name.endsWith("matrix") -> GridForm(GridKind.MATRIX)
        name.endsWith("cases") -> GridForm(GridKind.CASES)
        name == "eqnarray" -> GridForm(GridKind.LINES, "rcl")
        name in CENTERED -> GridForm(GridKind.LINES, "c")
        else -> {
            if (name.startsWith("alignat") || name.startsWith("alignedat")) parser.reader.raw()
            GridForm(GridKind.LINES)
        }
    }

    /** `{l|cc}`. */
    private fun columns(source: String): GridForm {
        val aligns = StringBuilder()
        val bars = mutableSetOf<Int>()
        source.forEach {
            if (it == '|') {
                bars += aligns.length
            } else if (it in "lcr") {
                aligns.append(it)
            }
        }
        return GridForm(GridKind.MATRIX, aligns.toString().ifEmpty { "c" }, bars)
    }

    /** What stands after an `&` goes on from what is before it, so its `=` has a space in front. */
    private fun spacedCells(cells: List<MathNode>): List<MathNode> = cells.mapIndexed { column, cell ->
        if (column % 2 == 0 || cell.isEmpty()) cell else MathNode.Row(listOf(EMPTY_MATH) + itemsOf(cell))
    }

    fun rows(
        parser: MathParser,
        rules: MutableSet<Int> = mutableSetOf(),
        isEnd: () -> Boolean
    ): List<List<MathNode>> {
        val rows = mutableListOf(mutableListOf<MathNode>())
        while (true) {
            rules(parser, rows.lastIndex, rules)
            rows.last() += parser.row()
            if (parser.reader.atEnd || isEnd()) break
            if (!endCell(
                    parser,
                    rows
                )
            ) {
                rows.last() += continued(rows.last().removeAt(rows.last().lastIndex), parser.row())
            }
        }
        if (rows.size > 1 && rows.last().all { it.isEmpty() }) rows.removeAt(rows.lastIndex)
        return rows
    }

    private fun continued(before: MathNode, after: MathNode) = MathNode.Row(itemsOf(before) + itemsOf(after))

    /** Goes past what ended a cell. False for a brace or bracket that closes nothing, after which the cell goes on. */
    private fun endCell(parser: MathParser, rows: MutableList<MutableList<MathNode>>): Boolean {
        val reader = parser.reader
        if (reader.take('&')) return true
        val name = reader.command()
        if (name == null) reader.next() else reader.skipCommand()
        when (name) {
            "\\", "cr", "newline" -> {
                reader.take('*')
                reader.taken(LINE_GAP)
                rows += mutableListOf<MathNode>()
                return true
            }
            "end" -> reader.raw()
            "right", "middle" -> MathCommands.bracket(parser)
        }
        return false
    }

    private fun rules(parser: MathParser, row: Int, rules: MutableSet<Int>) {
        parser.reader.skipSpaces()
        while (parser.reader.command() == "hline") {
            parser.reader.skipCommand()
            rules += row
        }
    }

    fun itemsOf(node: MathNode): List<MathNode> = (node as? MathNode.Row)?.items ?: listOf(node)
}
