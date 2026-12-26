package com.skeler.scanely.core.text

object Markdown {

    /** Escapes what [MarkdownParser] would read as formatting; a leading list/heading marker is escaped too. */
    fun escape(line: String): String {
        val dollars = line.count { it == '$' } > 1
        // Between escaped brackets these would read as the display math `\[x^2\]`.
        val brackets = '[' in line
        val inline = buildString(line.length) {
            line.forEachIndexed { index, char ->
                val marks = when (char) {
                    in "\\`*_[]<|" -> true
                    // On their own these are ordinary text, and are left readable in the saved file.
                    '$' -> dollars
                    '^', '{', '}' -> brackets
                    '~', '=' -> line.getOrNull(index - 1) == char || line.getOrNull(index + 1) == char
                    '&' -> MarkdownEntities.at(line, index) != null
                    else -> false
                }
                if (marks) append('\\')
                append(char)
            }
        }
        return LEADING_MARK.replaceFirst(inline, "$1\\\\$2")
    }

    /** Also behind a number, as "1. > 5" would be a quote in a list. */
    private val LEADING_MARK = Regex("^((?:\\d{1,9}[.)]\\s+)*)([#>+=\\-])")

    /** Renders a grid as a pipe table; the first row becomes the header. */
    fun table(rows: List<List<String>>): String {
        if (rows.isEmpty()) return ""
        val columns = rows.maxOf { it.size }
        if (columns == 0) return ""

        fun row(cells: List<String>): String =
            (0 until columns).joinToString(" | ", "| ", " |") { i ->
                escape(cells.getOrElse(i) { "" }.replace('\n', ' ')).ifBlank { " " }
            }

        return buildString {
            append(row(rows.first())).append('\n')
            append((0 until columns).joinToString(" | ", "| ", " |") { "---" }).append('\n')
            rows.drop(1).forEach { append(row(it)).append('\n') }
        }
    }
}
