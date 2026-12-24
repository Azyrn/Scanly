package com.skeler.scanely.core.text

/**
 * The plain [text] of a scan once its [markdown] was changed to [edited]. The offline engine leaves
 * page headers and footers out of the Markdown, so the lines it never showed are put back where they
 * stood: whoever edited could not see them, let alone delete them.
 */
fun plainTextAfterEdit(text: String, markdown: String, edited: String): String {
    val shown = MarkdownParser.toPlainText(markdown)
    val shownLetters = letters(shown)
    val shownWords = words(shown).toSet()
    val lines = MarkdownParser.toPlainText(edited).lines().toMutableList()
    var next = 0
    text.lines().filter { letters(it).isNotEmpty() }.forEach { line ->
        val said = letters(line)
        if (said in shownLetters || !mostlyMissing(words(line), shownWords)) {
            // From the line before too: the Markdown joins the lines of a paragraph.
            val found = (maxOf(next - 1, 0)..lines.lastIndex).firstOrNull { said in letters(lines[it]) }
            if (found != null) next = found + 1
        } else {
            lines.add(next++, line)
        }
    }
    return lines.joinToString("\n").trim()
}

// By most of its words, as a table's rows and an equation are not always worded alike in the two.
private fun mostlyMissing(words: List<String>, shown: Set<String>) =
    words.count { it !in shown } * 2 > words.size

private fun words(text: String): List<String> = WORD.findAll(text).map { it.value }.toList()

private fun letters(text: String) = text.filter { it.isLetterOrDigit() }

private val WORD = Regex("""[\p{L}\p{M}\p{N}]+""")
