package com.skeler.scanely.core.text.code

/** What a piece of program text is, which sets the colour it is shown in. */
enum class CodeKind { KEYWORD, TYPE, FUNCTION, NAME, STRING, NUMBER, COMMENT, META, ADDED, REMOVED }

/** The characters of a program from [start] up to [end] and what they are. What no token covers is plain. */
data class CodeToken(val start: Int, val end: Int, val kind: CodeKind)

/** Finds the words, strings and comments of a program, in one pass and without judging it: any text will do. */
object CodeHighlighter {

    /** Colours for a longer text would take longer than reading it: it is shown plain. */
    private const val MAX_LENGTH = 60_000

    /** [language] is the name after a code fence. A text without one is only coloured when it is surely JSON or XML. */
    fun tokens(code: String, language: String): List<CodeToken> {
        if (code.length > MAX_LENGTH) return emptyList()
        val name = language.lowercase().ifEmpty { guess(code) }
        return when (val how = CodeLanguages.find(name)) {
            null -> emptyList()
            is CodeStyle.Words -> WordLexer(code, how).tokens()
            CodeStyle.Markup -> MarkupLexer(code).tokens()
            CodeStyle.Sheet -> SheetLexer(code).tokens()
            CodeStyle.Settings -> SettingsLexer(code).tokens()
            CodeStyle.Changes -> changes(code)
        }
    }

    private fun guess(code: String): String {
        val text = code.trim()
        return when {
            JSON.containsMatchIn(text) && text.last() in "}]" -> "json"
            text.startsWith("<") && text.endsWith(">") && MARKUP.containsMatchIn(text) -> "xml"
            else -> ""
        }
    }

    private val JSON = Regex("^[\\[\\{]\\s*(\\{\\s*)?\"[^\"\\n]*\"\\s*[:,\\]]")
    private val MARKUP = Regex("^<[!?]?[A-Za-z]")

    @Suppress("CyclomaticComplexMethod")
    private fun changes(code: String): List<CodeToken> {
        val tokens = mutableListOf<CodeToken>()
        var start = 0
        code.split('\n').forEach { line ->
            val kind = when {
                line.startsWith("+++") || line.startsWith("---") || line.startsWith("@@") -> CodeKind.META
                line.startsWith("diff ") || line.startsWith("index ") -> CodeKind.META
                line.startsWith("+") -> CodeKind.ADDED
                line.startsWith("-") -> CodeKind.REMOVED
                else -> null
            }
            if (kind != null) tokens += CodeToken(start, start + line.length, kind)
            start += line.length + 1
        }
        return tokens
    }
}

/** Walks over a text and keeps what it finds. */
internal abstract class CodeLexer(protected val code: String) {
    private val found = mutableListOf<CodeToken>()
    protected var at = 0

    protected abstract fun step()

    fun tokens(): List<CodeToken> {
        while (at < code.length) {
            val before = at
            step()
            if (at == before) at++
        }
        return found
    }

    protected fun peek(ahead: Int = 0): Char = code.getOrElse(at + ahead) { END }

    protected fun follows(text: String, ignoreCase: Boolean = false): Boolean =
        code.startsWith(text, at, ignoreCase)

    /** Goes on to [end] and keeps what it passes as [kind]. */
    protected fun take(end: Int, kind: CodeKind) {
        val to = end.coerceIn(at + 1, code.length)
        found += CodeToken(at, to, kind)
        at = to
    }

    protected fun lineEnd(): Int = code.indexOf('\n', at).let { if (it < 0) code.length else it }

    /** The place after [text], or the end where there is none. */
    protected fun after(text: String, from: Int): Int =
        code.indexOf(text, from).let { if (it < 0) code.length else it + text.length }

    /** The end of a string that opens here with [open]: over `\"`, and not past the line unless it [isLong]. */
    protected fun stringEnd(open: String, close: String, isLong: Boolean, hasEscapes: Boolean = true): Int {
        var end = at + open.length
        while (end < code.length) {
            when {
                hasEscapes && code[end] == '\\' -> end++
                code.startsWith(close, end) -> return end + close.length
                !isLong && code[end] == '\n' -> return end
            }
            end++
        }
        return code.length
    }

    protected fun isLineStart(): Boolean {
        var before = at - 1
        while (before >= 0 && (code[before] == ' ' || code[before] == '\t')) before--
        return before < 0 || code[before] == '\n'
    }

    /** The first character at or after [from] that is not a space. */
    protected fun nextCharacter(from: Int): Char {
        var next = from
        while (next < code.length && (code[next] == ' ' || code[next] == '\t')) next++
        return code.getOrElse(next) { END }
    }

    protected companion object {
        const val END = '\u0000'
    }
}
