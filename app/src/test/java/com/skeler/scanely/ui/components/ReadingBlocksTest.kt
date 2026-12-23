package com.skeler.scanely.ui.components

import com.skeler.scanely.core.text.MarkdownParser
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingBlocksTest {
    private fun read(markdown: String) =
        readingBlocks(MarkdownParser.toPlainText(markdown), markdownHeadings(markdown))

    @Test fun `a heading keeps its level in the plain view`() = assertEquals(
        listOf(ReadingBlock("Maroc", 1), ReadingBlock("Le Maroc est un pays."), ReadingBlock("Histoire", 2)),
        read("# **Maroc**\n\nLe Maroc est un pays.\n\n## Histoire")
    )

    @Test fun `a heading right after a list stands alone`() = assertEquals(
        listOf(ReadingBlock("• one\n• two"), ReadingBlock("Next", 2), ReadingBlock("Body")),
        read("- one\n- two\n## Next\n\nBody")
    )

    @Test fun `text without headings is split at blank lines only`() = assertEquals(
        listOf(ReadingBlock("a\nb"), ReadingBlock("c")),
        readingBlocks("a\nb\n\n \nc\n", emptyMap())
    )

    @Test fun `empty text is one empty block`() =
        assertEquals(listOf(ReadingBlock("")), readingBlocks("", emptyMap()))
}
