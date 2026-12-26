package com.skeler.scanely.core.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** What the app draws for Markdown beyond the specs' own examples, and that no text is ever lost on the way. */
class MarkdownBlocksTest {
    private fun parse(vararg lines: String) = MarkdownParser.parse(lines.joinToString("\n"))
    private fun spans(text: String) = MarkdownParser.parseInline(text)
    private fun plain(text: String) = MarkdownParser.plain(text)

    @Test
    fun `lists nest and number as they are written`() = assertEquals(
        listOf(
            MdBlock.Numbered("3.", "three", 0),
            MdBlock.Bullet("a", 2, null),
            MdBlock.Bullet("done", 4, true),
            MdBlock.Numbered("5)", "five", 0)
        ),
        parse("3. three", "   - a", "     - [x] done", "5) five")
    )

    @Test
    fun `repeated numbers count on and a gap in the page's numbers stays`() {
        assertEquals(listOf("1.", "2.", "3."), parse("1. a", "1. b", "1. c").map { (it as MdBlock.Numbered).marker })
        assertEquals(listOf("2.", "4.", "7."), parse("2. a", "4. b", "7. c").map { (it as MdBlock.Numbered).marker })
    }

    @Test
    fun `code and tables stay inside their list item and quote`() {
        assertEquals(
            listOf(
                MdBlock.Bullet("run", 0, null),
                MdBlock.InItem(MdBlock.Code("a\n  b", "sh"), 0),
                MdBlock.InItem(MdBlock.Paragraph(listOf("then")), 0)
            ),
            parse("- run", "", "  ```sh", "  a", "    b", "  ```", "", "  then")
        )
        assertEquals(
            listOf(
                MdBlock.Quote(listOf("one", "", "two"), goesOn = true),
                MdBlock.Quoted(MdBlock.Table(listOf("a", "b"), listOf(listOf("1", "2"))), goesOn = true),
                MdBlock.Quoted(MdBlock.Quote(listOf("deep")))
            ),
            parse("> one", ">", "> two", ">", "> | a | b |", "> |---|---|", "> | 1 | 2 |", ">", "> > deep")
        )
    }

    @Test
    fun `an alert is named`() =
        assertEquals(listOf(MdBlock.Quote(listOf("**Warning**", "Hot"))), parse("> [!WARNING]", "> Hot"))

    @Test
    fun `table columns keep their alignment, and single dashes are data`() {
        val table = parse("| a | b | c |", "| :- | :-: | -: |", "| - | - | - |", "|---|---|---|", "| 1 | 2 | 3 |")
            .single() as MdBlock.Table
        assertEquals(listOf(MdAlign.LEFT, MdAlign.CENTER, MdAlign.RIGHT), table.aligns)
        assertEquals(listOf(listOf("-", "-", "-"), listOf("1", "2", "3")), table.rows)
    }

    @Test
    fun `a header of dashes is still a header`() {
        assertEquals(listOf(MdBlock.Table(listOf("-", "-"), listOf(listOf("1", "2")))), parse("| - | - |", "|---|---|", "| 1 | 2 |"))
        assertEquals(listOf(MdBlock.Table(listOf("a", "b"), listOf(listOf("1", "2")))), parse("|---|---|", "| a | b |", "| 1 | 2 |"))
    }

    @Test
    fun `a definition gives its address to the text that names it`() = assertEquals(
        listOf(MdBlock.Paragraph(listOf("See [the *site*](<https://x.dev/a b>) and [Docs](</d>)."))),
        parse("See [the *site*][1] and [Docs].", "", "[1]: <https://x.dev/a b>", "[docs]: /d 'Title'")
    )

    @Test
    fun `footnotes keep their number and note`() {
        assertEquals(listOf(MdSpan("word"), MdSpan("1", superscript = true), MdSpan(".")), spans("word[^1]."))
        assertEquals("word1\n\n1 The note\n\n2 Another", MarkdownParser.toPlainText("word[^1]\n\n[^1]: The note\n[^2]: Another"))
    }

    @Test
    fun `math is told from money`() {
        assertEquals("area r² of x", plain("area \$r^2\$ of \$x\$"))
        assertEquals("α/2", plain("\\(\\alpha/2\\)"))
        listOf("\$5 and \$10", "from \$5 to 10\$ off", "US\$5/US\$6", "\$\$ high", "cost \$").forEach { assertEquals(it, plain(it)) }
        assertEquals(listOf(MdBlock.Equation("a = b\nc = d")), parse("$$ a = b", "c = d $$"))
        assertEquals(listOf(MdBlock.Equation("x^2")), parse("\\[", "x^2", "\\]"))
        assertEquals("$$50 off", MarkdownParser.toPlainText("$$50 off"))
        assertEquals("[Signature]", MarkdownParser.toPlainText("\\[Signature\\]"))
    }

    @Test
    fun `underscores, equals and html tags style text`() {
        assertEquals(listOf(MdSpan("a "), MdSpan("b", italic = true), MdSpan(" snake_case_name")), spans("a _b_ snake_case_name"))
        assertTrue(spans("==kept==").single().highlight)
        assertEquals(
            listOf(MdSpan("H"), MdSpan("2", subscript = true), MdSpan("O x"), MdSpan("2", superscript = true)),
            spans("H<sub>2</sub>O x<sup>2</sup>")
        )
        assertEquals("a\nb", plain("a<br/>b"))
        assertEquals("Name: ______ Date: ____", plain("Name: ______ Date: ____"))
        assertEquals("10~20 and 30~40", plain("10~20 and 30~40"))
    }

    @Test
    fun `only html's own names are tags`() {
        assertEquals("Dear <Name>, sign", plain("Dear <Name>, sign"))
        assertEquals(listOf(MdBlock.Paragraph(listOf("\\<Nom>"))), parse("<Nom>"))
        assertEquals("text", plain("<span style=\"color:red\">text</span><!-- hidden -->"))
    }

    @Test
    fun `an html table keeps its cells in place under merged ones`() {
        val html = "<table><tr><th colspan=\"2\">Name &amp; age</th><th>City</th></tr>" +
            "<tr><td rowspan=2>Ali</td><td>9</td><td>Fès</td></tr>\n<tr><td>10*</td><td><b>Rabat</b></td></tr></table>"
        val table = parse(html).single() as MdBlock.Table
        assertEquals(listOf("Name & age", "", "City"), table.header.map(::plain))
        assertEquals(listOf(listOf("Ali", "9", "Fès"), listOf("", "10*", "Rabat")), table.rows.map { it.map(::plain) })
    }

    @Test
    fun `html headings, lists and pictures are blocks`() {
        assertEquals(
            listOf(
                MdBlock.Heading(1, "Title"),
                MdBlock.Image("Logo", "a.png"),
                MdBlock.Paragraph(listOf("One<b>two</b>")),
                MdBlock.Numbered("1.", "x", 0),
                MdBlock.Numbered("2.", "y", 0)
            ),
            parse("<div align=\"center\"><h1>Title</h1><img src='a.png' alt=Logo>", "<p>One<b>two</b></p><ol><li>x</li><li>y</ol></div>")
        )
    }

    @Test
    fun `a picture is drawn wherever it has a line of its own`() = assertEquals(
        listOf(
            MdBlock.Image("img-0.jpeg", "img-0.jpeg"),
            MdBlock.Paragraph(listOf("Figure 1: results")),
            MdBlock.Paragraph(listOf("in ![x](y) text"))
        ),
        parse("![img-0.jpeg](img-0.jpeg)", "Figure 1: results", "", "in ![x](y) text")
    )

    @Test
    fun `bare addresses link and do not make plain text Markdown`() {
        assertEquals("https://x.dev/a_b_c", spans("(https://x.dev/a_b_c).").single { it.link != null }.link)
        assertEquals("mailto:me@x.dev", spans("Mail me@x.dev!").single { it.link != null }.link)
        assertFalse(MarkdownParser.looksLikeMarkdown("Mail me@x.dev or www.x.dev\nTotal: 5"))
        listOf("1. a", "> q", "a _b_", "Title\n===", "[a](b)", "x\$^2\$").forEach {
            assertTrue(it, MarkdownParser.looksLikeMarkdown(it))
        }
    }

    /** Whatever the camera read must read the same in the Markdown view: escape() has to cover every mark. */
    @Test
    fun `an escaped line reads back as it was`() {
        val random = Random(7)
        val pieces = "*,**,_,__,~~,~,==,=,`,```,$,$$,\\,|,[,],(,),[^1],[x]: /u,![,<,>,<b>,</b>,<br>,&amp;,&,&#65;,#,-,+,1.,:,---,===,~~~,a,b c,5,é,ع,http://x.y,www.x.y,HTTPS://x.y,m@x.y, "
            .split(',') + ","
        repeat(40_000) {
            val line = (0..random.nextInt(1, 9)).joinToString("") { pieces.random(random) }.trim().replace(Regex(" +"), " ")
            assertEquals(Markdown.escape(line), line, plain(Markdown.escape(line)))
            // Text without marks skips the parser, and must come out as if it had not.
            assertEquals(line, parseMarks(line), spans(line))
            assertEquals(Markdown.escape(line), line, MarkdownParser.toPlainText("x  \n" + Markdown.escape(line)).removePrefix("x").trim())
        }
    }

    @Test
    fun `no word of a document is lost`() {
        val random = Random(11)
        val marks = listOf("# ", "- ", "  - ", "1. ", "> ", "| ", " | ", "**", "_", "`", "\n", "\n\n", "    ", "[", "]", "(", ")", "$", "```\n", "---\n", ": ", "<b>", "<Nom>")
        repeat(20_000) { round ->
            val words = mutableListOf<String>()
            val source = buildString {
                repeat(random.nextInt(1, 14)) {
                    append(marks.random(random))
                    if (random.nextBoolean()) append("w$round$it".also(words::add))
                }
            }
            // An equation may set the letters of a word apart, as w_w12 does.
            val shown = MarkdownParser.toPlainText(source).replace(" ", "")
            val lost = words.filter { word ->
                // A link's address and a code fence's language are not shown, by any reader.
                word !in shown && "]($word" !in source.replace(Regex("[^\\w\\](]"), "") && !Regex("```[^\\n]*$word").containsMatchIn(source)
            }
            assertEquals(source, emptyList<String>(), lost)
        }
    }

    /** Text a person or a model could paste, at sizes a slow parser would hang on. */
    @Test(timeout = 20_000)
    fun `hostile input takes no more than a moment`() {
        listOf(
            "*a **a ", "[", "![", "[a](", "[a](b", "`a``", "<", "<!--", "<a b=\"", "&", "$", "$$ x\n", "\\(", "> ", "- ", "_a__",
            "<b>", "| a ", "|a|\n", "[a]: b\n", "a@", "~~a", "http://", "<table><tr><td>", "[^", "1. a\n\n", "(", "=="
        ).forEach { piece ->
            val source = piece.repeat(60_000 / piece.length)
            MarkdownParser.looksLikeMarkdown(source)
            MarkdownParser.toPlainText(source)
        }
    }
}
