package com.skeler.scanely.ui.components

import com.skeler.scanely.core.text.MarkdownParser
import org.junit.Assert.assertEquals
import org.junit.Test

/** Search counts a block's texts exactly as MarkdownBlock draws them, or a match would mark the wrong words. */
class FindableTextsTest {
    @Test
    fun `markdown is searched as it reads, table cells row by row`() {
        val blocks = MarkdownParser.parse(
            "# The **title**\n\nA *line*\nand another\n\n- [x] done\n\n| a | b |\n|---|---|\n| 1 | **2** |\n| 3 |\n\n---"
        )
        assertEquals(
            listOf(
                listOf("The title"),
                listOf("A line\nand another"),
                listOf("done"),
                listOf("a", "b", "1", "2", "3", ""),
                emptyList()
            ),
            findableTexts(blocks)
        )
    }
}
