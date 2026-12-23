package com.skeler.scanely.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

class FoldedTextTest {
    private fun found(text: String, query: String): List<String> =
        FoldedText(text).find(FoldedText(query)).map { text.substring(it) }

    @Test
    fun `case and accents do not matter either way`() {
        assertEquals(listOf("Résumé", "RESUME"), found("Résumé, RESUME", "resume"))
        assertEquals(listOf("resume"), found("resume", "Résumé"))
        assertEquals(listOf("Re\u0301sume\u0301"), found("Re\u0301sume\u0301", "résumé"))
    }

    @Test
    fun `arabic is found without its vowel marks, hamza or tatweel`() {
        assertEquals(listOf("مُحَمَّدٌ"), found("قال مُحَمَّدٌ نعم", "محمد"))
        assertEquals(listOf("الأُسـرة"), found("الأُسـرة", "الاسره"))
        assertEquals(listOf("إلى"), found("إلى", "الي"))
    }

    @Test
    fun `a phrase is found across a line break and digits in either script`() {
        assertEquals(listOf("total\n  amount"), found("the total\n  amount due", "total amount"))
        assertEquals(listOf("١٢٣"), found("رقم ١٢٣", "123"))
    }

    @Test
    fun `joined letters from a pdf are found as they are typed`() {
        assertEquals(listOf("o\uFB03ce"), found("the o\uFB03ce", "office"))
        assertEquals(listOf("\uFB01"), found("\uFB01n", "f"))
        assertEquals(listOf("\uFEB3\uFEFC\uFEE1"), found("\uFEB3\uFEFC\uFEE1", "سلام"))
        assertEquals(listOf("\uFEFB"), found("\uFEFB", "لا"))
        assertEquals(listOf("ＡＢ１"), found("ＡＢ１", "ab1"))
        assertEquals(1, found("\uFDFA".repeat(9), "\uFDFA".repeat(9)).size)
    }

    @Test
    fun `letters that only look decomposable stay different`() {
        assertEquals(emptyList<String>(), found("мой", "мои"))
        assertEquals(emptyList<String>(), found("한국", "하"))
        assertEquals(listOf("한국"), found("한국어", "한국"))
    }

    @Test
    fun `matches do not overlap and a blank query finds nothing`() {
        assertEquals(listOf("aa", "aa"), found("aaaaa", "aa"))
        assertEquals(emptyList<String>(), found("a b", "  "))
        assertEquals(emptyList<String>(), found("", "a"))
    }
}
