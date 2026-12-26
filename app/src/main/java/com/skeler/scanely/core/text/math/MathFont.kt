package com.skeler.scanely.core.text.math

/** One character's sizes, in ems; [bottom] is below the baseline when negative. */
internal class MathGlyph(
    val advance: Float,
    val top: Float,
    val bottom: Float,
    /** How far a slanted letter leans out over its own width. */
    val italic: Float,
    /** Where over the letter an accent stands. */
    val accentAt: Float?
) {
    val height: Float get() = top - bottom
}

/** One part of a bracket put together from several; a [repeats] one is used as often as the height needs. */
internal class MathPart(val text: String, val start: Float, val end: Float, val length: Float, val repeats: Boolean)

/** The larger forms of a character: ready ones with their size, smallest first, and the parts for any size. */
internal class MathStretch(val sizes: List<Pair<String, Float>>, val parts: List<MathPart>)

/** The sizes of the font equations are drawn in, so that they are laid out the same on any phone and off it. */
internal object MathFont {
    private const val UNITS = 1000f

    private val glyphs: Map<Int, MathGlyph> by lazy { readGlyphs() }
    private val stretches: Map<Int, MathStretch> by lazy { readStretches() }

    fun glyph(text: String): MathGlyph? = if (text.isEmpty()) null else glyphs[text.codePointAt(0)]

    fun stretch(text: String): MathStretch? = if (text.isEmpty()) null else stretches[text.codePointAt(0)]

    private fun readGlyphs(): Map<Int, MathGlyph> {
        val words = MATH_GLYPHS.split(' ', '\n').filter { it.isNotEmpty() }
        val read = HashMap<Int, MathGlyph>(words.size * 2)
        var character = 0
        words.forEach { word ->
            val colon = word.indexOf(':')
            character = if (colon < 0) character + 1 else word.substring(0, colon).toInt(HEX)
            val sizes = word.substring(colon + 1).split(',')
            fun size(index: Int): Float? = sizes.getOrNull(
                index
            )?.takeIf { it.isNotEmpty() }?.let { it.toInt() / UNITS }
            read[character] = MathGlyph(size(0) ?: 0f, size(1) ?: 0f, size(2) ?: 0f, size(ITALIC) ?: 0f, size(ACCENT))
        }
        return read
    }

    private fun readStretches(): Map<Int, MathStretch> =
        MATH_STRETCHES.replace('\n', ' ').split(';').associate { entry ->
            val (character, sizes, parts) = entry.trim().split('|')
            character.toInt(HEX) to MathStretch(
                words(sizes).map { (text, size) -> character(text) to size.toInt() / UNITS },
                words(parts).map { part ->
                    fun length(index: Int) = part[index].toInt() / UNITS
                    MathPart(character(part[0]), length(1), length(2), length(ITALIC), part.last() == "1")
                }
            )
        }

    private fun words(list: String): List<List<String>> =
        list.split(' ').filter { it.isNotEmpty() }.map { it.split(',') }

    private fun character(hex: String): String = String(Character.toChars(hex.toInt(HEX)))

    private const val HEX = 16
    private const val ITALIC = 3
    private const val ACCENT = 4
}

/** The font's own rules for where things stand, in ems. The names are those of OpenType's table of them. */
internal object MathRules {
    const val AXIS = 0.258f
    const val RULE = 0.068f
    const val SCRIPT_SCALE = 0.7f
    const val SMALL_SCRIPT_SCALE = 0.55f

    const val FRACTION_SHIFT_DISPLAY = 0.64f
    const val FRACTION_SHIFT = 0.585f
    const val FRACTION_GAP_DISPLAY = 0.15f
    const val FRACTION_GAP = 0.068f

    const val STACK_TOP_DISPLAY = 0.78f
    const val STACK_TOP = 0.47f
    const val STACK_BOTTOM_DISPLAY = 0.69f
    const val STACK_BOTTOM = 0.385f
    const val STACK_GAP_DISPLAY = 0.3f
    const val STACK_GAP = 0.15f

    const val SUPERSCRIPT_UP = 0.36f
    const val SUPERSCRIPT_UP_CRAMPED = 0.252f
    const val SUPERSCRIPT_BOTTOM_MIN = 0.12f
    const val SUPERSCRIPT_DROP_MAX = 0.23f
    const val SUPERSCRIPT_BOTTOM_WITH_SUBSCRIPT = 0.38f
    const val SUBSCRIPT_DOWN = 0.21f
    const val SUBSCRIPT_TOP_MAX = 0.368f
    const val SUBSCRIPT_DROP_MIN = 0.16f
    const val SCRIPTS_GAP = 0.15f
    const val AFTER_SCRIPT = 0.04f

    const val UPPER_LIMIT_GAP = 0.135f
    const val UPPER_LIMIT_RISE = 0.3f
    const val LOWER_LIMIT_GAP = 0.135f
    const val LOWER_LIMIT_DROP = 0.67f

    const val ROOT_GAP_DISPLAY = 0.17f
    const val ROOT_GAP = 0.085f
    const val ROOT_ABOVE = 0.078f
    const val ROOT_BEFORE_DEGREE = 0.065f
    const val ROOT_AFTER_DEGREE = -0.335f
    const val ROOT_DEGREE_RAISE = 0.55f

    const val ACCENT_BASE = 0.48f
    const val LINE_GAP = 0.175f
    const val PART_OVERLAP = 0.1f
}
