package com.skeler.scanely.core.text

import kotlinx.serialization.json.Json

/** One misread word or phrase on a 1-based [line] of the document, and what it should have read. */
data class TextFix(val line: Int, val from: String, val to: String)

data class FixedText(val text: String, val fixes: List<TextFix>)

/**
 * "Fix broken text": the document goes out as numbered lines and only corrections come back, so an
 * answer cannot lose or rewrite the rest of the page. The model's answer is untrusted, and a correction
 * is applied only when it is small, stands in its line, and leaves numbers and Markdown marks alone.
 */
object TextFixes {

    /** [text] as `number|line` rows; blank lines and pictures are left out but still counted. */
    fun numbered(text: String): String = buildString {
        text.lineSequence().forEachIndexed { index, line ->
            if (line.any { it.isLetter() } && !line.trimStart().startsWith("![")) {
                if (isNotEmpty()) append('\n')
                append(index + 1).append('|').append(line.trimEnd())
            }
        }
    }

    /** Reads corrections out of [answer] and applies the ones that hold to [text]. */
    fun apply(text: String, answer: String): FixedText {
        val source = text.split("\n")
        val lines = source.toMutableList()
        val applied = mutableListOf<TextFix>()
        // Found in the text as it was sent, so of two corrections of one word the second finds nothing to change.
        parse(answer).filter { it.line in 1..source.size }
            .mapNotNull { locate(it, source) }.distinct().filter(::isSafe)
            .forEach { fix ->
                val fixed = replaceWords(lines[fix.line - 1], fix.from, fix.to)
                if (fixed != lines[fix.line - 1]) {
                    lines[fix.line - 1] = fixed
                    applied += fix
                }
            }
        return FixedText(lines.joinToString("\n"), applied)
    }

    /**
     * [other] with the [fixes] made to [text], for a second copy of the same scan whose lines are not
     * the same ones: Markdown joins some, and leaves out page headers. A fix goes to the line that says
     * what its own line said, or to the only one with the word.
     */
    fun carryOver(fixes: List<TextFix>, text: String, other: String): String {
        val said = text.split("\n").map(::letters)
        val before = other.split("\n")
        val lines = before.toMutableList()
        val saidThere = before.map(::letters)
        fixes.forEach { fix ->
            val here = said[fix.line - 1]
            val holders = before.indices.filter { replaceWords(before[it], fix.from, fix.to) != before[it] }
            holders.filter { here in saidThere[it] || saidThere[it] in here }
                .ifEmpty { holders.takeIf { it.size == 1 }.orEmpty() }
                .forEach { lines[it] = replaceWords(lines[it], fix.from, fix.to) }
        }
        return lines.joinToString("\n")
    }

    /**
     * [fix] on the line it names, or on the only one near it that has the word: a model can miscount by a
     * row. It can also misspell the damage it quotes (confirrmed for confirrned), so last comes the one
     * word of its line that is nearly what it quotes.
     */
    private fun locate(fix: TextFix, lines: List<String>): TextFix? {
        val named = fix.line - 1
        val holds = { at: Int -> replaceWords(lines[at], fix.from, fix.to) != lines[at] }
        val near = maxOf(0, named - MISCOUNT)..minOf(lines.lastIndex, named + MISCOUNT)
        val at = if (holds(named)) named else near.filter(holds).singleOrNull()
        return if (at != null) fix.copy(line = at + 1) else misquoted(fix, lines[named])?.let { fix.copy(from = it) }
    }

    private fun misquoted(fix: TextFix, line: String): String? {
        if (fix.from.length < MIN_QUOTE || SPACES in fix.from) return null
        val slips = maxOf(1, fix.from.length / MIN_QUOTE)
        return line.split(SPACES).map { word -> word.trim { !it.isLetterOrDigit() } }.distinct()
            .filter { it.isNotEmpty() && it != fix.to && distance(it, fix.from) <= slips }
            .singleOrNull()
    }

    // Matched one by one rather than decoded as a document: an answer cut off at its length limit, or
    // wrapped in a code fence, still gives every correction it finished.
    private fun parse(answer: String): List<TextFix> = CORRECTION.findAll(answer).mapNotNull { match ->
        val (line, from, to) = match.destructured
        val number = line.toIntOrNull()
        val before = unquote(from)
        val after = unquote(to)
        if (number == null || before == null || after == null) null else TextFix(number, before.trim(), after.trim())
    }.toList()

    private fun unquote(literal: String): String? =
        runCatching { Json.decodeFromString<String>(literal) }.getOrNull()

    private fun isSafe(fix: TextFix): Boolean {
        val (_, from, to) = fix
        val longest = maxOf(from.length, to.length)
        val isOneWording = longest <= MAX_LENGTH && to.none { it == '\n' || it == '\r' }
        return isOneWording && from.isNotEmpty() && to.any { it.isLetter() } &&
            unpunctuated(from) != unpunctuated(to) && marks(from) == marks(to) &&
            distance(shape(from), shape(to)) <= maxOf(1, longest / LETTERS_PER_EDIT)
    }

    /** Every whole-word [from] in [line] becomes [to], unless it is part of an amount, a code or an address. */
    private fun replaceWords(line: String, from: String, to: String): String = buildString {
        var copied = 0
        var at = line.indexOf(from)
        while (at >= 0) {
            val end = at + from.length
            if (!splitsWord(line, at) && !splitsWord(line, end) && keepsNumbers(line, at, end, to)) {
                append(line, copied, at).append(to)
                copied = end
            }
            at = line.indexOf(from, maxOf(end, at + 1))
        }
        append(line, copied, line.length)
    }

    private val CORRECTION = Regex("""\[\s*(\d+)\s*,\s*("(?:[^"\\]|\\.)*")\s*,\s*("(?:[^"\\]|\\.)*")\s*]""")
    private const val MAX_LENGTH = 120
    private const val MISCOUNT = 2
    private const val MIN_QUOTE = 4
    private const val LETTERS_PER_EDIT = 3
}

private fun marks(text: String) = text.filter { it in MARKDOWN_MARKS }

private fun letters(text: String) = text.filter { it.isLetterOrDigit() }

/**
 * Whether every amount, date, code and address stays as it is, and none is new, when [to] replaces
 * what stands from [start] to [end] in [line]: a wrong guess there is worse than a visible misreading.
 * A digit inside a word (INV0ICE) may go. Read out to the spaces, as acrne may be part of an address.
 */
private fun keepsNumbers(line: String, start: Int, end: Int, to: String): Boolean {
    val head = line.substring(0, start).takeLastWhile { !it.isWhitespace() }
    val tail = line.substring(end).takeWhile { !it.isWhitespace() }
    val before = (head + line.substring(start, end) + tail).split(SPACES)
    val after = (head + to + tail).split(SPACES)
    return before.filter(::isExact) == after.filter(::isExact) &&
        after.none { word -> word.any { it.isDigit() } && word !in before }
}

private fun isExact(word: String): Boolean {
    val digits = word.count { it.isDigit() }
    val isNumber = digits > 0 && digits >= word.count { it.isLetter() }
    return isNumber || '@' in word || "://" in word || word.startsWith("www.")
}

/** Punctuation is the author's, and the model likes to tidy it. */
private fun unpunctuated(text: String): String = PUNCTUATION.replace(text, "")

/** [text] with the shapes a scan confuses made one, so rn read for m is no edit and a different word still is. */
private fun shape(text: String): String =
    LOOKALIKES.fold(text.lowercase()) { shaped, (seen, meant) -> shaped.replace(seen, meant) }

private fun splitsWord(line: String, at: Int): Boolean =
    at in 1 until line.length && isWordPart(line[at - 1]) && isWordPart(line[at])

/** Chinese, Japanese and Thai write no spaces, so nothing there marks where a word ends. */
private fun isWordPart(char: Char): Boolean =
    (char.isLetterOrDigit() || Character.getType(char) == Character.NON_SPACING_MARK.toInt()) &&
        Character.UnicodeScript.of(char.code) !in UNSPACED_SCRIPTS

/** How many characters must be added, removed or changed to turn [a] into [b]. */
private fun distance(a: String, b: String): Int {
    var previous = IntArray(b.length + 1) { it }
    a.forEachIndexed { i, char ->
        val row = IntArray(b.length + 1)
        row[0] = i + 1
        b.forEachIndexed { j, other ->
            val change = previous[j] + if (char == other) 0 else 1
            row[j + 1] = minOf(change, previous[j + 1] + 1, row[j] + 1)
        }
        previous = row
    }
    return previous[b.length]
}

private const val MARKDOWN_MARKS = "|*#`[]()<>$~\\"
private val SPACES = Regex("""\s+""")
private val PUNCTUATION = Regex("""\p{P}""")

private val LOOKALIKES = listOf(
    "rn" to "m", "vv" to "w", "cl" to "d", "0" to "o", "1" to "l", "|" to "l", "i" to "l", "5" to "s",
    "أ" to "ا", "إ" to "ا", "آ" to "ا", "ى" to "ي", "ة" to "ه"
)

private val UNSPACED_SCRIPTS = setOf(
    Character.UnicodeScript.HAN,
    Character.UnicodeScript.HIRAGANA,
    Character.UnicodeScript.KATAKANA,
    Character.UnicodeScript.THAI,
    Character.UnicodeScript.LAO,
    Character.UnicodeScript.KHMER,
    Character.UnicodeScript.MYANMAR
)
