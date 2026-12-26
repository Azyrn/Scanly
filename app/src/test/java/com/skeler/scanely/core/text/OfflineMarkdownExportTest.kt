package com.skeler.scanely.core.text

import com.skeler.scanely.core.pdf.wordMarkdownDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The offline engine writes its Markdown through [Markdown], which escapes every cell and line.
 * The exports have to read that back out as the preview renders it — not with the backslashes.
 */
class OfflineMarkdownExportTest {

    /** Shaped like [com.skeler.scanely.core.ocr.paddle.DocumentStructure] emits a page. */
    private val offlineMarkdown = buildString {
        append("## ").append(Markdown.escape("Invoice #42 (final)")).append("\n\n")
        append(Markdown.escape("Issued 2026-07-13")).append("  \n")
        append(Markdown.escape("- not a bullet, an OCR line")).append("\n\n")
        append(
            Markdown.table(
                listOf(
                    listOf("Item", "Cost"),
                    listOf("Pen * blue", "2"),
                    listOf("Pad | wide", "10")
                )
            )
        )
    }

    @Test
    fun `offline table exports to csv as the cells the preview shows`() {
        val csv = TextTables.toCsv(TextTables.rows(offlineMarkdown, asMarkdown = true))

        // The escaped pipe comes back as a pipe inside its own cell; only commas force quoting.
        assertEquals("Item,Cost\r\nPen * blue,2\r\nPad | wide,10\r\n", csv)
    }

    @Test
    fun `offline markdown exports to word without its escapes`() {
        val document = wordMarkdownDocument(MarkdownParser.parse(offlineMarkdown))

        assertTrue(document.contains(">Invoice #42 (final)</w:t>"))
        assertTrue(document.contains(">Pen * blue</w:t>"))
        assertTrue(document.contains("<w:tbl>"))
        // An escaped OCR line stays a line, not a Word bullet.
        assertTrue(document.contains(">- not a bullet, an OCR line</w:t>"))
        assertFalse(document.contains("\\"))
    }

    @Test
    fun `the plain view of an offline scan is not mistaken for a table`() {
        val plain = "Invoice #42\nIssued 2026-07-13\nThank you"

        assertFalse(TextTables.hasTables(plain, asMarkdown = false))
    }

    @Test
    fun `word keeps line breaks, nesting and column alignment`() {
        val document = wordMarkdownDocument(
            MarkdownParser.parse("- *one\n  two*\n\n  under\n\n> | a |\n> |--:|\n> | 1 |\n\nx<sup>2</sup>")
        )

        assertTrue(document.contains("one</w:t></w:r><w:r><w:br/></w:r><w:r><w:rPr><w:i/></w:rPr><w:t xml:space=\"preserve\">two"))
        assertTrue(document.contains("<w:ind w:left=\"720\"/></w:pPr><w:r><w:rPr></w:rPr><w:t xml:space=\"preserve\">under"))
        assertTrue(document.contains("<w:jc w:val=\"right\"/>"))
        assertTrue(document.contains("<w:vertAlign w:val=\"superscript\"/>"))
    }

    @Test
    fun `arabic text sets its bullets and bars on the right`() {
        val blocks = MarkdownParser.parse("- **عنصر**\n- item\n\n> 12 اقتباس")

        assertEquals(listOf(true, false, true), blocks.map { it.isRightToLeft() })
        val word = wordMarkdownDocument(blocks)
        assertTrue(word.contains("<w:p><w:pPr><w:bidi/></w:pPr>"))
        assertTrue(word.contains("<w:rPr><w:b/><w:bCs/><w:rtl/></w:rPr>"))
        assertTrue(word.contains("<w:pBdr><w:right "))
        assertTrue(MarkdownHtml.render("- عنصر").contains("<ul dir=\"rtl\""))
    }

    @Test
    fun `word cuts a paragraph where its direction turns`() {
        fun paragraphs(text: String) = Regex("<w:p>.*?</w:p>").findAll(wordMarkdownDocument(MarkdownParser.parse(text)))
            .map { it.value.contains("<w:bidi/>") }.toList()

        assertEquals(listOf(false, true, false), paragraphs("File  \nView  \nعنوان،  \nسطر.  \nEnd"))
        assertEquals("emphasis over the cut stays whole", listOf(false), paragraphs("*File  \nعنوان*"))
    }
}
