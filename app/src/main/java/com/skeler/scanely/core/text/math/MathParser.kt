package com.skeler.scanely.core.text.math

/** What stands in a row's way: the end of a group, a cell, a line, a bracket or an environment. */
private val ROW_ENDS = setOf("\\", "cr", "newline", "right", "middle", "end")

/** Deeper than any equation goes. Past it braces are read as if they were not there. */
private const val MAX_DEPTH = 60
private const val NESTED_DEPTH = 10

/**
 * Reads LaTeX as a scan or a chat model writes it. It takes what it does not know as the text it is, closes
 * what was left open, and so has a tree for any input.
 */
@Suppress("TooManyFunctions")
internal class MathParser(source: String, private var depth: Int = 0) {
    val reader = MathReader(source)

    /** The alphabet a command set, or null for the usual one: slanted letters, upright figures. */
    var alphabet: MathAlphabet? = null

    /** A parser for [source], a part of this equation that is read by itself. */
    fun nested(source: String): MathParser = MathParser(source, depth + NESTED_DEPTH)

    fun parse(): MathNode {
        if (depth >= MAX_DEPTH) return MathNode.Words(reader.rest())
        val rows = MathGrids.rows(this) { reader.atEnd }
        val hasCells = rows.any { it.size > 1 }
        return rows.singleOrNull()?.singleOrNull()
            ?: MathNode.Grid(rows, GridForm(GridKind.LINES, if (hasCells) "" else "c"))
    }

    /** Everything up to the end of the group, cell or bracket it stands in; [end] also ends it. */
    fun row(end: Char = MathReader.NOTHING): MathNode {
        val items = mutableListOf<MathNode>()
        reader.skipSpaces()
        while (!reader.atEnd && !isRowEnd() && reader.peek() != end) {
            item(items)
            reader.skipSpaces()
        }
        return items.singleOrNull() ?: MathNode.Row(items)
    }

    private fun isRowEnd(): Boolean = reader.peek() == '}' || reader.peek() == '&' || reader.command() in ROW_ENDS

    private fun item(items: MutableList<MathNode>) {
        when (reader.peek()) {
            '^', '_' -> script(items, isAbove = reader.next() == '^')
            '\'', '’' -> primes(items)
            '\\' -> command(items)
            else -> items += character()
        }
    }

    private fun command(items: MutableList<MathNode>) {
        val name = reader.command() ?: return run { items += MathNode.Words(reader.next().toString()) }
        // LaTeX drops the space of `3 \text{m}`, but whoever wrote it meant a unit apart from its figure.
        val isUnit = reader.follows(' ') && name in MathCommands.UNIT_COMMANDS && endsWithFigure(items)
        if (isUnit) items += MathNode.Space(MathCommands.UNIT_SPACE)
        reader.skipCommand()
        val change = MathCommands.ROW_CHANGES[name]
        if (change == null || depth >= MAX_DEPTH) return run { items += made(name) }
        depth++
        change(this, items)
        depth--
    }

    private fun endsWithFigure(items: List<MathNode>): Boolean =
        (items.lastOrNull() as? MathNode.Symbol)?.text?.last()?.isDigit() == true

    /** A braced group, a command with its arguments or one character: what `^` or `\frac` takes. */
    fun argument(): MathNode {
        reader.skipSpaces()
        val name = reader.command()
        return when {
            reader.atEnd || isRowEnd() -> EMPTY_MATH
            name == null -> character()
            else -> {
                reader.skipCommand()
                made(name)
            }
        }
    }

    private fun made(name: String): MathNode {
        if (depth >= MAX_DEPTH) return MathNode.Words(name)
        depth++
        return MathCommands.node(this, name).also { depth-- }
    }

    /** What follows, read in [letters]. */
    fun argumentIn(letters: MathAlphabet): MathNode {
        val outside = alphabet
        alphabet = letters
        return argument().also { alphabet = outside }
    }

    private fun character(): MathNode {
        if (reader.peek() == '{') return group()
        val text = reader.symbol()
        if (text == "," && reader.isInsideNumber()) return MathNode.Symbol(text)
        return MathSymbols.typedOperator(text) ?: symbol(text)
    }

    private fun group(): MathNode {
        reader.next()
        if (depth >= MAX_DEPTH) return EMPTY_MATH
        depth++
        val outside = alphabet
        val items = row()
        alphabet = outside
        depth--
        // A cell or a line that ends inside braces ends them too.
        reader.take('}')
        // A group is one ordinary thing to its neighbours, whatever is in it: 1{,}5 has no space.
        return if (items is MathNode.Symbol) items.copy(kind = MathKind.ORDINARY) else MathNode.Row(listOf(items))
    }

    private fun symbol(text: String): MathNode {
        val sign = MathSymbols.typed(text)
        val char = text.singleOrNull()
        return when {
            sign != null -> MathNode.Symbol(sign.text, sign.kind)
            text == "~" -> MathNode.Space(MathCommands.WORD_SPACE)
            char == null -> MathNode.Symbol(text)
            else -> letter(char)
        }
    }

    fun letter(char: Char): MathNode {
        val own = if (char.isDigit() || char in 'Α'..'Ω') MathAlphabet.UPRIGHT else MathAlphabet.ITALIC
        val text = (alphabet ?: own).of(char)
        // Arabic, Chinese or a letter with its accent is writing, and joins up with what follows.
        return if (char.isLetter() && MathFont.glyph(text) == null) words(char) else MathNode.Symbol(text)
    }

    private fun words(first: Char): MathNode = MathNode.Words(
        buildString {
            append(first)
            while (reader.peek().isLetter() && MathFont.glyph(reader.peek().toString()) == null) append(reader.next())
        }
    )

    private fun script(items: MutableList<MathNode>, isAbove: Boolean) {
        attach(items, argument(), isAbove)
    }

    private fun primes(items: MutableList<MathNode>) {
        var count = 0
        while (reader.peek() == '\'' || reader.peek() == '’') {
            reader.next()
            count++
        }
        attach(items, MathNode.Symbol(PRIMES.getOrElse(count - 1) { PRIME.repeat(count) }), isAbove = true)
    }

    private fun attach(items: MutableList<MathNode>, script: MathNode, isAbove: Boolean) {
        val base = if (items.isEmpty() || items.last() is MathNode.Space) {
            EMPTY_MATH
        } else {
            items.removeAt(
                items.lastIndex
            )
        }
        val whole = base as? MathNode.Scripts ?: MathNode.Scripts(base, null, null)
        items += if (isAbove) {
            whole.copy(above = joined(whole.above, script))
        } else {
            whole.copy(below = joined(whole.below, script))
        }
    }

    /** f'^2 and x^2^3 have two scripts in one place, side by side. */
    private fun joined(first: MathNode?, second: MathNode): MathNode =
        if (first == null) {
            second
        } else {
            MathNode.Row(
                (first as? MathNode.Row)?.items.orEmpty().ifEmpty { listOf(first) } + second
            )
        }
}

internal const val PRIME = "′"
private val PRIMES = listOf(PRIME, "″", "‴", "⁗")
