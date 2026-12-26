package com.skeler.scanely.core.text.code

/** Reads a programming language by its words, strings and comments. */
@Suppress("TooManyFunctions")
internal class WordLexer(code: String, private val style: CodeStyle.Words) : CodeLexer(code) {
    private val ignoresCase = CodeMark.IGNORES_CASE in style.marks

    /** How many strings with program text in them this is in. */
    private var depth = 0
    private val templateMarks = listOfNotNull(
        "\${".takeIf { CodeMark.BRACE_TEMPLATES in style.marks },
        "\$(".takeIf { CodeMark.PARENTHESIS_TEMPLATES in style.marks },
        "#{".takeIf { CodeMark.HASH_TEMPLATES in style.marks }
    )

    /** Whether a slash here would divide: it follows a value and does not begin a pattern. */
    private var isAfterValue = false

    override fun step() {
        val char = peek()
        when {
            char.isWhitespace() -> at++
            isWordStart(char) -> word()
            char.isDigit() -> number()
            comment() || string() -> isAfterValue = true
            else -> sign(char)
        }
    }

    private fun comment(): Boolean {
        val block = style.blockComments.firstOrNull { follows(it.first) }
        val isLine = style.lineComments.any(::follows) && !isInWord()
        when {
            block != null -> take(after(block.second, at + block.first.length), CodeKind.COMMENT)
            isLine -> take(lineEnd(), CodeKind.COMMENT)
            else -> return false
        }
        return true
    }

    /** `$#` and `a#b` in a shell begin no comment. */
    private fun isInWord(): Boolean =
        peek() == '#' && at > 0 && !code[at - 1].isWhitespace() && code[at - 1] !in ";(){}[],"

    @Suppress("CyclomaticComplexMethod")
    private fun string(): Boolean {
        val open = style.strings.firstOrNull(::follows) ?: return false
        if (open == "'" && CodeMark.QUOTED_NAMES in style.marks && isQuotedName()) return false
        val close = if (open == "[[") "]]" else open
        val hasEscapes = !(open == "'" && CodeMark.RAW_SINGLE_QUOTES in style.marks)
        val isLong = open in style.longStrings
        if (hasTemplates(open)) {
            templates(open, isLong)
            return true
        }
        val end = stringEnd(open, close, isLong, hasEscapes)
        val isKey = CodeMark.STRING_KEYS in style.marks && nextCharacter(end) == ':'
        take(end, if (isKey) CodeKind.NAME else CodeKind.STRING)
        return true
    }

    private fun hasTemplates(open: String): Boolean = when {
        depth >= MAX_DEPTH || templateMarks.isEmpty() -> false
        "`" in style.strings -> open == "`"
        else -> open != "'" || CodeMark.SINGLE_QUOTE_TEMPLATES in style.marks
    }

    /** A string whose `${…}` is read as the program text it is, quotes in it included. */
    private fun templates(open: String, isLong: Boolean) {
        var end = at + open.length
        while (end < code.length && !code.startsWith(open, end)) {
            val template = templateMarks.firstOrNull { code.startsWith(it, end) }
            when {
                template != null -> {
                    if (end > at) take(end, CodeKind.STRING)
                    template(template)
                    end = at
                }
                code[end] == '\\' -> end += 2
                !isLong && code[end] == '\n' -> return takeString(end)
                else -> end++
            }
        }
        takeString(end + open.length)
    }

    private fun takeString(end: Int) {
        if (at < code.length && end > at) take(end, CodeKind.STRING)
    }

    private fun template(open: String) {
        val opens = open.last()
        val closes = if (opens == '{') '}' else ')'
        at += open.length
        depth++
        var unclosed = 1
        while (at < code.length) {
            if (peek() == opens) unclosed++
            if (peek() == closes) unclosed--
            if (unclosed == 0) break
            val before = at
            step()
            if (at == before) at++
        }
        depth--
        if (at < code.length) at++
    }

    /** Rust's `r#"…"#`. */
    private fun hashString(end: Int): Boolean {
        val hashes = code.substring(end).takeWhile { it == '#' }
        if (code.getOrElse(end + hashes.length) { END } != '"') return false
        take(after("\"$hashes", end + hashes.length + 1), CodeKind.STRING)
        return true
    }

    /** Rust's `'a` has no second quote after its letter. */
    private fun isQuotedName(): Boolean = (peek(1).isLetter() || peek(1) == '_') && peek(2) != '\''

    private fun number() {
        var end = at + 1
        while (end < code.length && isInNumber(end)) end++
        take(end, CodeKind.NUMBER)
        isAfterValue = true
    }

    private fun isInNumber(index: Int): Boolean {
        val char = code[index]
        // 1..5 is a range and 1.toString() a call; 1e-5 is one number.
        return when (char) {
            '.' -> code.getOrElse(index + 1) { END }.isDigit() && code[index - 1] != '.'
            '+', '-' -> isExponent(index)
            else -> char.isLetterOrDigit() || char == '_'
        }
    }

    private fun isExponent(sign: Int): Boolean =
        code[sign - 1] in "eE" && !code.startsWith("0x", at) && code.getOrElse(sign + 1) { END }.isDigit()

    private fun isWordStart(char: Char): Boolean = char.isLetter() || char == '_'

    private fun word() {
        var end = at + 1
        while (end < code.length && isInWord(end)) end++
        val word = code.substring(at, end)
        if (word.length <= MAX_PREFIX && word.all { it in PREFIXES } && prefixed(end)) return
        val kind = kind(word, end)
        if (kind == null) at = end else take(end, kind)
        isAfterValue = kind != CodeKind.KEYWORD || word in VALUES
    }

    /** Python's f"…" and Rust's r"…". */
    private fun prefixed(end: Int): Boolean {
        if (code.getOrElse(end) { END } == '#' && CodeMark.QUOTED_NAMES in style.marks) return hashString(end)
        val open = style.strings.firstOrNull { code.startsWith(it, end) } ?: return false
        if (open == "`") return false
        val length = end - at + open.length
        take(stringEnd(code.substring(at, at + length), open, isLong = open in style.longStrings), CodeKind.STRING)
        isAfterValue = true
        return true
    }

    private fun isInWord(index: Int): Boolean {
        val char = code[index]
        val isDash = char == '-' && CodeMark.DASHED_WORDS in style.marks && code.getOrElse(index + 1) { END }.isLetter()
        // Ruby's defined? is one word.
        val isAsking = char == '?' && code.substring(at, index) == "defined"
        return char.isLetterOrDigit() || char == '_' || isDash || isAsking
    }

    @Suppress("CyclomaticComplexMethod")
    private fun kind(word: String, end: Int): CodeKind? {
        val known = if (ignoresCase) word.lowercase() else word
        val isMember = at > 0 && code[at - 1] == '.' && code.getOrElse(at - 2) { END } != '.'
        return when {
            known in style.keywords && !isMember -> CodeKind.KEYWORD
            known in style.types && !isMember -> CodeKind.TYPE
            code.getOrElse(end) { END } == '(' -> CodeKind.FUNCTION
            CodeMark.CAPITAL_TYPES in style.marks && isTypeName(word) -> CodeKind.TYPE
            else -> null
        }
    }

    /** `Regex` but not `MAX_SIZE`. */
    private fun isTypeName(word: String): Boolean =
        word[0].isUpperCase() && (word.length == 1 || word.any { it.isLowerCase() })

    @Suppress("CyclomaticComplexMethod")
    private fun sign(char: Char) {
        val next = peek(1)
        val marks = style.marks
        when {
            char == '@' && CodeMark.AT_NAMES in marks && next.isLetter() -> take(nameEnd(at + 1, "_."), CodeKind.META)
            char == '#' && CodeMark.HASH_LINES in marks && isLineStart() -> hashLine()
            char == '$' && CodeMark.DOLLAR_NAMES in marks -> variable(next)
            char == '/' && CodeMark.SLASH_PATTERNS in marks && !isAfterValue -> pattern()
            else -> at++
        }
        isAfterValue = char in ")]}" || char == '$' || char == '@'
    }

    /** `#include <stdio.h>` and `#[derive(Debug)]`. */
    private fun hashLine() {
        val end = if (peek(1) == '[' || follows("#![")) after("]", at) else nameEnd(at + 1, "_")
        take(end, CodeKind.META)
        while (peek() == ' ') at++
        val close = lineEnd().let { code.lastIndexOf('>', it) }
        if (peek() == '<' && close > at) take(close + 1, CodeKind.STRING)
    }

    private fun variable(next: Char) {
        when {
            next == '{' -> take(after("}", at), CodeKind.NAME)
            next.isLetterOrDigit() || next == '_' -> take(nameEnd(at + 1, "_"), CodeKind.NAME)
            next in "@#?*!$" -> take(at + 2, CodeKind.NAME)
            else -> at++
        }
    }

    @Suppress("CyclomaticComplexMethod")
    private fun pattern() {
        var end = at + 1
        var isInClass = false
        while (end < code.length && (isInClass || code[end] != '/')) {
            when (code[end]) {
                '\n' -> return
                '\\' -> end++
                '[' -> isInClass = true
                ']' -> isInClass = false
            }
            end++
        }
        if (code.getOrElse(end) { END } != '/') return
        end++
        while (end < code.length && code[end].isLetter()) end++
        take(end, CodeKind.STRING)
    }

    private fun nameEnd(from: Int, also: String): Int {
        var end = from
        while (end < code.length && (code[end].isLetterOrDigit() || code[end] in also)) end++
        return end
    }

    private companion object {
        const val MAX_PREFIX = 2
        const val PREFIXES = "rRbBfFuULc"
        const val MAX_DEPTH = 8

        /** Words of a language that are values themselves. */
        val VALUES = setOf("this", "super", "true", "false", "null", "undefined", "NaN", "Infinity")
    }
}
