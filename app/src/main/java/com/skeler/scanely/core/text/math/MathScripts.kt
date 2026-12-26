package com.skeler.scanely.core.text.math

import kotlin.math.max

/** Superscripts, subscripts, and the limits over and under a sum. */
internal class MathScripts(private val layout: MathLayout) {

    @Suppress("CyclomaticComplexMethod")
    fun box(node: MathNode.Scripts, style: MathStyle): MathBox {
        val base = layout.box(node.base, style)
        if (hasLimits(node.base, style)) return limits(base, node.below, node.above, style)

        val above = node.above?.let { layout.box(it, style.script()) }
        val below = node.below?.let { layout.box(it, style.script().cramped()) }
        val shifts = shifts(node, base, above, below, style)
        val parts = mutableListOf(base.at(0f))
        // ∫ leans so far that its lower script goes back under it; a letter's upper one goes out past its tip.
        val isSign = (node.base as? MathNode.Operator)?.isSign == true
        val aboveAt = base.width + if (isSign) 0f else base.italic
        val belowAt = base.width - if (isSign) base.italic else 0f
        if (above != null) parts += above.at(aboveAt, -shifts.first)
        if (below != null) parts += below.at(belowAt, shifts.second)
        val width = max(aboveAt + (above?.width ?: 0f), belowAt + (below?.width ?: 0f))
        return MathBox.of(parts, max(base.width, width) + MathRules.AFTER_SCRIPT * style.scale)
    }

    private fun hasLimits(base: MathNode, style: MathStyle): Boolean = when (base) {
        is MathNode.Operator -> base.limits && style.isDisplay
        is MathNode.Classed -> base.kind == MathKind.OPERATOR
        is MathNode.Accent -> base.mark in BRACES
        else -> false
    }

    /** How far up and down the two scripts go: clear of the letter, of the line and of one another. */
    @Suppress("CyclomaticComplexMethod")
    private fun shifts(
        node: MathNode.Scripts,
        base: MathBox,
        above: MathBox?,
        below: MathBox?,
        style: MathStyle
    ): Pair<Float, Float> {
        val size = style.scale
        val script = style.script().scale
        // Beside one letter scripts stand on the usual line; beside anything taller, near its corners.
        val isLetter = isLetter(node.base)
        val fromTop = if (isLetter) 0f else base.ascent - MathRules.SUPERSCRIPT_DROP_MAX * script
        val fromBottom = if (isLetter) 0f else base.descent + MathRules.SUBSCRIPT_DROP_MIN * script
        val usual = if (style.isCramped) MathRules.SUPERSCRIPT_UP_CRAMPED else MathRules.SUPERSCRIPT_UP

        val clear = (above?.descent ?: 0f) + MathRules.SUPERSCRIPT_BOTTOM_MIN * size
        var up = maxOf(fromTop, usual * size, clear)
        var down = max(fromBottom, MathRules.SUBSCRIPT_DOWN * size)
        if (above == null && below != null) down = max(down, below.ascent - MathRules.SUBSCRIPT_TOP_MAX * size)
        if (above != null && below != null) {
            val gap = up - above.descent - (below.ascent - down)
            down += max(0f, MathRules.SCRIPTS_GAP * size - gap)
            val rise = MathRules.SUPERSCRIPT_BOTTOM_WITH_SUBSCRIPT * size - (up - above.descent)
            if (rise > 0f && gap < MathRules.SCRIPTS_GAP * size) {
                up += rise
                down -= rise
            }
        }
        return up to down
    }

    private fun isLetter(base: MathNode): Boolean = when (base) {
        is MathNode.Symbol -> true
        is MathNode.Row -> base.isEmpty() || (base.items.size == 1 && isLetter(base.items[0]))
        is MathNode.Words -> true
        else -> false
    }

    /** [below] and [above] in the middle under and over [base]. */
    fun limits(base: MathBox, below: MathNode?, above: MathNode?, style: MathStyle): MathBox {
        val size = style.scale
        val top = above?.let { layout.box(it, style.script()) }
        val bottom = below?.let { layout.box(it, style.script().cramped()) }
        val width = maxOf(base.width, top?.width ?: 0f, bottom?.width ?: 0f)
        val lean = base.italic / 2
        val parts = mutableListOf(base.at((width - base.width) / 2))
        if (top != null) {
            val gap = max(MathRules.UPPER_LIMIT_GAP * size, MathRules.UPPER_LIMIT_RISE * size - top.descent)
            parts += top.at((width - top.width) / 2 + lean, -(base.ascent + gap + top.descent))
        }
        if (bottom != null) {
            val gap = max(MathRules.LOWER_LIMIT_GAP * size, MathRules.LOWER_LIMIT_DROP * size - bottom.ascent)
            parts += bottom.at((width - bottom.width) / 2 - lean, base.descent + gap + bottom.ascent)
        }
        return MathBox.of(parts, width)
    }
}
