package com.skeler.scanely.core.text.math

/** One thing to draw. Places are in ems from the left end of the baseline, down being positive. */
sealed interface MathMark {
    /** Characters of the equation font, [size] ems large. */
    data class Glyphs(val text: String, val x: Float, val y: Float, val size: Float) : MathMark

    /** Writing the equation font has no letters for, in the phone's own. */
    data class Writing(val text: String, val x: Float, val y: Float, val size: Float) : MathMark
    data class Rule(val x: Float, val y: Float, val width: Float, val height: Float) : MathMark
    data class Stroke(val x: Float, val y: Float, val toX: Float, val toY: Float, val width: Float) : MathMark
}

/** An equation laid out: what to draw, and the room it takes above and below the baseline, in ems. */
class MathPicture(val width: Float, val ascent: Float, val descent: Float, val marks: List<MathMark>) {
    val height: Float get() = ascent + descent
}

/** A piece of a laid out equation, which others are put together from. */
internal class MathBox(
    val width: Float,
    val ascent: Float,
    val descent: Float,
    /** How far its last letter leans out to the right. */
    val italic: Float = 0f,
    val accentAt: Float? = null,
    private val own: MathMark? = null,
    private val children: List<Placed> = emptyList()
) {
    class Placed(val box: MathBox, val x: Float, val y: Float)

    fun at(x: Float, y: Float = 0f) = Placed(this, x, y)

    fun copy(width: Float, italic: Float = this.italic): MathBox =
        MathBox(width, ascent, descent, italic, accentAt, own, children)

    fun picture(): MathPicture {
        val marks = mutableListOf<MathMark>()
        collect(0f, 0f, marks)
        return MathPicture(width, ascent, descent, marks)
    }

    private fun collect(x: Float, y: Float, into: MutableList<MathMark>) {
        own?.let { into += moved(it, x, y) }
        children.forEach { it.box.collect(x + it.x, y + it.y, into) }
    }

    private fun moved(mark: MathMark, x: Float, y: Float): MathMark = when (mark) {
        is MathMark.Glyphs -> mark.copy(x = mark.x + x, y = mark.y + y)
        is MathMark.Writing -> mark.copy(x = mark.x + x, y = mark.y + y)
        is MathMark.Rule -> mark.copy(x = mark.x + x, y = mark.y + y)
        is MathMark.Stroke -> mark.copy(x = mark.x + x, y = mark.y + y, toX = mark.toX + x, toY = mark.toY + y)
    }

    companion object {
        val EMPTY = MathBox(0f, 0f, 0f)

        fun space(width: Float) = MathBox(width, 0f, 0f)

        /** A filled bar whose lower edge is on the baseline. */
        fun rule(width: Float, height: Float) =
            MathBox(width, height, 0f, own = MathMark.Rule(0f, -height, width, height))

        fun marked(width: Float, ascent: Float, descent: Float, mark: MathMark) =
            MathBox(width, ascent, descent, own = mark)

        /** [parts] where they were put, with as much room as they take. */
        fun of(parts: List<Placed>, width: Float = parts.maxOfOrNull { it.x + it.box.width } ?: 0f): MathBox = MathBox(
            width,
            ascent = parts.maxOfOrNull { it.box.ascent - it.y } ?: 0f,
            descent = parts.maxOfOrNull { it.box.descent + it.y } ?: 0f,
            children = parts
        )

        /** [boxes] one after the other on the same baseline. */
        fun row(boxes: List<MathBox>): MathBox {
            if (boxes.size == 1) return boxes[0]
            var x = 0f
            return of(boxes.map { box -> box.at(x).also { x += box.width } }, x)
        }
    }
}

/** The size and manner a piece is set in: 0 on its own line, 1 in a line of text, 2 a script, 3 a script's script. */
internal data class MathStyle(val level: Int, val isCramped: Boolean = false) {
    val isDisplay: Boolean get() = level == 0
    val isScript: Boolean get() = level >= SCRIPT

    val scale: Float get() = when (level) {
        SCRIPT -> MathRules.SCRIPT_SCALE
        SMALLEST -> MathRules.SMALL_SCRIPT_SCALE
        else -> 1f
    }

    fun cramped() = copy(isCramped = true)
    fun script() = copy(level = if (level < SCRIPT) SCRIPT else SMALLEST)
    fun fraction() = copy(level = (level + 1).coerceAtMost(SMALLEST))

    private companion object {
        const val SCRIPT = 2
        const val SMALLEST = 3
    }
}
