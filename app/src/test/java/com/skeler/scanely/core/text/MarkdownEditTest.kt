package com.skeler.scanely.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownEditTest {

    @Test
    fun `headers and footers between pages go back where they stood`() {
        val text = "ACME LTD\nFirst page ends\nhere.\nConfidential draft\nACME LTD\nSecond page."
        assertEquals(
            "ACME LTD\nFirst page stops here.\nConfidential draft\nACME LTD\n\nSecond page.",
            plainTextAfterEdit(text, "First page ends here.\n\nSecond page.", "First page stops here.\n\nSecond page.")
        )
    }

    @Test
    fun `what the edit deletes stays deleted`() {
        assertEquals(
            "TITLE\nOne line.",
            plainTextAfterEdit("TITLE\nOne line.\nTwo lines.", "One line.\n\nTwo lines.", "One line.")
        )
    }

    @Test
    fun `table rows read in another order are not taken for lines the Markdown left out`() {
        val markdown = "| Item | Price |\n|---|---|\n| Garden tools | 45.00 |\n| Hose | 20.00 |"
        assertEquals(
            MarkdownParser.toPlainText(markdown.replace("20.00", "25.00")),
            plainTextAfterEdit("Item Price\nGarden 45.00\ntools Hose\n20.00", markdown, markdown.replace("20.00", "25.00"))
        )
    }
}
