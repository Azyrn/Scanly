package com.skeler.scanely.core.text.math

/** How wide the phone's own letters set [text], in ems. */
fun interface MathWidths {
    fun measure(text: String): Float
}

/** Places every piece of an equation by TeX's rules, with the sizes the font itself gives. */
internal class MathLayout(val widths: MathWidths) {
    val brackets = MathBrackets(this)
    private val structures = MathStructures(this)
    private val scripts = MathScripts(this)
    private val grids = MathGridLayout(this)

    fun box(node: MathNode, style: MathStyle): MathBox = when (node) {
        is MathNode.Row -> row(node.items, style)
        is MathNode.Symbol -> symbol(node.text, style)
        is MathNode.Words -> words(node.text, style)
        is MathNode.Operator -> operator(node, style)
        is MathNode.Scripts -> scripts.box(node, style)
        is MathNode.Space -> MathBox.space(node.ems * style.scale)
        is MathNode.Grid -> grids.box(node, style)
        else -> structure(node, style)
    }

    private fun structure(node: MathNode, style: MathStyle): MathBox = when (node) {
        is MathNode.Fraction -> structures.fraction(node, style)
        is MathNode.Root -> structures.root(node, style)
        is MathNode.Fenced -> brackets.fenced(node, style)
        is MathNode.Bracket -> brackets.sized(node.text, node.height * style.scale, style)
        is MathNode.Leveled -> box(node.body, style.copy(level = node.level))
        is MathNode.Classed -> box(node.body, style)
        else -> decoration(node, style)
    }

    private fun decoration(node: MathNode, style: MathStyle): MathBox = when (node) {
        is MathNode.Accent -> structures.accent(node, style)
        is MathNode.Lined -> structures.lined(node, style)
        is MathNode.Stack -> scripts.limits(box(node.base, style), node.below, node.above, style)
        is MathNode.LongArrow -> structures.arrow(node, style)
        is MathNode.Framed -> structures.framed(node, style)
        else -> MathBox.EMPTY
    }

    private fun row(items: List<MathNode>, style: MathStyle): MathBox {
        val kinds = MathSpacing.kinds(items)
        val boxes = ArrayList<MathBox>(items.size * 2)
        var last: MathKind? = null
        items.forEachIndexed { index, item ->
            val kind = kinds[index]
            val before = last
            if (kind != null && before != null) {
                val space = MathSpacing.between(before, kind, style.isScript)
                if (space > 0) boxes += MathBox.space(space * style.scale)
            }
            boxes += box(item, style)
            if (kind != null) last = kind
        }
        return if (boxes.isEmpty()) MathBox.EMPTY else MathBox.row(boxes)
    }

    fun symbol(text: String, style: MathStyle): MathBox {
        val glyph = MathFont.glyph(text) ?: return words(text, style)
        if (style.isScript && text[0] in PRIMES) return prime(text, glyph, style)
        val size = style.scale
        return MathBox(
            glyph.advance * size,
            glyph.top * size,
            -glyph.bottom * size,
            glyph.italic * size,
            glyph.accentAt?.times(size),
            MathMark.Glyphs(text, 0f, 0f, size)
        )
    }

    /** The font has primes raised and in their size already: as a script one goes back down to its letter's line. */
    private fun prime(text: String, glyph: MathGlyph, style: MathStyle): MathBox {
        val size = style.scale / MathRules.SCRIPT_SCALE
        val down = MathRules.SUPERSCRIPT_UP * size
        return MathBox.marked(
            glyph.advance * size,
            glyph.top * size - down,
            down - glyph.bottom * size,
            MathMark.Glyphs(text, 0f, down, size)
        )
    }

    /** A run of ordinary letters: the equation font's own if it has them all, else the phone's. */
    fun words(text: String, style: MathStyle): MathBox {
        if (text.isEmpty()) return MathBox.EMPTY
        val size = style.scale
        val glyphs = characters(text).map { MathFont.glyph(it) }
        if (glyphs.any { it == null }) {
            val mark = MathMark.Writing(text, 0f, 0f, size)
            return MathBox.marked(widths.measure(text) * size, WRITING_TOP * size, WRITING_BOTTOM * size, mark)
        }
        val known = glyphs.filterNotNull()
        return MathBox.marked(
            known.fold(0f) { sum, glyph -> sum + glyph.advance } * size,
            known.maxOf { it.top } * size,
            -known.minOf { it.bottom } * size,
            MathMark.Glyphs(text, 0f, 0f, size)
        )
    }

    /** ∑ is large on a line of its own, and stands halfway up the line in any size. */
    fun operator(node: MathNode.Operator, style: MathStyle): MathBox {
        if (!node.isSign) return words(node.text, style)
        val larger = MathFont.stretch(node.text)?.sizes?.lastOrNull()?.first
        val sign = symbol(if (style.isDisplay && larger != null) larger else node.text, style)
        val down = (sign.ascent - sign.descent) / 2 - MathRules.AXIS * style.scale
        val box = MathBox.of(listOf(sign.at(0f, down)), sign.width)
        return box.copy(box.width, sign.italic)
    }

    private companion object {
        const val PRIMES = "′″‴⁗"
        const val WRITING_TOP = 0.8f
        const val WRITING_BOTTOM = 0.25f
    }
}

internal fun characters(text: String): List<String> {
    if (text.none { it.isSurrogate() }) return text.map { it.toString() }
    val all = mutableListOf<String>()
    var at = 0
    while (at < text.length) {
        val end = text.offsetByCodePoints(at, 1)
        all += text.substring(at, end)
        at = end
    }
    return all
}

/** TeX's table of the spaces between two neighbours. */
internal object MathSpacing {
    private const val THIN = 3f / 18
    const val AROUND_SIGNS = 4f / 18
    private const val MEDIUM = AROUND_SIGNS
    private const val THICK = 5f / 18

    /** Rows and columns in the order of [MathKind]. 1 thin, 2 medium, 3 thick; capitals not in scripts either. */
    private val TABLE = listOf(
        "01BC000A", // ordinary: 1 and 0 kept in scripts, letters dropped there
        "110C000A",
        "BB00B00B",
        "CC00C00C",
        "00000000",
        "01BC000A",
        "AA0AAAAA",
        "A1BCA0AA"
    )

    /**
     * The kinds of [items] as they count where they stand: a minus that has nothing before it, or an operator or
     * another sign, is not between two things and stands close to what follows.
     */
    @Suppress("CyclomaticComplexMethod")
    fun kinds(items: List<MathNode>): List<MathKind?> {
        val kinds = items.mapTo(ArrayList(items.size)) { kindOf(it) }
        var last = -1
        kinds.indices.forEach { index ->
            val kind = kinds[index] ?: return@forEach
            val before = if (last < 0) null else kinds[last]
            if (kind == MathKind.BINARY && (before == null || before in BEFORE_A_SIGN)) kinds[index] = MathKind.ORDINARY
            if (before == MathKind.BINARY && kind in AFTER_A_SIGN) kinds[last] = MathKind.ORDINARY
            last = index
        }
        if (last >= 0 && kinds[last] == MathKind.BINARY) kinds[last] = MathKind.ORDINARY
        return kinds
    }

    fun between(first: MathKind, second: MathKind, isScript: Boolean): Float =
        when (TABLE[first.ordinal][second.ordinal]) {
            '1' -> THIN
            'A' -> if (isScript) 0f else THIN
            'B' -> if (isScript) 0f else MEDIUM
            'C' -> if (isScript) 0f else THICK
            else -> 0f
        }

    private val BEFORE_A_SIGN = setOf(
        MathKind.BINARY,
        MathKind.OPERATOR,
        MathKind.RELATION,
        MathKind.OPENING,
        MathKind.PUNCTUATION
    )
    private val AFTER_A_SIGN = setOf(MathKind.RELATION, MathKind.CLOSING, MathKind.PUNCTUATION)
}
