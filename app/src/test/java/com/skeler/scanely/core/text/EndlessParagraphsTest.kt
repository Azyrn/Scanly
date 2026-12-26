package com.skeler.scanely.core.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EndlessParagraphsTest {
    private fun texts(source: String) =
        splitEndless(MarkdownParser.parse(source)).map { (it as MdBlock.Paragraph).text }

    @Test fun aLogComesInPiecesOfWholeLines() {
        val log = (1..3_000).joinToString("\n") { "12:00 line $it" }
        val pieces = texts(log)
        assertTrue(pieces.size > 1 && pieces.all { it.length <= 2_000 })
        assertEquals(log, pieces.joinToString("\n"))
    }

    @Test fun oneEndlessLineIsCutBetweenWordsAndNeverInsideACharacter() {
        val words = "word ".repeat(5_000).trim()
        assertEquals(words, texts(words).joinToString(""))
        assertTrue(texts(words).dropLast(1).all { it.endsWith("word ") })
        val smiles = "a" + "😀".repeat(9_000)
        assertEquals(smiles, texts(smiles).joinToString(""))
        assertTrue(texts(smiles).none { it.first().isLowSurrogate() })
    }

    @Test fun aLongParagraphStaysWhole() {
        val long = "word ".repeat(1_000).trim()
        assertEquals(listOf(long), texts(long))
    }
}
