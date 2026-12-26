package com.skeler.scanely.core.text

/** The lines of a pipe table. */
internal object MarkdownTables {
    private val RULER_CELL = Regex(":?-+:?")
    private const val FULL_RULER = 3

    fun isRow(line: String, bordered: Boolean): Boolean = if (bordered) line.startsWith("|") else '|' in line

    fun isRuler(line: String): Boolean {
        if ('-' !in line || line.any { it !in "|-: \t" }) return false
        return cells(line).all { it.isEmpty() || RULER_CELL.matches(it) }
    }

    fun isFullRuler(line: String): Boolean =
        isRuler(line) && cells(line).all { cell -> cell.count { it == '-' } >= FULL_RULER }

    fun aligns(ruler: String): List<MdAlign> {
        val aligns = cells(ruler).map { cell ->
            val left = cell.startsWith(":")
            val right = cell.endsWith(":")
            when {
                left && right -> MdAlign.CENTER
                right -> MdAlign.RIGHT
                left -> MdAlign.LEFT
                else -> MdAlign.NONE
            }
        }
        return if (aligns.all { it == MdAlign.NONE }) emptyList() else aligns
    }

    /** Splits on unescaped pipes only, so `\|` stays inside its cell. */
    fun cells(line: String): List<String> {
        val cells = mutableListOf<String>()
        val current = StringBuilder()
        var endedOnPipe = false
        var i = if (line.startsWith("|")) 1 else 0
        while (i < line.length) {
            val c = line[i]
            endedOnPipe = c == '|'
            if (endedOnPipe) {
                cells += cell(current)
                current.clear()
            } else {
                current.append(c)
                if (c == '\\' && i + 1 < line.length) current.append(line[++i])
            }
            i++
        }
        if (!endedOnPipe) cells += cell(current)
        return cells
    }

    // Inside code a backslash is only a backslash, so there the pipe's has to come off here.
    private fun cell(text: CharSequence): String =
        text.trim().toString().let { if ('`' in it) it.replace("\\|", "|") else it }
}
