package com.skeler.scanely.core.text.math

/** `\text{…}`: ordinary writing, with `$…$` for more mathematics inside it. */
internal object MathWriting {

    fun read(parser: MathParser, letters: MathAlphabet): MathNode {
        val source = parser.reader.raw()
        val pieces = source.split('$')
        // A single $ is a price.
        if (pieces.size % 2 == 0) return MathNode.Words(styled(source, letters))
        val nodes = pieces.mapIndexedNotNull { index, piece ->
            when {
                piece.isEmpty() -> null
                index % 2 == 0 -> MathNode.Words(styled(piece, letters))
                else -> parser.nested(piece).parse()
            }
        }
        return nodes.singleOrNull() ?: MathNode.Row(nodes)
    }

    private fun styled(source: String, letters: MathAlphabet): String = buildString {
        val reader = MathReader(source)
        while (!reader.atEnd) {
            val name = reader.command()
            val char = reader.peek()
            when {
                name != null -> {
                    reader.skipCommand()
                    append(command(name))
                }
                char == '~' -> append(' ')
                char !in BRACES_AND_SLASH -> append(letters.of(char))
            }
            if (name == null) reader.next()
        }
    }

    private fun command(name: String): String {
        val sign = MathSymbols.sign(name)?.text ?: MathSymbols.letter(name)?.toString()
        return when {
            sign != null -> sign
            name.length > 1 -> if (name.startsWith("text") || name.startsWith("math")) "" else name
            name[0].isWhitespace() || name[0] in ",;:!" -> " "
            else -> name
        }
    }

    private const val BRACES_AND_SLASH = "{}\\"
}

/** mhchem's `\ce{2H2O -> 2H2 + O2}` as the LaTeX that shows it. */
internal object MathChemistry {
    private val ARROWS = listOf(
        "<=>" to " \\rightleftharpoons ",
        "<->" to " \\leftrightarrow ",
        "->" to " \\rightarrow "
    )
    private val COUNT = Regex("(?<=[A-Za-z)\\]])([0-9]+)")
    private val CHARGE = Regex("\\^?([0-9]*[+-])(?=\\s|$|\\])")

    fun latex(source: String): String {
        val arrows = ARROWS.fold(source) { text, (typed, command) -> text.replace(typed, command) }
        val body = arrows.split(' ').joinToString(" ") { word ->
            if (word.startsWith(
                    "\\"
                ) || word.length < 2
            ) {
                word
            } else {
                COUNT.replace(CHARGE.replace(word, "^{$1}"), "_{$1}")
            }
        }
        return "\\mathrm{$body}"
    }
}
