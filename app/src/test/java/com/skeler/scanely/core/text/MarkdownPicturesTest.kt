package com.skeler.scanely.core.text

import com.skeler.scanely.core.pdf.WordPictures
import com.skeler.scanely.core.pdf.wordMarkdownDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class MarkdownPicturesTest {
    private val picture = MdPicture(File("shot"), MdPicture.Format.PNG, 200, 100)

    @Test
    fun aRowOfBadgesKeepsEachPictureAndItsLink() {
        val spans = MarkdownParser.parseInline("[![Build](b.svg)](https://ci.example) ![Docs](d.svg) text")
        assertEquals(listOf("b.svg", "d.svg"), spans.mapNotNull { it.image?.url })
        assertEquals("https://ci.example", spans.first { it.image?.url == "b.svg" }.link)
        assertEquals("[Image: Build] [Image: Docs] text", spans.joinToString("") { it.text })
    }

    @Test
    fun aPictureNeverRunsIntoTheTextBesideIt() {
        val spans = MarkdownParser.parseInline("![a](1.png)![a](2.png)after")
        assertEquals(listOf("1.png", "2.png", null), spans.map { it.image?.url })
    }

    @Test
    fun htmlPicturesKeepTheirSizeWhereverTheyStand() {
        val alone = MarkdownParser.parse("<p align=\"center\"><img src=\"logo.png\" width=\"120\" alt=\"Logo\"></p>")
        assertEquals(listOf(MdBlock.Image("Logo", "logo.png", width = 120)), alone.map { it.unwrapped() })
        val row = MarkdownParser.parse("<p><img src=\"a.png\"> <img src=\"b.png\" height=\"20px\"/></p>").single().unwrapped()
        val images = picturesIn((row as MdBlock.Paragraph).text)
        assertEquals(listOf(MdBlock.Image("", "a.png"), MdBlock.Image("", "b.png", height = 20)), images)
    }

    @Test
    fun everyPictureOfADocumentIsFoundOnce() {
        val source = """
            # ![logo](logo.png) Title

            ![one](one.png)

            - item ![two](two.png)

            > quoted ![three](three.png)

            | A | B |
            | --- | --- |
            | ![four](four.png) | <img src="five.png"> |

            ![one again](one.png)

            `![code](not.png)`
        """.trimIndent()
        assertEquals(
            listOf("logo.png", "one.png", "two.png", "three.png", "four.png", "five.png"),
            pictureAddresses(MarkdownParser.parse(source))
        )
    }

    @Test
    fun aPictureKeepsItsProportions() {
        assertEquals(MdSize(200f, 100f), picture.sizeIn(MdBlock.Image("", "a")))
        assertEquals(MdSize(50f, 25f), picture.sizeIn(MdBlock.Image("", "a", width = 50)))
        assertEquals(MdSize(40f, 20f), picture.sizeIn(MdBlock.Image("", "a", height = 20)))
        assertEquals(MdSize(100f, 50f), MdSize(200f, 100f).within(100f))
        assertEquals(MdSize(200f, 100f), MdSize(200f, 100f).within(500f, 500f))
    }

    @Test
    fun printShowsThePicturesThereAreAndNamesTheOthers() {
        val html = MarkdownHtml.render("![A \"b\"](a.png)\n\nin ![c](c.png) line ![a](a.png)", mapOf("a.png" to picture))
        assertEquals(2, Regex("<img src=\"${MarkdownHtml.PICTURES}shot\"").findAll(html).count())
        assertTrue(html.contains("[Image: c]"))
        assertFalse(html.contains("a.png"))
    }

    @Test
    fun wordKeepsEachPictureOnce() {
        val source = "![a](a.png)\n\n[![a](a.png)](https://x.example) and ![b](b.png)\n\n| h |\n| --- |\n| ![a](a.png) |"
        val pictures = WordPictures(mapOf("a.png" to picture))
        val document = wordMarkdownDocument(MarkdownParser.parse(source), pictures)
        assertEquals(listOf("media/image1.png"), pictures.targets)
        assertEquals(3, Regex("r:embed=\"rId1\"").findAll(document).count())
        assertTrue(document.contains("[Image: b]"))
        // Word refuses a file with a namespace missing.
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(document.byteInputStream())
    }
}
