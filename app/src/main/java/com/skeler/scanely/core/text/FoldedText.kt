package com.skeler.scanely.core.text

import java.text.Normalizer

/**
 * [source] as a search reads it: one case, no accents or Arabic vowel marks, one form per Arabic
 * letter that is typed several ways, Western digits, and every run of whitespace as one space, so a
 * phrase is found across a line break. [origins] maps each folded character back to the source.
 */
class FoldedText(val source: String) {
    private val folded: String
    private val origins: IntArray

    init {
        val out = StringBuilder(source.length)
        var from = IntArray(source.length + 1)
        fun add(char: Char, index: Int) {
            val plain = fold(char)
            if (plain == null || (plain == ' ' && out.endsWith(' '))) return
            // One place is always left for the end of the text.
            if (out.length + 1 == from.size) from = from.copyOf(from.size * 2)
            from[out.length] = index
            out.append(plain)
        }
        source.forEachIndexed { index, char ->
            if (isJoinedForm(char)) lettersOf(char).forEach { add(it, index) } else add(char, index)
        }
        from[out.length] = source.length
        folded = out.toString()
        origins = from.copyOf(out.length + 1)
    }

    /** Where [query] stands in [source], in order and without overlaps; nothing for a blank query. */
    fun find(query: FoldedText): List<IntRange> {
        val wanted = query.folded.trim()
        if (wanted.isEmpty()) return emptyList()
        val found = mutableListOf<IntRange>()
        var at = folded.indexOf(wanted)
        while (at >= 0) {
            val end = at + wanted.length
            // The end is where the next letter starts, which takes in marks; inside a ligature it is the same place.
            found += origins[at] until maxOf(origins[end], origins[end - 1] + 1)
            at = folded.indexOf(wanted, end)
        }
        return found
    }
}

/** Ligatures (ﬁ, ﻻ), Arabic letters in a fixed joining form and full-width Latin, as PDFs often store text. */
private fun isJoinedForm(char: Char): Boolean =
    char in '\uFB00'..'\uFB06' || char in '\uFB50'..'\uFDFF' || char in '\uFE70'..'\uFEFC' || char in '\uFF01'..'\uFF5E'

private fun lettersOf(char: Char): String =
    Normalizer.normalize(char.toString(), Normalizer.Form.NFKC).filterNot { it.isWhitespace() }

/** Null for a character a search does not see. */
private fun fold(char: Char): Char? = when {
    char.isWhitespace() || char == '\u00A0' -> ' '
    char < '\u0080' -> char.lowercaseChar()
    isUnseen(char) -> null
    else -> LETTER_FORMS[char] ?: digit(char) ?: withoutAccent(char).lowercaseChar()
}

/** Accents and Arabic vowel marks written as their own characters, tatweel, and invisible controls. */
private fun isUnseen(char: Char): Boolean =
    char in '\u0300'..'\u036F' || char in '\u0610'..'\u061A' || char in '\u064B'..'\u065F' ||
        char in '\u06D6'..'\u06ED' || char == '\u0670' || char == '\u0640' || char == '\u00AD' ||
        Character.getType(char) == Character.FORMAT.toInt()

private val LETTER_FORMS: Map<Char, Char> = mapOf(
    'أ' to 'ا', 'إ' to 'ا', 'آ' to 'ا', 'ٱ' to 'ا',
    'ى' to 'ي', 'ئ' to 'ي', 'ی' to 'ي', 'ؤ' to 'و', 'ة' to 'ه', 'ک' to 'ك',
    'ё' to 'е', 'Ё' to 'е',
    '‘' to '\'', '’' to '\'', '“' to '"', '”' to '"', '–' to '-', '—' to '-'
)

private fun digit(char: Char): Char? =
    if (char.isDigit()) '0' + Character.digit(char, DECIMAL) else null

/** Latin and Greek only: in other scripts a decomposed letter is a different letter (й) or not one (Hangul). */
private fun withoutAccent(char: Char): Char =
    if (char in '\u00C0'..'\u024F' || char in '\u0370'..'\u03FF' || char in '\u1E00'..'\u1FFF') {
        Normalizer.normalize(char.toString(), Normalizer.Form.NFD).first()
    } else {
        char
    }

private const val DECIMAL = 10
