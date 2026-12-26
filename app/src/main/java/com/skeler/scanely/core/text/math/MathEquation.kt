package com.skeler.scanely.core.text.math

/** One equation: read once, then drawn, searched and exported from the same tree. */
class MathEquation private constructor(
    internal val node: MathNode,
    private val latex: String,
    private val written: String? = null
) {

    /** What it says as a line of text. */
    val text: String by lazy { written ?: MathPlain.write(node) }

    /** Laid out for a line of its own, or for the middle of a line of text. */
    fun picture(widths: MathWidths, isDisplay: Boolean): MathPicture =
        MathLayout(widths).box(node, MathStyle(if (isDisplay) 0 else 1)).picture()

    /**
     * Its pieces as they may stand on different lines of a paragraph, broken after a sign between two sides, the
     * way TeX does it. One no wider than [widest] stays whole. With a space between them their texts are [text].
     */
    fun pieces(widths: MathWidths, widest: Float): List<MathEquation> {
        val items = (node as? MathNode.Row)?.items ?: return listOf(this)
        if (text.length <= widest || MathLayout(widths).box(node, MathStyle(1)).width <= widest) return listOf(this)
        return withTexts(cut(items)) ?: listOf(this)
    }

    private fun cut(items: List<MathNode>): List<MathNode.Row> {
        val kinds = MathSpacing.kinds(items)
        val pieces = mutableListOf(mutableListOf<MathNode>())
        items.forEachIndexed { index, item ->
            val isSign = kinds[index] == MathKind.BINARY
            // With nothing after it in its piece, a plus would stand as close as that of +1.
            if (isSign) pieces.last() += MathNode.Space(MathSpacing.AROUND_SIGNS)
            pieces.last() += if (isSign && item is MathNode.Symbol) item.copy(kind = MathKind.CLOSING) else item
            val breaks = isSign || kinds[index] == MathKind.RELATION
            if (breaks && index < items.lastIndex) pieces += mutableListOf<MathNode>()
        }
        return pieces.map { MathNode.Row(it) }
    }

    /** [pieces] with their parts of [text], or null where they cannot be told apart in it. */
    private fun withTexts(pieces: List<MathNode.Row>): List<MathEquation>? {
        var at = 0
        val equations = pieces.map { piece ->
            val start = at.also { if (it > text.length) return null }
            var left = MathPlain.write(piece).count { it != ' ' }
            while (at < text.length && (left > 0 || text[at] != ' ')) if (text[at++] != ' ') left--
            if (left != 0) return null
            MathEquation(piece, latex, text.substring(start, at)).also { at++ }
        }
        return equations.takeIf { at > text.length }
    }

    /** Whether it says more than figures and signs, which a line of text shows as well by itself. */
    val needsDrawing: Boolean by lazy { hasMathematics(node) }

    override fun equals(other: Any?): Boolean =
        other is MathEquation && other.latex == latex && other.written == written

    override fun hashCode(): Int = latex.hashCode()

    companion object {
        /** Never fails: what is not LaTeX is shown as it is written. */
        fun read(latex: String): MathEquation = synchronized(recent) { recent[latex] }
            ?: MathEquation(MathParser(latex.replace(CONTROLS, " ").trim()).parse(), latex)
                .also { synchronized(recent) { recent[latex] = it } }

        /** A page is read to be shown, searched and counted, and again when the reader comes back to it. */
        private val recent = object : LinkedHashMap<String, MathEquation>() {
            override fun removeEldestEntry(eldest: Map.Entry<String, MathEquation>): Boolean = size > KEPT
        }
        private const val KEPT = 400

        /** No font has them and no XML may. */
        private val CONTROLS = Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]")
    }
}

private fun hasMathematics(node: MathNode): Boolean = when (node) {
    is MathNode.Row -> node.items.any(::hasMathematics)
    is MathNode.Symbol -> plainLetter(node.text).codePointAt(0).let(Character::isLetter)
    is MathNode.Words, is MathNode.Space -> false
    is MathNode.Scripts -> listOfNotNull(node.base, node.below, node.above).any(::hasMathematics) || !isRaised(node)
    else -> true
}

/** ¹ or ₂ or °, which text has characters for. */
private fun isRaised(node: MathNode.Scripts): Boolean = MathPlain.write(node).none { it == '^' || it == '_' }
