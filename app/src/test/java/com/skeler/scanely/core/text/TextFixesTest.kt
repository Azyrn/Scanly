package com.skeler.scanely.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

class TextFixesTest {
    private fun fixed(text: String, vararg answer: String) = TextFixes.apply(text, answer.joinToString("\n"))

    @Test
    fun `lines keep their number when blank lines and pictures are left out`() {
        assertEquals("1|# Title\n4|| a | b |", TextFixes.numbered("# Title\n\n![img-0.jpeg](img-0.jpeg)\n| a | b |\n12.50"))
    }

    @Test
    fun `corrections change only their own line`() {
        val result = fixed("Tbe cat\nTbe dog", """[1, "Tbe", "The"]""")
        assertEquals("The cat\nTbe dog", result.text)
        assertEquals(listOf(TextFix(1, "Tbe", "The")), result.fixes)
    }

    @Test
    fun `an array of corrections, a code fence and a cut-off end all read`() {
        val answer = "```json\n[[1,\"brovvn\",\"brown\"], [1, \"jurnps\", \"jumps\"],\n[1, \"ov"
        assertEquals("brown fox jumps", TextFixes.apply("brovvn fox jurnps", answer).text)
    }

    @Test
    fun `split and joined words are repaired, arabic too`() {
        assertEquals("the quantity", fixed("thequantity", """[1,"thequantity","the quantity"]""").text)
        assertEquals("على القانون", fixed("على القانرن", """[1,"القانرن","القانون"]""").text)
        assertEquals("我们学习", fixed("我门学习", """[1,"我门","我们"]""").text)
    }

    @Test
    fun `a word inside another word is not touched`() {
        assertEquals("tie dietician tied", fixed("tle dietlcian tled", """[1,"tle","tie"]""", """[1,"dietlcian","dietician"]""",
            """[1,"tled","tied"]""").text)
        assertEquals("rnodern", fixed("rnodern", """[1,"rn","m"]""").text)
    }

    @Test
    fun `numbers, amounts and codes are never rewritten`() {
        listOf("1,2O0.00" to "1,200.00", "12.50" to "13.50", "AB-1O23" to "AB-1023").forEach { (from, to) ->
            val result = fixed("Total $from", """[1,"$from","$to"]""")
            assertEquals("Total $from", result.text)
            assertEquals(emptyList<TextFix>(), result.fixes)
        }
        assertEquals("hello", fixed("he11o", """[1,"he11o","hello"]""").text)
    }

    @Test
    fun `an amount, code or address inside a longer correction is kept too`() {
        listOf(
            "arnount is \$1,2O0.00" to "amount is \$1,200.00",
            "Ref ABC-1O23" to "Ref ABC-1023",
            "in lO days" to "in 10 days",
            "rnail me@acrne.com" to "mail me@acme.com"
        ).forEach { (from, to) -> assertEquals(from, fixed(from, """[1,"$from","$to"]""").text) }
        assertEquals("the quantity is 14", fixed("thequantity is 14", """[1,"thequantity is 14","the quantity is 14"]""").text)
    }

    @Test
    fun `a word inside an address or a code is left, and the same word beside it is not`() {
        val line = "Acrne: info@acrne.example, https://acrne.example, acrne-4007 by acrne"
        assertEquals(
            "Acrne: info@acrne.example, https://acrne.example, acrne-4007 by acme",
            fixed(line, """[1,"acrne","acme"]""").text
        )
        assertEquals(line, fixed(line, """[1,"acrne.example","acme.example"]""").text)
    }

    @Test
    fun `fixes reach the markdown copy, whose lines are others, and touch nothing else in it`() {
        val text = "RENTAL AGREEMENT\nThis agreernent starts\nin tbe month.\nSign tbe form\nItern\nQty"
        val markdown = "This **agreernent** starts in tbe month.\n\n- Sign tbe form\n\n| Itern | Qty |\n|---|---|"
        val fixes = listOf(TextFix(2, "agreernent", "agreement"), TextFix(3, "tbe", "the"), TextFix(5, "Itern", "Item"))
        assertEquals(
            "This **agreement** starts in the month.\n\n- Sign tbe form\n\n| Item | Qty |\n|---|---|",
            TextFixes.carryOver(fixes, text, markdown)
        )
    }

    @Test
    fun `a short word is repaired by its shape, not swapped for another`() {
        assertEquals("my car", fixed("rny car", """[1,"rny","my"]""").text)
        assertEquals("he is home", fixed("he is home", """[1,"is","at"]""").text)
        assertEquals("في البيت", fixed("في البيت", """[1,"في","من"]""").text)
    }

    @Test
    fun `a correction numbered a row off lands on the only line near it that has the word`() {
        val near = fixed("One\n\nTbe cat\nEnd", """[1,"Tbe","The"]""")
        assertEquals(FixedText("One\n\nThe cat\nEnd", listOf(TextFix(3, "Tbe", "The"))), near)
        assertEquals("Tbe a\nb\nTbe c", fixed("Tbe a\nb\nTbe c", """[2,"Tbe","The"]""").text)
        assertEquals("a\nb\nc\nTbe", fixed("a\nb\nc\nTbe", """[1,"Tbe","The"]""").text)
    }

    @Test
    fun `a damaged word quoted with a slip is still found, unless two words are as near`() {
        assertEquals("is confirmed.", fixed("is confirrned.", """[1,"confirrmed","confirmed"]""").text)
        assertEquals("tbem tbey", fixed("tbem tbey", """[1,"tbez","them"]""").text)
        assertEquals("Ref 4007", fixed("Ref 4007", """[1,"4008","four"]""").text)
    }

    @Test
    fun `of two answers for one word the first stands, and the second does not touch its repair`() {
        val twice = fixed("Tbere is", """[1,"Tbere","There"]""", """[1,"Tbere","These"]""", """[1,"Tbere","There"]""")
        assertEquals(FixedText("There is", listOf(TextFix(1, "Tbere", "There"))), twice)
    }

    @Test
    fun `slang is not written out and rules are not rewritten`() {
        assertEquals("Thx, see u", fixed("Thx, see u", """[1,"Thx","Thanks"]""", """[1,"u","you"]""").text)
        assertEquals("on 3 May. We", fixed("on 3 May. We", """[1,"May","May."]""").text)
        assertEquals("a --- b", fixed("a --- b", """[1,"---","--"]""").text)
    }

    @Test
    fun `rewriting, broken markdown and lines that do not exist are refused`() {
        val text = "The **house** is big\n| a | b |"
        val result = fixed(
            text,
            """[1,"house","apartment building"]""",
            """[1,"**house**","house"]""",
            """[2,"| a |","a"]""",
            """[1,"big","big\nand red"]""",
            """[9,"house","hause"]""",
            """[0,"house","hause"]""",
            """[1,"missing","mising"]""",
            """[1,"big",""]"""
        )
        assertEquals(FixedText(text, emptyList()), result)
    }

    @Test
    fun `nothing damaged leaves the text as it was`() {
        assertEquals(FixedText("Fine.\n", emptyList()), fixed("Fine.\n", "[]"))
    }
}
