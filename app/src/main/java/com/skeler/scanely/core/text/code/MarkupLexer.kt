package com.skeler.scanely.core.text.code

/** HTML and XML: tags, their attributes and comments, with the script and style parts read as what they are. */
internal class MarkupLexer(code: String) : CodeLexer(code) {
    private var isInTag = false

    override fun step() {
        if (isInTag) inTag() else betweenTags()
    }

    private fun betweenTags() {
        when {
            follows("<!--") -> take(after("-->", at), CodeKind.COMMENT)
            follows("<![CDATA[") -> take(after("]]>", at), CodeKind.STRING)
            peek() == '<' && (peek(1).isLetter() || peek(1) in "/!?") -> openTag()
            peek() == '&' -> entity()
            else -> at++
        }
    }

    private fun openTag() {
        at++
        while (peek() in "/!?") at++
        if (peek().isLetter()) take(nameEnd(), CodeKind.KEYWORD)
        isInTag = true
    }

    private fun entity() {
        val end = code.indexOf(';', at)
        if (end in at + 2..at + LONGEST_ENTITY && code.substring(
                at + 1,
                end
            ).all { it.isLetterOrDigit() || it == '#' }
        ) {
            take(end + 1, CodeKind.NUMBER)
        } else {
            at++
        }
    }

    private fun inTag() {
        val char = peek()
        when {
            char == '>' -> {
                isInTag = false
                at++
            }
            char == '"' || char == '\'' -> take(after(char.toString(), at + 1), CodeKind.STRING)
            char.isLetter() || char in "@:_" -> take(nameEnd(), CodeKind.NAME)
            else -> at++
        }
    }

    private fun nameEnd(): Int {
        var end = at + 1
        while (end < code.length && (code[end].isLetterOrDigit() || code[end] in "-_:.")) end++
        return end
    }

    private companion object {
        const val LONGEST_ENTITY = 10
    }
}

/** CSS and what is written like it. */
internal class SheetLexer(code: String) : CodeLexer(code) {
    private var depth = 0

    @Suppress("CyclomaticComplexMethod")
    override fun step() {
        val char = peek()
        when {
            follows("/*") -> take(after("*/", at + 2), CodeKind.COMMENT)
            follows("//") && (at == 0 || code[at - 1] != ':') -> take(lineEnd(), CodeKind.COMMENT)
            char == '"' || char == '\'' -> take(stringEnd("$char", "$char", isLong = false), CodeKind.STRING)
            char == '@' -> take(wordEnd(), CodeKind.KEYWORD)
            char == '$' || follows("--") -> take(wordEnd(), CodeKind.NAME)
            char == '#' || char == '.' || char.isDigit() -> marked(char)
            char.isLetter() || char == '-' && peek(1).isLetter() -> word()
            else -> brace(char)
        }
    }

    private fun brace(char: Char) {
        if (char == '{') depth++
        if (char == '}' && depth > 0) depth--
        at++
    }

    /** `#main`, `.title`, `#fff`, `.5em`, `12px`. */
    private fun marked(char: Char) {
        val end = wordEnd()
        val isNumber = char.isDigit() || peek(1).isDigit() || (char == '#' && isInRule())
        when {
            isNumber -> take(numberEnd(end), CodeKind.NUMBER)
            end > at + 1 -> take(end, CodeKind.TYPE)
            else -> at++
        }
    }

    private fun numberEnd(end: Int): Int {
        val hasMore = code.getOrElse(end) { END } == '.' && code.getOrElse(end + 1) { END }.isDigit()
        var last = if (hasMore) end + 1 else end
        while (last < code.length && (code[last].isLetterOrDigit() || code[last] == '%')) last++
        return last
    }

    private fun word() {
        val end = wordEnd()
        val next = nextCharacter(end)
        when {
            next == '(' -> take(end, CodeKind.FUNCTION)
            isInRule() && next == ':' -> take(end, CodeKind.NAME)
            !isInRule() -> take(end, CodeKind.KEYWORD)
            else -> at = end
        }
    }

    /** Whether this is a rule's inside: its line ends before another rule opens. */
    private fun isInRule(): Boolean {
        if (depth == 0) return false
        var end = at
        val last = minOf(code.length, at + LONGEST_LINE)
        while (end < last && code[end] !in ";{}") end++
        return code.getOrElse(end) { ';' } != '{'
    }

    private fun wordEnd(): Int {
        var end = at + 1
        while (end < code.length && (code[end].isLetterOrDigit() || code[end] in "-_")) end++
        return end
    }

    private companion object {
        const val LONGEST_LINE = 1000
    }
}

/** YAML, TOML, INI and the like: names, what they are set to, and comments. */
internal class SettingsLexer(code: String) : CodeLexer(code) {

    @Suppress("CyclomaticComplexMethod")
    override fun step() {
        val char = peek()
        val isAfterSpace = at == 0 || code[at - 1].isWhitespace() || code[at - 1] in "[{,"
        when {
            (char == '#' || char == ';') && isAfterSpace -> take(lineEnd(), CodeKind.COMMENT)
            char == '[' && isLineStart() && nextLineCharacter(']') -> take(after("]", at), CodeKind.TYPE)
            char == '"' || char == '\'' -> string(char)
            char.isLetterOrDigit() || char in "_&*!$/" -> word(isAfterSpace)
            else -> at++
        }
    }

    /** A header: the bracket closes at the end of its own line. */
    private fun nextLineCharacter(close: Char): Boolean =
        code.substring(at, lineEnd()).substringBefore(" #").trimEnd().endsWith(close) && code[at + 1] !in "\"'"

    private fun string(quote: Char) {
        val triple = "$quote$quote$quote"
        val open = if (follows(triple)) triple else quote.toString()
        val end = stringEnd(open, open, isLong = open == triple, hasEscapes = quote == '"')
        take(end, if (nextCharacter(end) in ":=") CodeKind.NAME else CodeKind.STRING)
    }

    private fun word(isAfterSpace: Boolean) {
        var end = at
        while (end < code.length && isInWord(end)) end++
        end = end.coerceAtLeast(at + 1)
        val word = code.substring(at, end)
        val isName = isAfterSpace && isName(end)
        when {
            isName -> take(end, CodeKind.NAME)
            word.lowercase() in VALUES -> take(end, CodeKind.KEYWORD)
            NUMBER.matches(word) -> take(end, CodeKind.NUMBER)
            word[0] in "&*!" -> take(end, CodeKind.META)
            else -> at = end
        }
    }

    private fun isInWord(index: Int): Boolean = !code[index].isWhitespace() && code[index] !in ",[]{}\"'=" &&
        !(code[index] == ':' && code.getOrElse(index + 1) { ' ' }.isWhitespace())

    private fun isName(end: Int): Boolean {
        var next = end
        while (next < code.length && code[next] == ' ') next++
        val char = code.getOrElse(next) { END }
        return char == '=' || (char == ':' && code.getOrElse(next + 1) { ' ' }.isWhitespace())
    }

    private companion object {
        val VALUES = setOf("true", "false", "null", "yes", "no", "on", "off", "~")
        val NUMBER = Regex("[+-]?[0-9][0-9_]*(\\.[0-9]+)?([eE][+-]?[0-9]+)?|0x[0-9a-fA-F]+")
    }
}
