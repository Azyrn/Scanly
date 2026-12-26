package com.skeler.scanely.core.text.math

import kotlin.math.max

/** Brackets, bars and arrows as large as what they go with. */
internal class MathBrackets(private val layout: MathLayout) {

    fun fenced(node: MathNode.Fenced, style: MathStyle): MathBox {
        val parts = node.parts.map { layout.box(it, style) }
        val axis = MathRules.AXIS * style.scale
        // As far from the middle as the furthest part goes, on both sides. TeX lets it be a little short of that.
        val reach = parts.maxOf { max(it.ascent - axis, it.descent + axis) }
        val height = max(2 * reach * COVERED, 2 * reach - UNCOVERED)
        val boxes = node.marks.flatMapIndexed { index, mark ->
            listOfNotNull(sized(mark, height, style), parts.getOrNull(index))
        }
        return MathBox.row(boxes)
    }

    /** [text] at least [height] tall, its middle where a fraction's line is. */
    fun sized(text: String, height: Float, style: MathStyle): MathBox {
        if (text.isEmpty()) return MathBox.space(NO_BRACKET * style.scale)
        return centered(upright(text, height, style), style)
    }

    private fun centered(box: MathBox, style: MathStyle): MathBox {
        val down = (box.ascent - box.descent) / 2 - MathRules.AXIS * style.scale
        return MathBox.of(listOf(box.at(0f, down)), box.width)
    }

    /** The smallest form of [text] that is [height] tall, or as many parts of it as that takes. */
    fun upright(text: String, height: Float, style: MathStyle): MathBox {
        val plain = layout.symbol(text, style)
        val stretch = MathFont.stretch(text)
        if (stretch == null || plain.ascent + plain.descent >= height) return plain
        val ready = stretch.sizes.firstOrNull { (form, _) -> formHeight(form) * style.scale >= height }
        return when {
            ready != null -> layout.symbol(ready.first, style)
            stretch.parts.isNotEmpty() -> stacked(stretch.parts, height, style)
            else -> stretch.sizes.lastOrNull()?.let { layout.symbol(it.first, style) } ?: plain
        }
    }

    private fun formHeight(form: String): Float = MathFont.glyph(form)?.height ?: 0f

    private fun stacked(parts: List<MathPart>, height: Float, style: MathStyle): MathBox {
        val size = style.scale
        val (all, overlap) = assembled(parts, height / size)
        var bottom = 0f
        val placed = all.map { part ->
            val glyph = layout.symbol(part.text, style)
            // From the bottom up, each part's lower edge a little inside the one before.
            glyph.at(0f, glyph.descent * -1 - bottom).also { bottom += (part.length - overlap) * size }
        }
        return MathBox.of(placed)
    }

    /** [text], an arrow or a brace, at least [width] wide. */
    @Suppress("CyclomaticComplexMethod")
    fun across(text: String, width: Float, style: MathStyle): MathBox {
        val size = style.scale
        val plain = layout.symbol(text, style)
        val stretch = MathFont.stretch(text)
        if (stretch == null || (plain.width >= width && plain.width > 0f)) return plain
        val ready = stretch.sizes.firstOrNull { it.second * size >= width }
        if (ready != null) return layout.symbol(ready.first, style)
        if (stretch.parts.isEmpty()) return stretch.sizes.lastOrNull()?.let { layout.symbol(it.first, style) } ?: plain
        val (all, overlap) = assembled(stretch.parts, width / size)
        var x = 0f
        val placed = all.map { part ->
            val glyph = layout.symbol(part.text, style)
            // A combining arrow's own part is drawn to the left of its place.
            val left = if (glyph.width == 0f) part.length * size else 0f
            glyph.at(x + left).also { x += (part.length - overlap) * size }
        }
        return MathBox.of(placed, x + overlap * size)
    }

    /** The fewest [parts] that reach [length], and how far each goes over the next so that they come to just that. */
    private fun assembled(parts: List<MathPart>, length: Float): Pair<List<MathPart>, Float> {
        val fixed = parts.filter { !it.repeats }.fold(0f) { sum, part -> sum + part.length - MathRules.PART_OVERLAP }
        val repeated = parts.filter { it.repeats }.fold(0f) { sum, part -> sum + part.length - MathRules.PART_OVERLAP }
        var count = if (fixed + MathRules.PART_OVERLAP >= length) 0 else 1
        while (repeated > 0f && fixed + count * repeated + MathRules.PART_OVERLAP < length && count < MAX_PARTS) count++
        val all = parts.flatMap { part -> if (part.repeats) List(count) { part } else listOf(part) }
        if (all.size < 2) return (all.ifEmpty { parts }) to 0f
        val over = (all.fold(0f) { sum, part -> sum + part.length } - length) / (all.size - 1)
        val most = all.zipWithNext { one, next -> minOf(one.end, next.start) }.min()
        return all to over.coerceIn(MathRules.PART_OVERLAP, max(MathRules.PART_OVERLAP, most))
    }

    private companion object {
        const val COVERED = 0.901f
        const val UNCOVERED = 0.5f
        const val NO_BRACKET = 0.12f
        const val MAX_PARTS = 200
    }
}

/** Fractions, roots and all that is drawn around something. */
internal class MathStructures(private val layout: MathLayout) {

    fun fraction(node: MathNode.Fraction, style: MathStyle): MathBox {
        val inner = style.fraction()
        val top = layout.box(node.top, inner)
        val bottom = layout.box(node.bottom, inner.cramped())
        val size = style.scale
        val width = max(top.width, bottom.width)
        val shifts = if (node.hasRule) ruled(top, bottom, style) else stacked(top, bottom, style)
        val parts = mutableListOf(
            top.at(SIDE * size + (width - top.width) / 2, -shifts.first),
            bottom.at(SIDE * size + (width - bottom.width) / 2, shifts.second)
        )
        if (node.hasRule) {
            val rule = MathBox.rule(width, MathRules.RULE * size)
            parts += rule.at(SIDE * size, -(MathRules.AXIS - MathRules.RULE / 2) * size)
        }
        return MathBox.of(parts, width + 2 * SIDE * size)
    }

    /** How far up the numerator goes and how far down the denominator, each clear of the line between them. */
    private fun ruled(top: MathBox, bottom: MathBox, style: MathStyle): Pair<Float, Float> {
        val size = style.scale
        val least = (if (style.isDisplay) MathRules.FRACTION_SHIFT_DISPLAY else MathRules.FRACTION_SHIFT) * size
        val gap = (if (style.isDisplay) MathRules.FRACTION_GAP_DISPLAY else MathRules.FRACTION_GAP) * size
        val half = MathRules.RULE / 2 * size
        val axis = MathRules.AXIS * size
        return max(least, axis + half + gap + top.descent) to max(least, half + gap + bottom.ascent - axis)
    }

    private fun stacked(top: MathBox, bottom: MathBox, style: MathStyle): Pair<Float, Float> {
        val size = style.scale
        val up = (if (style.isDisplay) MathRules.STACK_TOP_DISPLAY else MathRules.STACK_TOP) * size
        val down = (if (style.isDisplay) MathRules.STACK_BOTTOM_DISPLAY else MathRules.STACK_BOTTOM) * size
        val gap = (if (style.isDisplay) MathRules.STACK_GAP_DISPLAY else MathRules.STACK_GAP) * size
        val missing = max(0f, gap - (up - top.descent + down - bottom.ascent))
        return up + missing / 2 to down + missing / 2
    }

    fun root(node: MathNode.Root, style: MathStyle): MathBox {
        val size = style.scale
        val body = layout.box(node.body, style.cramped())
        val rule = MathRules.RULE * size
        val least = (if (style.isDisplay) MathRules.ROOT_GAP_DISPLAY else MathRules.ROOT_GAP) * size
        val sign = layout.brackets.upright("√", body.ascent + body.descent + least + rule, style)
        val signHeight = sign.ascent + sign.descent
        // A sign taller than it has to be leaves its spare room half above and half below.
        val gap = max(least, (least + signHeight - rule - body.ascent - body.descent) / 2)
        val top = body.ascent + gap + rule
        val degree = node.degree?.let { layout.box(it, SMALL) }
        val before = if (degree == null) 0f else MathRules.ROOT_BEFORE_DEGREE * size
        val signAt = if (degree == null) 0f else max(0f, before + degree.width + MathRules.ROOT_AFTER_DEGREE * size)
        val parts = mutableListOf(
            sign.at(signAt, sign.ascent - top),
            MathBox.rule(body.width, rule).at(signAt + sign.width, rule - top),
            body.at(signAt + sign.width)
        )
        if (degree != null) {
            val raised = signHeight * MathRules.ROOT_DEGREE_RAISE - (signHeight - top)
            parts += degree.at(before, -raised - degree.descent)
        }
        val whole = MathBox.of(parts, signAt + sign.width + body.width)
        return MathBox.of(listOf(whole.at(0f), MathBox(0f, top + MathRules.ROOT_ABOVE * size, 0f).at(0f)), whole.width)
    }

    fun accent(node: MathNode.Accent, style: MathStyle): MathBox {
        val body = layout.box(node.body, style.cramped())
        return if (node.isWide) wideAccent(node, body, style) else accent(node.mark, body, style)
    }

    private fun accent(mark: String, body: MathBox, style: MathStyle): MathBox {
        val glyph = MathFont.glyph(mark) ?: return body
        val at = body.accentAt ?: (body.width / 2)
        val over = layout.symbol(mark, style)
        val up = body.ascent - minOf(body.ascent, MathRules.ACCENT_BASE * style.scale)
        val x = at - (glyph.accentAt ?: (glyph.advance / 2)) * style.scale
        return MathBox.of(listOf(body.at(0f), over.at(x, -up)), body.width).copy(body.width, body.italic)
    }

    private fun wideAccent(node: MathNode.Accent, body: MathBox, style: MathStyle): MathBox {
        val size = style.scale
        val isHat = node.mark[0] in HATS
        val mark = if (isHat) hat(node.mark, body, style) else layout.brackets.across(node.mark, body.width, style)
        val x = (body.width - mark.width) / 2
        val gap = ARROW_GAP * size
        val y = when {
            // A hat's own picture stands as high as over a small letter.
            isHat -> minOf(body.ascent, MathRules.ACCENT_BASE * size) - body.ascent
            node.isUnder -> body.descent + gap + mark.ascent
            else -> -(body.ascent + gap + mark.descent)
        }
        val left = max(0f, -x)
        val width = max(body.width, mark.width)
        return MathBox.of(listOf(body.at(left), mark.at(x + left, y)), width)
    }

    /** The widest hat that is no wider than what it is on. */
    private fun hat(mark: String, body: MathBox, style: MathStyle): MathBox {
        val sizes = MathFont.stretch(mark)?.sizes.orEmpty()
        val form = sizes.lastOrNull { it.second * style.scale <= body.width + HAT_OVER * style.scale } ?: sizes.first()
        return layout.symbol(form.first, style)
    }

    fun lined(node: MathNode.Lined, style: MathStyle): MathBox {
        val size = style.scale
        val body = layout.box(node.body, style.cramped())
        val rule = MathBox.rule(body.width, MathRules.RULE * size)
        val gap = MathRules.LINE_GAP * size
        val y = if (node.isUnder) body.descent + gap + rule.ascent else -(body.ascent + gap)
        return MathBox.of(listOf(body.at(0f), rule.at(0f, y)), body.width)
    }

    fun arrow(node: MathNode.LongArrow, style: MathStyle): MathBox {
        val size = style.scale
        val above = node.above?.let { layout.box(it, style.script()) } ?: MathBox.EMPTY
        val below = node.below?.let { layout.box(it, style.script().cramped()) } ?: MathBox.EMPTY
        val width = max(max(above.width, below.width) + ARROW_ENDS * size, ARROW_LEAST * size)
        val arrow = layout.brackets.across(node.text, width, style)
        val gap = ARROW_GAP * size
        val parts = mutableListOf(arrow.at(0f))
        if (above.width > 0f) parts += above.at((arrow.width - above.width) / 2, -(arrow.ascent + gap + above.descent))
        if (below.width > 0f) parts += below.at((arrow.width - below.width) / 2, arrow.descent + gap + below.ascent)
        return MathBox.of(parts, arrow.width)
    }

    fun framed(node: MathNode.Framed, style: MathStyle): MathBox {
        val body = layout.box(node.body, style)
        return when (node.frame) {
            MathFrame.HIDDEN -> MathBox(body.width, body.ascent, body.descent)
            MathFrame.STRIKE -> {
                val out = STRIKE_OVER * style.scale
                val line = MathMark.Stroke(
                    -out,
                    body.descent + out,
                    body.width + out,
                    -body.ascent - out,
                    THIN_LINE * style.scale
                )
                MathBox.of(listOf(body.at(0f), MathBox.marked(0f, 0f, 0f, line).at(0f)), body.width)
            }
            MathFrame.BOX -> boxed(body, style.scale)
        }
    }

    private fun boxed(body: MathBox, size: Float): MathBox {
        val line = THIN_LINE * size
        val gap = BOX_GAP * size
        val width = body.width + 2 * (gap + line)
        val top = body.ascent + gap + line
        val height = body.ascent + body.descent + 2 * (gap + line)
        val across = MathBox.rule(width, line)
        val down = MathBox.rule(line, height)
        val bottom = height - top
        return MathBox.of(
            listOf(
                body.at(gap + line),
                across.at(0f, line - top),
                across.at(0f, bottom),
                down.at(0f, bottom),
                down.at(width - line, bottom)
            ),
            width
        )
    }

    private companion object {
        /** The room at a fraction's ends, which keeps two in a row apart. */
        const val SIDE = 0.12f
        const val HAT_OVER = 0.1f
        const val HATS = "\u0302\u0303\u030C"
        const val ARROW_GAP = 0.1f
        const val ARROW_ENDS = 0.8f
        const val ARROW_LEAST = 1.6f
        const val THIN_LINE = 0.05f
        const val BOX_GAP = 0.3f
        const val STRIKE_OVER = 0.12f
        val SMALL = MathStyle(level = 3)
    }
}
