package com.skeler.scanely.core.text.math

/** What a piece of an equation is to its neighbours: TeX's kinds, which set the space between them. */
internal enum class MathKind { ORDINARY, OPERATOR, BINARY, RELATION, OPENING, CLOSING, PUNCTUATION, INNER }

/** An equation as a tree, which the screen and PDF draw and Word and print write in their own notation. */
internal sealed interface MathNode {
    data class Row(val items: List<MathNode>) : MathNode

    /** One character, already in the alphabet it is drawn in: the variable x is 𝑥. */
    data class Symbol(val text: String, val kind: MathKind = MathKind.ORDINARY) : MathNode

    /** Ordinary writing inside an equation. */
    data class Words(val text: String) : MathNode

    /** ∑ and ∫, which grow, or a name like sin and lim. With [limits] its scripts stand below and above it. */
    data class Operator(val text: String, val limits: Boolean, val isSign: Boolean) : MathNode

    data class Scripts(val base: MathNode, val below: MathNode?, val above: MathNode?) : MathNode
    data class Fraction(val top: MathNode, val bottom: MathNode, val hasRule: Boolean = true) : MathNode
    data class Root(val body: MathNode, val degree: MathNode?) : MathNode

    /** [marks] are the brackets as tall as what they hold: before, between and after the [parts]. "" is none. */
    data class Fenced(val marks: List<String>, val parts: List<MathNode>) : MathNode

    /** A bracket of a set height, in ems. */
    data class Bracket(val text: String, val height: Float, val kind: MathKind) : MathNode
    data class Grid(val rows: List<List<MathNode>>, val form: GridForm) : MathNode

    /** A mark over [body], or under it; a [isWide] one is as wide as it. */
    data class Accent(val mark: String, val body: MathNode, val isWide: Boolean, val isUnder: Boolean) : MathNode

    /** A line over or under [body]. */
    data class Lined(val body: MathNode, val isUnder: Boolean) : MathNode
    data class Stack(val base: MathNode, val below: MathNode?, val above: MathNode?) : MathNode

    /** An arrow as long as what is written on it. */
    data class LongArrow(val text: String, val below: MathNode?, val above: MathNode?) : MathNode
    data class Space(val ems: Float) : MathNode
    data class Framed(val body: MathNode, val frame: MathFrame) : MathNode

    /** [body] set as if at [level]: 0 is an equation on its own line, 1 one in a line of text, 2 a script. */
    data class Leveled(val body: MathNode, val level: Int) : MathNode
    data class Classed(val body: MathNode, val kind: MathKind) : MathNode
}

internal enum class MathFrame { BOX, STRIKE, HIDDEN }

internal enum class GridKind { MATRIX, SMALL, CASES, LINES }

/** [columns] holds l, c or r for each; [bars] and [rules] are the places of the lines between columns and rows. */
internal data class GridForm(
    val kind: GridKind,
    val columns: String = "",
    val bars: Set<Int> = emptySet(),
    val rules: Set<Int> = emptySet()
) {
    fun align(column: Int): Char = when {
        kind == GridKind.LINES && columns.isEmpty() -> if (column % 2 == 0) 'r' else 'l'
        columns.isEmpty() -> if (kind == GridKind.CASES) 'l' else 'c'
        else -> columns.getOrElse(column) { columns.last() }
    }
}

internal val EMPTY_MATH: MathNode = MathNode.Row(emptyList())

internal fun MathNode.isEmpty(): Boolean = this is MathNode.Row && items.isEmpty()

/** The kind [node] counts as in a row, or null for a space, which the neighbours look past. */
internal fun kindOf(node: MathNode): MathKind? = when (node) {
    is MathNode.Symbol -> node.kind
    is MathNode.Operator -> MathKind.OPERATOR
    is MathNode.Scripts -> kindOf(node.base)
    is MathNode.Fenced -> MathKind.INNER
    is MathNode.Space -> null
    else -> kindOfWrapper(node)
}

@Suppress("CyclomaticComplexMethod")
private fun kindOfWrapper(node: MathNode): MathKind? = when (node) {
    is MathNode.Bracket -> node.kind
    is MathNode.LongArrow -> MathKind.RELATION
    is MathNode.Classed -> node.kind
    is MathNode.Stack -> kindOf(node.base)
    is MathNode.Leveled -> (node.body as? MathNode.Row)?.items?.firstNotNullOfOrNull(::kindOf) ?: MathKind.ORDINARY
    is MathNode.Accent -> if (node.mark in BRACES) MathKind.OPERATOR else MathKind.ORDINARY
    else -> MathKind.ORDINARY
}

/** Marks whose own scripts are written over or under them, not beside. */
internal val BRACES = setOf("\u23DE", "\u23DF", "\u23B4", "\u23B5")
