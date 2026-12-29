package com.skeler.scanely.core.text

import com.skeler.scanely.core.text.math.MathEquation

/** A document as the screen, print, PDF, Word and JSON draw it, top to bottom. Texts are inline Markdown. */
sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val lines: List<String>) : MdBlock {
        /** Emphasis may open on one line and close on the next, so the lines are read together. */
        val text: String get() = lines.joinToString("\n")
    }
    data class Bullet(val text: String, val indent: Int, val checked: Boolean?) : MdBlock
    data class Numbered(val marker: String, val text: String, val indent: Int) : MdBlock

    /** [goesOn]: the next block is in the same quote, so its bar runs on. */
    data class Quote(val lines: List<String>, val goesOn: Boolean = false) : MdBlock {
        val text: String get() = lines.joinToString("\n")
    }

    /** [language] is the name its fence gives it, if any. */
    data class Code(val text: String, val language: String = "") : MdBlock

    /** [aligns] is empty when the document sets none, else one per column. */
    data class Table(
        val header: List<String>,
        val rows: List<List<String>>,
        val aligns: List<MdAlign> = emptyList()
    ) : MdBlock {
        fun align(column: Int): MdAlign = aligns.getOrElse(column) { MdAlign.NONE }
    }
    data class Equation(val latex: String) : MdBlock

    /** [width] and [height] are what the document sets, in pixels, or 0. */
    data class Image(val alt: String, val url: String, val width: Int = 0, val height: Int = 0) : MdBlock {
        /** What a text-only surface (plain view, print, Word) shows in the image's place. */
        val label: String get() = if (alt.isBlank()) "[Image]" else "[Image: $alt]"
    }
    data object Divider : MdBlock

    /** [block], other than plain text, inside a quote. */
    data class Quoted(val block: MdBlock, val goesOn: Boolean = false) : MdBlock

    /** [block] below the first line of the list item at [indent]: a second paragraph, code, a table. */
    data class InItem(val block: MdBlock, val indent: Int) : MdBlock
}

enum class MdAlign { NONE, LEFT, CENTER, RIGHT }

/** The block itself, whatever quotes and list items it stands in. */
fun MdBlock.unwrapped(): MdBlock {
    var block = this
    while (true) {
        block = when (block) {
            is MdBlock.Quoted -> block.block
            is MdBlock.InItem -> block.block
            else -> return block
        }
    }
}

data class MdSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val strike: Boolean = false,
    val underline: Boolean = false,
    val code: Boolean = false,
    val link: String? = null,
    val highlight: Boolean = false,
    val superscript: Boolean = false,
    val subscript: Boolean = false,
    /** An equation that [text] only spells out, for whoever can draw it. */
    val math: MathEquation? = null,
    /** A picture that [text] only names. */
    val image: MdBlock.Image? = null
)
