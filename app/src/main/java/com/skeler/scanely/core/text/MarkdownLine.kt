package com.skeler.scanely.core.text

internal const val CODE_INDENT = 4

/** Reads one line from the left as block marks are taken off it, counting a tab as up to four columns. */
internal class MarkdownLine(val text: String) {
    var offset = 0
        private set
    var column = 0
        private set
    private var tabPartlyUsed = false

    var nextNonspace = 0
        private set
    private var nextColumn = 0
    var isBlank = false
        private set

    val indent: Int get() = nextColumn - column
    val isIndented: Boolean get() = indent >= CODE_INDENT

    /** The line from its first character that is not a space. */
    val rest: String get() = text.substring(nextNonspace)
    val first: Char? get() = text.getOrNull(nextNonspace)
    val atEnd: Boolean get() = offset >= text.length

    fun findNonspace() {
        var i = offset
        var at = column
        while (i < text.length && text[i].isSpaceOrTab()) {
            at += if (text[i] == '\t') toNextTab(at) else 1
            i++
        }
        isBlank = i == text.length
        nextNonspace = i
        nextColumn = at
    }

    fun skipSpaces() {
        offset = nextNonspace
        column = nextColumn
        tabPartlyUsed = false
    }

    fun skipToEnd() {
        offset = text.length
        tabPartlyUsed = false
    }

    /** Over [count] characters; none of them may be a tab. */
    fun advance(count: Int) {
        offset += count
        column += count
        tabPartlyUsed = false
    }

    /** Over [count] columns, which may end inside a tab. */
    fun advanceColumns(count: Int) {
        var left = count
        while (left > 0 && offset < text.length) {
            val width = if (text[offset] == '\t') toNextTab(column) else 1
            tabPartlyUsed = width > left
            val step = minOf(width, left)
            column += step
            left -= step
            if (!tabPartlyUsed) offset++
        }
    }

    /** One space or one column of a tab, if there is one. */
    fun skipOneSpace() {
        if (atSpace()) advanceColumns(1)
    }

    fun atSpace(): Boolean = text.getOrNull(offset)?.isSpaceOrTab() == true

    fun remainder(): String {
        if (!tabPartlyUsed) return text.substring(minOf(offset, text.length))
        return " ".repeat(toNextTab(column)) + text.substring(offset + 1)
    }

    /** Where reading stood, to come back to when a list mark turns out to be followed by code. */
    fun mark(): () -> Unit {
        val (savedOffset, savedColumn) = offset to column
        val savedTab = tabPartlyUsed
        return {
            offset = savedOffset
            column = savedColumn
            tabPartlyUsed = savedTab
        }
    }

    private fun toNextTab(at: Int) = CODE_INDENT - at % CODE_INDENT
}

internal fun Char.isSpaceOrTab(): Boolean = this == ' ' || this == '\t'
