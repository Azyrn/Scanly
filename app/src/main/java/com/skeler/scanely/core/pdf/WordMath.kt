/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
@file:Suppress("TooManyFunctions")

package com.skeler.scanely.core.pdf

import com.skeler.scanely.core.text.math.BRACES
import com.skeler.scanely.core.text.math.GridKind
import com.skeler.scanely.core.text.math.MathAlphabet
import com.skeler.scanely.core.text.math.MathEquation
import com.skeler.scanely.core.text.math.MathFrame
import com.skeler.scanely.core.text.math.MathKind
import com.skeler.scanely.core.text.math.MathNode
import com.skeler.scanely.core.text.math.plainLetter

internal const val WORD_MATH_NAMESPACE = "http://schemas.openxmlformats.org/officeDocument/2006/math"

/** [equation] as Word's own equation, which can be edited there. */
internal fun wordMath(equation: MathEquation): String = "<m:oMath>${math(equation.node)}</m:oMath>"

private fun math(node: MathNode): String = when (node) {
    is MathNode.Row -> row(node.items)
    is MathNode.Symbol -> symbol(node)
    is MathNode.Words -> mathRun(node.text, NORMAL_TEXT)
    is MathNode.Operator -> mathRun(node.text, isUpright = true)
    is MathNode.Scripts -> scripts(node)
    is MathNode.Space -> mathRun(spaces(node.ems), isUpright = true)
    is MathNode.Fraction -> fraction(node)
    else -> structure(node)
}

private fun structure(node: MathNode): String = when (node) {
    is MathNode.Root -> root(node)
    is MathNode.Fenced -> fenced(node.marks, node.parts)
    is MathNode.Bracket -> mathRun(node.text, isUpright = true)
    is MathNode.Grid -> grid(node)
    is MathNode.Leveled -> math(node.body)
    is MathNode.Classed -> math(node.body)
    else -> decoration(node)
}

private fun decoration(node: MathNode): String = when (node) {
    is MathNode.Accent -> accent(node)
    is MathNode.Lined -> {
        val side = if (node.isUnder) "bot" else "top"
        "<m:bar><m:barPr><m:pos m:val=\"$side\"/></m:barPr>${part("e", node.body)}</m:bar>"
    }
    is MathNode.Stack -> limits(math(node.base), node.below, node.above)
    is MathNode.LongArrow -> limits(mathRun(node.text, isUpright = true), node.below, node.above)
    is MathNode.Framed -> framed(node)
    else -> ""
}

/** A sum or an integral takes what follows it as its own, up to the next sign between two sides. */
private fun row(items: List<MathNode>): String = buildString {
    var index = 0
    while (index < items.size) {
        val item = items[index++]
        if (sign(item) == null) {
            append(math(item))
        } else {
            val from = index
            while (index < items.size && !endsSum(items[index])) index++
            append(sum(item, items.subList(from, index)))
        }
    }
}

private fun sign(node: MathNode): MathNode.Operator? =
    ((node as? MathNode.Scripts)?.base ?: node).let { it as? MathNode.Operator }?.takeIf { it.isSign }

private fun endsSum(node: MathNode): Boolean =
    node is MathNode.Symbol && (node.kind == MathKind.RELATION || node.text in PLUS_MINUS)

private val PLUS_MINUS = setOf("+", "−", "±")

private fun sum(node: MathNode, body: List<MathNode>): String {
    val operator = sign(node) ?: return math(node)
    val scripts = node as? MathNode.Scripts
    val place = if (operator.limits) "undOvr" else "subSup"
    val hidden = (if (scripts?.below == null) "<m:subHide m:val=\"1\"/>" else "") +
        (if (scripts?.above == null) "<m:supHide m:val=\"1\"/>" else "")
    return "<m:nary><m:naryPr><m:chr m:val=\"${operator.text}\"/><m:limLoc m:val=\"$place\"/>$hidden</m:naryPr>" +
        part("sub", scripts?.below) + part("sup", scripts?.above) + "<m:e>${row(body)}</m:e></m:nary>"
}

private fun part(name: String, node: MathNode?): String = "<m:$name>${node?.let(::math).orEmpty()}</m:$name>"

private fun symbol(node: MathNode.Symbol): String {
    // Word slants a letter by itself, and knows the other alphabets by their own characters.
    val plain = plainLetter(node.text)
    val isSlanted = plain != node.text && node.text in SLANTED
    return mathRun(if (isSlanted) plain else node.text, isUpright = !isSlanted)
}

private val SLANTED: Set<String> by lazy {
    (('A'..'Z') + ('a'..'z') + "αβγδεζηθικλμνξοπρςστυφχψω∂ϵϑϰϕϱϖ".toList())
        .mapTo(HashSet()) { MathAlphabet.ITALIC.of(it) }
}

private fun mathRun(text: String, isUpright: Boolean): String =
    mathRun(text, if (isUpright) "<m:rPr><m:sty m:val=\"p\"/></m:rPr>" else "")

/** Words among the signs, spaced as words are. */
private const val NORMAL_TEXT = "<m:rPr><m:nor/></m:rPr>"

private fun mathRun(text: String, style: String): String {
    if (text.isEmpty()) return ""
    return "<m:r>$style<w:rPr><w:rFonts w:ascii=\"Cambria Math\" w:hAnsi=\"Cambria Math\"/></w:rPr>" +
        "<m:t xml:space=\"preserve\">${escapeXml(text)}</m:t></m:r>"
}

private fun spaces(ems: Float): String = when {
    ems >= WIDE_SPACE -> "\u2003".repeat(ems.toInt().coerceIn(1, MAX_SPACES))
    ems >= WORD_SPACE -> " "
    ems > 0f -> "\u2009"
    else -> ""
}

private const val NOTHING = "\u200B"
private const val WIDE_SPACE = 1f
private const val WORD_SPACE = 0.24f
private const val MAX_SPACES = 6

@Suppress("CyclomaticComplexMethod")
private fun scripts(node: MathNode.Scripts): String {
    val base = node.base
    val isOver = when (base) {
        is MathNode.Operator -> base.isSign || base.limits
        is MathNode.Classed -> base.kind == MathKind.OPERATOR
        is MathNode.Accent -> base.mark in BRACES
        else -> false
    }
    return when {
        sign(node) != null -> sum(node, emptyList())
        isOver -> limits(math(base), node.below, node.above)
        node.below == null -> "<m:sSup>${part("e", base)}${part("sup", node.above)}</m:sSup>"
        node.above == null -> "<m:sSub>${part("e", base)}${part("sub", node.below)}</m:sSub>"
        else -> "<m:sSubSup>${part("e", base)}${part("sub", node.below)}${part("sup", node.above)}</m:sSubSup>"
    }
}

private fun limits(base: String, below: MathNode?, above: MathNode?): String {
    val lower = if (below == null) base else "<m:limLow><m:e>$base</m:e>${part("lim", below)}</m:limLow>"
    return if (above == null) lower else "<m:limUpp><m:e>$lower</m:e>${part("lim", above)}</m:limUpp>"
}

private fun fraction(node: MathNode.Fraction): String {
    val form = if (node.hasRule) "" else "<m:fPr><m:type m:val=\"noBar\"/></m:fPr>"
    return "<m:f>$form${part("num", node.top)}${part("den", node.bottom)}</m:f>"
}

private fun root(node: MathNode.Root): String {
    val hidden = if (node.degree == null) "<m:radPr><m:degHide m:val=\"1\"/></m:radPr>" else ""
    return "<m:rad>$hidden${part("deg", node.degree)}${part("e", node.body)}</m:rad>"
}

/** Word has one kind of bar between the parts, which is all that LaTeX's `\middle` is used for. */
private fun fenced(marks: List<String>, parts: List<MathNode>): String {
    val between = if (marks.size > 2) "<m:sepChr m:val=\"${escapeXml(marks[1])}\"/>" else ""
    val open = "<m:begChr m:val=\"${escapeXml(marks.first())}\"/>"
    val close = "<m:endChr m:val=\"${escapeXml(marks.last())}\"/>"
    return "<m:d><m:dPr>$open$between$close<m:grow/></m:dPr>${parts.joinToString("") { part("e", it) }}</m:d>"
}

private fun accent(node: MathNode.Accent): String {
    val body = part("e", node.body)
    val over = node.mark[0] !in ACCENTS
    if (!over) return "<m:acc><m:accPr><m:chr m:val=\"${node.mark}\"/></m:accPr>$body</m:acc>"
    val place = if (node.isUnder) "bot" else "top"
    val other = if (node.isUnder) "top" else "bot"
    return "<m:groupChr><m:groupChrPr><m:chr m:val=\"${node.mark}\"/><m:pos m:val=\"$place\"/>" +
        "<m:vertJc m:val=\"$other\"/></m:groupChrPr>$body</m:groupChr>"
}

private val ACCENTS = ('\u0300'..'\u036F') + ('\u20D0'..'\u20EF')

private fun framed(node: MathNode.Framed): String = when (node.frame) {
    MathFrame.BOX -> "<m:borderBox>${part("e", node.body)}</m:borderBox>"
    MathFrame.HIDDEN -> "<m:phant><m:phantPr><m:show m:val=\"0\"/></m:phantPr>${part("e", node.body)}</m:phant>"
    MathFrame.STRIKE ->
        "<m:borderBox><m:borderBoxPr>" +
            listOf(
                "hideTop",
                "hideBot",
                "hideLeft",
                "hideRight",
                "strikeBLTR"
            ).joinToString("") { "<m:$it m:val=\"1\"/>" } +
            "</m:borderBoxPr>${part("e", node.body)}</m:borderBox>"
}

@Suppress("CyclomaticComplexMethod")
private fun grid(node: MathNode.Grid): String {
    val columns = node.rows.maxOfOrNull { it.size } ?: return ""
    val isLines = node.form.kind == GridKind.LINES
    if (isLines && columns == 1) return "<m:eqArr>${node.rows.joinToString("") { part("e", it.first()) }}</m:eqArr>"
    val aligns = (0 until columns).joinToString("") { column ->
        val side = when (node.form.align(column)) {
            'l' -> "left"
            'r' -> "right"
            else -> "center"
        }
        "<m:mc><m:mcPr><m:count m:val=\"1\"/><m:mcJc m:val=\"$side\"/></m:mcPr></m:mc>"
    }
    val rows = node.rows.joinToString("") { cells ->
        (0 until columns).joinToString("", "<m:mr>", "</m:mr>") { column ->
            // The = that a cell starts with stands between two sides, though the first is in another cell.
            val before = if (isLines && column > 0) mathRun(NOTHING, NORMAL_TEXT) else ""
            "<m:e>$before${cells.getOrNull(column)?.let(::math).orEmpty()}</m:e>"
        }
    }
    // Word would line equations up at an & as well, but other readers print it.
    val gap = if (isLines) "<m:cGpRule m:val=\"3\"/><m:cGp m:val=\"0\"/>" else ""
    return "<m:m><m:mPr><m:plcHide m:val=\"1\"/>$gap<m:mcs>$aligns</m:mcs></m:mPr>$rows</m:m>"
}
