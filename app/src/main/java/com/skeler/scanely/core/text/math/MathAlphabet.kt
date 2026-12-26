package com.skeler.scanely.core.text.math

/** The alphabets a letter can be written in, each with a place of its own in Unicode. */
internal enum class MathAlphabet(
    private val latin: Int,
    private val greek: Int = 0,
    private val digits: Int = 0
) {
    UPRIGHT(0),
    ITALIC(0x1D434, 0x1D6E2),
    BOLD(0x1D400, 0x1D6A8, 0x1D7CE),
    BOLD_ITALIC(0x1D468, 0x1D71C, 0x1D7CE),
    SCRIPT(0x1D49C),
    BOLD_SCRIPT(0x1D4D0),
    FRAKTUR(0x1D504),
    DOUBLE(0x1D538, 0, 0x1D7D8),
    SANS(0x1D5A0),
    MONO(0x1D670, 0, 0x1D7F6);

    /** [char] in this alphabet, or as it is where the alphabet has no such letter. */
    fun of(char: Char): String {
        val place = when (char) {
            in 'A'..'Z' -> place(latin, char - 'A')
            in 'a'..'z' -> place(latin, char - 'a' + LETTERS)
            in '0'..'9' -> place(digits, char - '0')
            in GREEK_CAPITALS -> place(greek, GREEK_CAPITALS.indexOf(char))
            in GREEK_SMALL -> place(greek, GREEK_CAPITALS.length + 1 + GREEK_SMALL.indexOf(char))
            else -> 0
        }
        return if (place == 0) char.toString() else named(place)
    }

    private fun place(start: Int, index: Int): Int = if (start == 0) 0 else start + index
}

/** Letters that had a place in Unicode before the alphabets came, and kept it. */
private val EARLIER = mapOf(
    0x1D455 to "ℎ", 0x1D49D to "ℬ", 0x1D4A0 to "ℰ", 0x1D4A1 to "ℱ", 0x1D4A3 to "ℋ", 0x1D4A4 to "ℐ", 0x1D4A7 to "ℒ",
    0x1D4A8 to "ℳ", 0x1D4AD to "ℛ", 0x1D4BA to "ℯ", 0x1D4BC to "ℊ", 0x1D4C4 to "ℴ", 0x1D506 to "ℭ", 0x1D50B to "ℌ",
    0x1D50C to "ℑ", 0x1D515 to "ℜ", 0x1D51D to "ℨ", 0x1D53A to "ℂ", 0x1D53F to "ℍ", 0x1D545 to "ℕ", 0x1D547 to "ℙ",
    0x1D548 to "ℚ", 0x1D549 to "ℝ", 0x1D551 to "ℤ"
)

private fun named(place: Int): String = EARLIER[place] ?: String(Character.toChars(place))

private const val LETTERS = 26

/** In the order of Unicode's own alphabets, theta's second form included. */
private const val GREEK_CAPITALS = "ΑΒΓΔΕΖΗΘΙΚΛΜΝΞΟΠΡϴΣΤΥΦΧΨΩ"
private const val GREEK_SMALL = "αβγδεζηθικλμνξοπρςστυφχψω∂ϵϑϰϕϱϖ"

private val PLAIN: Map<String, Char> by lazy {
    MathAlphabet.entries.filter { it != MathAlphabet.UPRIGHT }.flatMap { alphabet ->
        (('A'..'Z') + ('a'..'z') + ('0'..'9') + (GREEK_CAPITALS + GREEK_SMALL).toList())
            .map { alphabet.of(it) to it }
            .filter { (styled, char) -> styled != char.toString() && !isName(styled, alphabet) }
    }.toMap()
}

/** The ordinary letter behind [symbol], as a keyboard types it. */
internal fun plainLetter(symbol: String): String = PLAIN[symbol]?.toString() ?: symbol

/** ℝ and ℕ are names of their own, and in every font. */
private fun isName(styled: String, alphabet: MathAlphabet): Boolean =
    alphabet == MathAlphabet.DOUBLE && styled.length == 1
