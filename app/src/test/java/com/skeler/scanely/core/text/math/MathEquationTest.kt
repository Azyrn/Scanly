package com.skeler.scanely.core.text.math

import com.skeler.scanely.core.pdf.wordMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import kotlin.random.Random
import org.xml.sax.InputSource

class MathEquationTest {
    private val widths = MathWidths { it.length * 0.5f }

    private fun picture(latex: String, isDisplay: Boolean = true) =
        MathEquation.read(latex).picture(widths, isDisplay)

    private fun letters(latex: String): String =
        picture(latex).marks.joinToString("") { (it as? MathMark.Glyphs)?.text ?: (it as? MathMark.Writing)?.text ?: "" }

    @Test
    fun `equations read as a line of text`() {
        mapOf(
            "E = mc^2" to "E = mc²",
            "x = \\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}" to "x = (-b ± √(b² - 4ac))/2a",
            "\\int_0^1 f(x)\\,dx" to "∫₀¹ f(x) dx",
            "\\ce{2H2 + O2 -> 2H2O}" to "2H₂ + O₂ → 2H₂O",
            "\\alpha \\le \\beta" to "α ≤ β",
            "p = 1.25" to "p = 1.25"
        ).forEach { (latex, text) -> assertEquals(latex, text.squeezed(), MathEquation.read(latex).text.squeezed()) }
    }

    private fun String.squeezed() = replace(" ", "")

    @Test
    fun `a fraction has its parts over and under a line`() {
        val marks = picture("\\frac{a}{b}").marks
        val rule = marks.filterIsInstance<MathMark.Rule>().single()
        val (top, bottom) = marks.filterIsInstance<MathMark.Glyphs>()
        assertTrue(top.y < rule.y && rule.y < bottom.y)
        assertTrue(abs((rule.x + rule.width / 2) - picture("\\frac{a}{b}").width / 2) < 0.01f)
    }

    @Test
    fun `scripts are smaller, raised and lowered`() {
        val (base, below, above) = picture("x_i^2").marks.filterIsInstance<MathMark.Glyphs>().sortedByDescending { it.size }
            .let { glyphs -> listOf(glyphs[0]) + glyphs.drop(1).sortedByDescending { it.y } }
        assertTrue(above.y < base.y && base.y < below.y)
        assertTrue(above.size < base.size)
    }

    @Test
    fun `brackets, roots and matrices are as tall as what is in them`() {
        val fraction = picture("\\frac{a}{b}").height
        assertTrue(picture("\\left(\\frac{a}{b}\\right)").height >= fraction * 0.9f)
        assertTrue(picture("\\sqrt{\\frac{a}{b}}").height > fraction)
        assertTrue(picture("\\begin{pmatrix}a\\\\b\\\\c\\end{pmatrix}").height > 3f)
    }

    @Test
    fun `a point between figures has no space after it`() {
        val whole = picture("1.25").width
        assertEquals(picture("1").width * 3 + picture(".").width, whole, 0.01f)
    }

    @Test
    fun `text that is as good without a drawing is left alone`() {
        listOf("12\\%", "45^\\circ", "= 5", "3 \\times 4").forEach { assertFalse(it, MathEquation.read(it).needsDrawing) }
        listOf("x", "\\frac{1}{2}", "\\sqrt{2}", "2^{10x}").forEach { assertTrue(it, MathEquation.read(it).needsDrawing) }
    }

    @Test
    fun `a long equation in a line is cut after its signs`() {
        val equation = MathEquation.read("f(x) = a_0 + a_1 x + a_2 x^2 + a_3 x^3 + a_4 x^4")
        val pieces = equation.pieces(widths, widest = 5f)
        assertEquals(6, pieces.size)
        assertEquals(equation.text, pieces.joinToString(" ") { it.text })
        assertEquals(1, equation.pieces(widths, widest = 100f).size)
    }

    @Test
    fun `what it does not know keeps its name`() {
        assertTrue("unknowncmd" in letters("\\unknowncmd{x}"))
        assertTrue("unknowncmd" in MathEquation.read("\\unknowncmd{x}").text)
    }

    /** Broken LaTeX is what a scan often gives: it must be drawn, exported and never fail. */
    @Test(timeout = 60_000)
    fun `any text can be drawn and exported`() {
        val random = Random(5)
        val pieces = listOf(
            "\\frac", "{", "}", "^", "_", "\\sqrt", "[", "]", "\\left(", "\\right)", "\\begin{matrix}", "\\end{matrix}", "&", "\\\\",
            "\\sum", "\\int", "x", "12", ".5", " ", "\\alpha", "\\hat", "\\text{", "\\ce{", "H2O", "->", "\\overbrace", "\\limits",
            "'", "\\middle|", "\\begin{cases}", "\\end{cases}", "\\mathbf", "\\", "$", "%", "é", "س", "😀", "\\over", "\\not", "<", "\"",
            "\\tag{1}", "\\color{red}", "\\substack{", "\\operatorname{", "\\rule{1em}{2em}", "\\cancel", "~", "\u0000", "\u0007", "\\hline", "\\xrightarrow"
        )
        repeat(30_000) {
            val latex = buildString { repeat(random.nextInt(1, 14)) { append(pieces.random(random)) } }
            val equation = MathEquation.read(latex)
            listOf(true, false).forEach { isDisplay ->
                val picture = equation.picture(widths, isDisplay)
                assertTrue(latex, picture.width.isFinite() && picture.ascent.isFinite() && picture.descent.isFinite())
                picture.marks.filterIsInstance<MathMark.Glyphs>().forEach { mark ->
                    mark.text.codePoints().forEach { code ->
                        assertTrue(latex, MathFont.glyph(String(Character.toChars(code))) != null)
                    }
                }
            }
            assertEquals(latex, equation.text, equation.pieces(widths, 2f).joinToString(" ") { it.text })
            assertWellFormed(latex, MathMl.write(equation, isDisplay = true))
            assertWellFormed(latex, wordMath(equation))
        }
    }

    private fun assertWellFormed(latex: String, xml: String) {
        val root = "<r xmlns:m=\"m\" xmlns:w=\"w\">$xml</r>"
        runCatching { builder.parse(InputSource(StringReader(root))) }
            .onFailure { throw AssertionError("$latex: ${it.message}\n$xml") }
    }

    private val builder = DocumentBuilderFactory.newInstance().newDocumentBuilder().apply { setErrorHandler(null) }

    @Test(timeout = 20_000)
    fun `hostile equations take no more than a moment`() {
        listOf(
            "{", "\\frac{", "\\sqrt", "x^", "x_{", "\\left(", "\\begin{matrix}", "\\\\", "&", "a", "\\hat", "\\over", "\\text{", "\\ce{",
            "\\frac{a}{b}", "x^{x_", "\\begin{cases}a&b\\\\", "'", "\\left(x\\right)", "\\not", "\\", "\\middle|"
        ).forEach { piece ->
            val equation = MathEquation.read(piece.repeat(20_000 / piece.length))
            equation.picture(widths, isDisplay = true)
            equation.text
            equation.pieces(widths, 5f)
            MathMl.write(equation, isDisplay = true)
            wordMath(equation)
        }
    }
}
