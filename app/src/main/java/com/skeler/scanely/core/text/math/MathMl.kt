package com.skeler.scanely.core.text.math

/** Writes an equation as MathML, which the print page lays out itself. */
@Suppress("TooManyFunctions")
internal object MathMl {

    fun write(equation: MathEquation, isDisplay: Boolean): String {
        val display = if (isDisplay) " display=\"block\"" else ""
        return "<math$display>${group(equation.node)}</math>"
    }

    private fun group(node: MathNode?): String = "<mrow>${node?.let(::markup).orEmpty()}</mrow>"

    private fun markup(node: MathNode): String = when (node) {
        is MathNode.Row -> row(node.items)
        is MathNode.Symbol -> symbol(node, null)
        is MathNode.Words -> "<mtext>${text(node.text)}</mtext>"
        is MathNode.Operator -> operator(node)
        is MathNode.Scripts -> scripts(node)
        is MathNode.Space -> "<mspace width=\"${node.ems}em\"/>"
        is MathNode.Fraction -> fraction(node)
        else -> structure(node)
    }

    @Suppress("CyclomaticComplexMethod")
    private fun structure(node: MathNode): String = when (node) {
        is MathNode.Root -> root(node)
        is MathNode.Fenced -> "<mrow>" + node.marks.mapIndexed { index, mark ->
            fence(mark) + node.parts.getOrNull(index)?.let(::group).orEmpty()
        }.joinToString("") + "</mrow>"
        is MathNode.Bracket -> bracket(node)
        is MathNode.Grid -> grid(node)
        is MathNode.Leveled -> {
            val level = "displaystyle=\"${node.level == 0}\" scriptlevel=\"${(node.level - 1).coerceAtLeast(0)}\""
            "<mstyle $level>${markup(node.body)}</mstyle>"
        }
        is MathNode.Classed -> group(node.body)
        else -> decoration(node)
    }

    private fun decoration(node: MathNode): String = when (node) {
        is MathNode.Accent -> accent(node)
        is MathNode.Lined -> {
            val side = if (node.isUnder) "bottom" else "top"
            "<mrow style=\"border-$side:0.068em solid;padding-$side:0.175em\">${markup(node.body)}</mrow>"
        }
        is MathNode.Stack -> stack(group(node.base), node.below, node.above)
        is MathNode.LongArrow ->
            stack("<mo stretchy=\"true\" minsize=\"1.6em\">${node.text}</mo>", node.below, node.above)
        is MathNode.Framed -> framed(node)
        else -> ""
    }

    /** Figures next to each other are one number, and every sign has the space its kind has here. */
    private fun row(items: List<MathNode>): String = buildString {
        val kinds = MathSpacing.kinds(items)
        val number = StringBuilder()
        items.forEachIndexed { index, item ->
            val digit = (item as? MathNode.Symbol)?.text?.takeIf { it[0].isDigit() || isPoint(items, index) }
            if (digit != null) {
                number.append(digit)
                return@forEachIndexed
            }
            append(figure(number))
            append(if (item is MathNode.Symbol) symbol(item, kinds[index]) else markup(item))
        }
        append(figure(number))
    }

    private fun isPoint(items: List<MathNode>, index: Int): Boolean =
        (items[index] as MathNode.Symbol).let { it.text in ".," && it.kind == MathKind.ORDINARY } &&
            (items.getOrNull(index + 1) as? MathNode.Symbol)?.text?.get(0)?.isDigit() == true

    private fun figure(number: StringBuilder): String {
        if (number.isEmpty()) return ""
        return "<mn>$number</mn>".also { number.clear() }
    }

    private fun symbol(node: MathNode.Symbol, counted: MathKind?): String {
        val text = text(node.text)
        val isLetter = Character.isLetter(plainLetter(node.text).codePointAt(0))
        return when {
            node.text[0].isDigit() -> "<mn>$text</mn>"
            // One upright letter would be slanted by itself.
            isLetter -> if (node.text.length == 1) "<mi mathvariant=\"normal\">$text</mi>" else "<mi>$text</mi>"
            else -> sign(text, counted ?: node.kind)
        }
    }

    private fun sign(text: String, kind: MathKind): String {
        val (left, right) = SPACES[kind] ?: (0f to 0f)
        return "<mo lspace=\"${left}em\" rspace=\"${right}em\" stretchy=\"false\">$text</mo>"
    }

    private fun fence(mark: String): String =
        if (mark.isEmpty()) "" else "<mo fence=\"true\" stretchy=\"true\" lspace=\"0\" rspace=\"0\">${text(mark)}</mo>"

    private fun bracket(node: MathNode.Bracket): String {
        val size = "minsize=\"${node.height}em\" maxsize=\"${node.height}em\""
        return "<mo stretchy=\"true\" $size lspace=\"0\" rspace=\"0\">${text(node.text)}</mo>"
    }

    private fun operator(node: MathNode.Operator): String = if (node.isSign) {
        "<mo movablelimits=\"${node.limits}\" lspace=\"0.167em\" rspace=\"0.167em\">${node.text}</mo>"
    } else {
        "<mo form=\"prefix\" movablelimits=\"${node.limits}\" lspace=\"0.167em\" rspace=\"0.167em\">" +
            "${text(node.text)}</mo>"
    }

    private fun scripts(node: MathNode.Scripts): String {
        val base = group(node.base).let { if (node.base is MathNode.Operator) markup(node.base) else it }
        val isOver = when (val inner = node.base) {
            is MathNode.Operator -> inner.limits
            is MathNode.Classed -> inner.kind == MathKind.OPERATOR
            is MathNode.Accent -> inner.mark in BRACES
            else -> false
        }
        return if (isOver) stack(base, node.below, node.above) else beside(base, node.below, node.above)
    }

    private fun beside(base: String, below: MathNode?, above: MathNode?): String = when {
        below == null -> "<msup>$base${group(above)}</msup>"
        above == null -> "<msub>$base${group(below)}</msub>"
        else -> "<msubsup>$base${group(below)}${group(above)}</msubsup>"
    }

    private fun stack(base: String, below: MathNode?, above: MathNode?): String = when {
        below == null -> "<mover>$base${group(above)}</mover>"
        above == null -> "<munder>$base${group(below)}</munder>"
        else -> "<munderover>$base${group(below)}${group(above)}</munderover>"
    }

    private fun root(node: MathNode.Root): String {
        val degree = node.degree ?: return "<msqrt>${markup(node.body)}</msqrt>"
        return "<mroot>${group(node.body)}${group(degree)}</mroot>"
    }

    private fun fraction(node: MathNode.Fraction): String {
        val rule = if (node.hasRule) "" else " linethickness=\"0\""
        return "<mfrac$rule>${group(node.top)}${group(node.bottom)}</mfrac>"
    }

    private fun accent(node: MathNode.Accent): String {
        val mark = "<mo stretchy=\"${node.isWide}\">${SPACED[node.mark] ?: node.mark}</mo>"
        val body = group(node.body)
        return if (node.isUnder) {
            "<munder accentunder=\"true\">$body$mark</munder>"
        } else {
            "<mover accent=\"true\">$body$mark</mover>"
        }
    }

    private fun framed(node: MathNode.Framed): String {
        val body = markup(node.body)
        return when (node.frame) {
            MathFrame.HIDDEN -> "<mphantom>$body</mphantom>"
            MathFrame.BOX -> "<mrow style=\"border:0.05em solid;padding:0.3em\">$body</mrow>"
            MathFrame.STRIKE -> "<mrow style=\"text-decoration:line-through\">$body</mrow>"
        }
    }

    private fun grid(node: MathNode.Grid): String = buildString {
        val form = node.form
        append(if (form.kind == GridKind.LINES) "<mtable displaystyle=\"true\">" else "<mtable>")
        node.rows.forEachIndexed { row, cells ->
            append("<mtr>")
            cells.forEachIndexed { column, cell ->
                append("<mtd style=\"${cellStyle(form, row, column, node.rows.size)}\">${markup(cell)}</mtd>")
            }
            append("</mtr>")
        }
        append("</mtable>")
    }

    @Suppress("CyclomaticComplexMethod")
    private fun cellStyle(form: GridForm, row: Int, column: Int, rows: Int): String = buildString {
        val align = when (form.align(column)) {
            'l' -> "-webkit-left"
            'r' -> "-webkit-right"
            else -> "-webkit-center"
        }
        val side = if (form.kind == GridKind.LINES) (if (form.columns.isEmpty()) 0f else 0.14f) else 0.5f
        append("text-align:$align;padding:0.15em ${side}em")
        if (row in form.rules) append(";border-top:0.05em solid")
        if (row == rows - 1 && rows in form.rules) append(";border-bottom:0.05em solid")
        if (column in form.bars) append(";border-left:0.05em solid")
        if (column + 1 == form.columns.length && column + 1 in form.bars) append(";border-right:0.05em solid")
    }

    private fun text(value: String): String =
        value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace(' ', '\u00A0')

    private val SPACES = mapOf(
        MathKind.BINARY to (0.222f to 0.222f),
        MathKind.RELATION to (0.278f to 0.278f),
        MathKind.PUNCTUATION to (0f to 0.167f)
    )

    /** MathML takes the accents as characters of their own. */
    private val SPACED = mapOf(
        "\u0302" to "^", "\u0303" to "~", "\u0304" to "¯", "\u0306" to "˘", "\u0307" to "˙", "\u0308" to "¨",
        "\u0301" to "´", "\u0300" to "`", "\u030C" to "ˇ", "\u030A" to "˚", "\u20D7" to "→"
    )
}
