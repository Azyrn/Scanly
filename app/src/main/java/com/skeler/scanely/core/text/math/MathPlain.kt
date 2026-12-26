package com.skeler.scanely.core.text.math

/** An equation as one line of text, for searching, copying and the plain formats: `x² + (a+b)/2`. */
@Suppress("TooManyFunctions")
internal object MathPlain {

    fun write(node: MathNode): String = tidy(text(node))

    @Suppress("CyclomaticComplexMethod")
    private fun text(node: MathNode): String = when (node) {
        is MathNode.Row -> row(node.items)
        is MathNode.Symbol -> typed(node.text)
        is MathNode.Words -> characters(node.text).joinToString("", transform = ::plainLetter)
        is MathNode.Operator -> typed(node.text)
        is MathNode.Scripts -> scripts(node)
        is MathNode.Space -> if (node.ems >= WORD_GAP) " " else ""
        is MathNode.Fraction -> fraction(node)
        else -> structure(node)
    }

    private fun structure(node: MathNode): String = when (node) {
        is MathNode.Root -> root(node)
        is MathNode.Fenced -> node.marks.foldIndexed("") { index, all, mark ->
            all + mark + node.parts.getOrNull(index)?.let(::text).orEmpty().trim()
        }
        is MathNode.Bracket -> node.text
        is MathNode.Grid -> node.rows.joinToString(
            if (node.form.kind == GridKind.LINES) "\n" else "; "
        ) { cells(it, node) }
        is MathNode.Leveled -> text(node.body)
        is MathNode.Classed -> text(node.body)
        else -> decoration(node)
    }

    private fun decoration(node: MathNode): String = when (node) {
        is MathNode.Accent -> accent(node)
        is MathNode.Lined -> text(node.body)
        is MathNode.Stack -> text(node.base) + limits(node.below, node.above)
        is MathNode.LongArrow -> " " + node.text + limits(node.below, node.above) + " "
        is MathNode.Framed -> if (node.frame == MathFrame.HIDDEN) "" else text(node.body)
        else -> ""
    }

    @Suppress("CyclomaticComplexMethod")
    private fun row(items: List<MathNode>): String = buildString {
        val kinds = MathSpacing.kinds(items)
        items.forEachIndexed { index, item ->
            val piece = text(item)
            val kind = kinds[index]
            when {
                kind == MathKind.RELATION || kind == MathKind.BINARY && isSpaced(item) -> append(" $piece ")
                kind == MathKind.PUNCTUATION -> append("$piece ")
                kind == MathKind.OPERATOR && isName(item) -> {
                    if (isNotEmpty() && last().isLetterOrDigit()) append(' ')
                    append(piece)
                    if (startsWord(items.getOrNull(index + 1))) append(' ')
                }
                else -> append(piece)
            }
        }
    }

    /** a·b and x/2 are written close; a + b is not. */
    private fun isSpaced(item: MathNode): Boolean = (item as? MathNode.Symbol)?.text !in CLOSE

    private fun isName(item: MathNode): Boolean = when (item) {
        is MathNode.Operator -> true
        is MathNode.Scripts -> isName(item.base)
        else -> false
    }

    private fun startsWord(next: MathNode?): Boolean = next != null && kindOf(next) != MathKind.OPENING &&
        next !is MathNode.Fenced && next !is MathNode.Space

    private fun fraction(node: MathNode.Fraction): String {
        val top = grouped(text(node.top))
        val bottom = grouped(text(node.bottom))
        return if (node.hasRule) "$top/$bottom" else "$top $bottom"
    }

    private fun root(node: MathNode.Root): String {
        val sign = when (val degree = node.degree?.let(::text).orEmpty()) {
            "", "2" -> "√"
            "3" -> "∛"
            "4" -> "∜"
            else -> script(degree, SUPERSCRIPTS, "") + "√"
        }
        return sign + grouped(text(node.body))
    }

    private fun accent(node: MathNode.Accent): String {
        val body = text(node.body)
        val isMark = node.mark[0] in '\u0300'..'\u036F' || node.mark[0] in '\u20D0'..'\u20EF'
        return if (isMark && body.length == 1) body + node.mark else body
    }

    private fun cells(row: List<MathNode>, grid: MathNode.Grid): String {
        val between = if (grid.form.kind == GridKind.LINES) "" else ", "
        val cells = row.map { text(it) }
        return tidy(if (between.isEmpty()) cells.joinToString(" ") else cells.joinToString(between) { it.trim() })
    }

    private fun scripts(node: MathNode.Scripts): String {
        val base = text(node.base).let { if (needsGroup(node.base, it)) "($it)" else it }
        val below = node.below?.let { script(text(it), SUBSCRIPTS, "_") }.orEmpty()
        return base + below + node.above?.let(::above).orEmpty()
    }

    private fun needsGroup(base: MathNode, text: String): Boolean =
        text.length > 1 && (base is MathNode.Fraction || base is MathNode.Accent)

    private fun above(node: MathNode): String {
        val text = text(node).trim()
        // Primes and the degree sign are raised already.
        return if (text.all { it in RAISED }) text.replace('∘', '°') else script(text, SUPERSCRIPTS, "^")
    }

    private fun limits(below: MathNode?, above: MathNode?): String =
        below?.let { script(text(it), SUBSCRIPTS, "_") }.orEmpty() +
            above?.let { script(text(it), SUPERSCRIPTS, "^") }.orEmpty()

    private fun script(content: String, raised: Map<Char, Char>, mark: String): String {
        val text = tidy(content)
        val close = text.replace(" ", "")
        return when {
            text.isEmpty() -> ""
            close.all { it in raised } -> close.map { raised.getValue(it) }.joinToString("")
            close.length <= 1 -> mark + close
            else -> "$mark($text)"
        }
    }

    /** Several things on one side of a fraction's line need brackets to stay together. */
    private fun grouped(content: String): String {
        val inner = tidy(content).replace(PLUS, "$1")
        return if (inner.length <= 1 || inner.all { it.isLetterOrDigit() || it in SINGLE }) inner else "($inner)"
    }

    private fun tidy(text: String): String = text.lines().joinToString("\n") { it.replace(SPACES, " ").trim() }.trim()

    private fun typed(symbol: String): String = TYPED[symbol] ?: plainLetter(symbol)

    /** As a keyboard has them, so that a search or a calculator knows them. */
    private val TYPED = mapOf(
        "∑" to "Σ",
        "−" to "-",
        "∗" to "*",
        "⋅" to "·",
        "∣" to "|",
        "ϕ" to "φ",
        "ϵ" to "ε"
    )
    private val CLOSE = setOf("⋅", "∗", "∘", "∙")
    private val SPACES = Regex(" {2,}")
    private val PLUS = Regex(" ([+-]) ")
    private const val RAISED = "′″‴⁗°∘"
    private const val WORD_GAP = 0.15f

    private val SUPERSCRIPTS = pairs("0⁰1¹2²3³4⁴5⁵6⁶7⁷8⁸9⁹+⁺-⁻=⁼(⁽)⁾nⁿiⁱTᵀ")
    private val SUBSCRIPTS = pairs("0₀1₁2₂3₃4₄5₅6₆7₇8₈9₉+₊-₋=₌(₍)₎aₐeₑiᵢoₒxₓnₙmₘtₜkₖsₛjⱼpₚrᵣuᵤvᵥlₗhₕ")

    /** What a figure or a letter may have on it and still be one thing. */
    private val SINGLE = SUPERSCRIPTS.values + SUBSCRIPTS.values + ".,°%!′″√".toList()

    private fun pairs(table: String): Map<Char, Char> = table.chunked(2).associate { it[0] to it[1] }
}
