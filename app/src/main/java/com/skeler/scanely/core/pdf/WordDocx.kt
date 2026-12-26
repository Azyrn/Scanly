/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdf

import com.skeler.scanely.core.text.MarkdownParser
import com.skeler.scanely.core.text.MdSpan
import com.skeler.scanely.core.text.readsRightToLeft
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// The OOXML parts of the .docx files the exports write.

/** A quarter inch, Word's default list indent step, in twentieths of a point. */
private const val TWIPS_PER_INDENT_LEVEL = 360

internal fun ZipOutputStream.writeText(path: String, content: String) {
    putNextEntry(ZipEntry(path))
    write(content.toByteArray(Charsets.UTF_8))
    closeEntry()
}

internal const val WORD_CONTENT_TYPES = """<?xml version="1.0" encoding="UTF-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Default Extension="jpg" ContentType="image/jpeg"/>
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
</Types>"""

internal const val PACKAGE_RELATIONSHIPS = """<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""

internal fun wordRelationships(pageCount: Int): String = buildString {
    append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
    append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
    repeat(pageCount) { index ->
        append(
            "<Relationship Id=\"rId${index + 1}\"" +
                " Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\"" +
                " Target=\"media/image${index + 1}.jpg\"/>"
        )
    }
    append("</Relationships>")
}

/** One image per page; [sizes] are each image's width and height in pixels. */
internal fun wordDocument(sizes: List<Pair<Int, Int>>): String = buildString {
    append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
    append(
        "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"" +
            " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"" +
            " xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\"" +
            " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"" +
            " xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><w:body>"
    )
    sizes.forEachIndexed { index, (width, height) ->
        val (cx, cy) = wordImageExtent(width, height)
        val id = index + 1
        append(
            "<w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">" +
                "<wp:extent cx=\"$cx\" cy=\"$cy\"/><wp:docPr id=\"$id\" name=\"Scan $id\"/><a:graphic>" +
                "<a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic>" +
                "<pic:nvPicPr><pic:cNvPr id=\"0\" name=\"Scan $id\"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill>" +
                "<a:blip r:embed=\"rId$id\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr>" +
                "<a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>" +
                "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData>" +
                "</a:graphic></wp:inline></w:drawing></w:r></w:p>"
        )
        if (index != sizes.lastIndex) append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
    }
    append(
        "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>" +
            "<w:pgMar w:top=\"720\" w:right=\"720\" w:bottom=\"720\" w:left=\"720\"/></w:sectPr></w:body>" +
            "</w:document>"
    )
}

internal fun wordTextDocument(text: String): String = buildString {
    append(WORD_TEXT_HEADER)
    text.lineSequence().forEach { line ->
        append("<w:p><w:r><w:t xml:space=\"preserve\">")
        append(escapeXml(line))
        append("</w:t></w:r></w:p>")
    }
    append(WORD_TEXT_FOOTER)
}

/** [border] is a border or a fill; the schema has every property in this order. */
internal fun wordParagraph(
    runs: String,
    indent: String = "",
    border: String = "",
    align: String = "",
    isRightToLeft: Boolean = false
): String {
    val paragraphProperties = border + (if (isRightToLeft) "<w:bidi/>" else "") + indent + align
    val prefix = if (paragraphProperties.isEmpty()) "" else "<w:pPr>$paragraphProperties</w:pPr>"
    return "<w:p>$prefix$runs</w:p>"
}

internal fun wordIndent(level: Int): String =
    if (level <= 0) "" else "<w:ind w:left=\"${level * TWIPS_PER_INDENT_LEVEL}\"/>"

/** The text's inline emphasis, carried over as Word run properties, and its line breaks. */
internal fun wordRuns(
    text: String,
    bold: Boolean = false,
    italic: Boolean = false,
    size: Int = 0
): String = MarkdownParser.parseInline(text).joinToString("") { span: MdSpan ->
    if (span.math != null) return@joinToString wordMath(span.math)
    span.text.split('\n').joinToString(WORD_LINE_BREAK) { line ->
        wordRun(
            text = line,
            bold = bold || span.bold,
            italic = italic || span.italic,
            strike = span.strike,
            underline = span.underline || span.link != null,
            mono = span.code,
            size = size,
            highlight = span.highlight,
            position = wordPosition(span)
        )
    }
}

private fun wordPosition(span: MdSpan): String = when {
    span.superscript -> "superscript"
    span.subscript -> "subscript"
    else -> ""
}

/** Arabic and Hebrew letters take their style from its "complex script" twin. */
private fun styleTags(name: String, isRightToLeft: Boolean): String =
    if (isRightToLeft) "<w:$name/><w:${name}Cs/>" else "<w:$name/>"

private fun wordMarks(highlight: Boolean, underline: Boolean, position: String): String = buildString {
    if (highlight) append("<w:highlight w:val=\"yellow\"/>")
    if (underline) append("<w:u w:val=\"single\"/>")
    if (position.isNotEmpty()) append("<w:vertAlign w:val=\"$position\"/>")
}

internal fun wordRun(
    text: String,
    bold: Boolean = false,
    italic: Boolean = false,
    strike: Boolean = false,
    underline: Boolean = false,
    mono: Boolean = false,
    size: Int = 0,
    highlight: Boolean = false,
    position: String = "",
    color: String = ""
): String = buildString {
    append("<w:r><w:rPr>")
    val rtl = readsRightToLeft(text)
    if (mono) append("<w:rFonts w:ascii=\"Consolas\" w:hAnsi=\"Consolas\"/>")
    if (bold) append(styleTags("b", rtl))
    if (italic) append(styleTags("i", rtl))
    if (strike) append("<w:strike/>")
    if (color.isNotEmpty()) append("<w:color w:val=\"$color\"/>")
    if (size > 0) append("<w:sz w:val=\"$size\"/><w:szCs w:val=\"$size\"/>")
    append(wordMarks(highlight, underline, position))
    if (rtl) append("<w:rtl/>")
    append("</w:rPr><w:t xml:space=\"preserve\">")
    append(escapeXml(text))
    append("</w:t></w:r>")
}

internal const val WORD_TEXT_HEADER =
    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
        "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" " +
        "xmlns:m=\"$WORD_MATH_NAMESPACE\"><w:body>"

/**
 * `w:br` is a *run* element. Emitted as a direct child of `w:p` it is invalid, and readers drop
 * it — which is how three labelled lines exported as one run-on `Client: …Date: …Project: …`.
 */
internal const val WORD_LINE_BREAK = "<w:r><w:br/></w:r>"

internal const val PLAIN_FILL_HEX = "EEEEEE"

/** Page width less both margins, from [WORD_TEXT_FOOTER]'s `w:pgSz` and `w:pgMar`. */
internal const val WORD_CONTENT_TWIPS = 11906 - 2 * 720

internal const val WORD_TEXT_FOOTER =
    "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>" +
        "<w:pgMar w:top=\"720\" w:right=\"720\" w:bottom=\"720\" w:left=\"720\"/></w:sectPr></w:body></w:document>"

private val XML_ESCAPES = mapOf('&' to "&amp;", '<' to "&lt;", '>' to "&gt;", '"' to "&quot;", '\'' to "&apos;")

internal fun escapeXml(value: String): String = buildString(value.length) {
    value.forEach { character ->
        // Control characters are illegal in XML 1.0; Word rejects the whole file as corrupt.
        if (character < ' ' && character != '\t') return@forEach
        val escaped = XML_ESCAPES[character]
        if (escaped != null) append(escaped) else append(character)
    }
}

private fun wordImageExtent(width: Int, height: Int): Pair<Long, Long> {
    val pageWidth = 5_943_600L // A4 width minus 0.5in margins, in EMUs.
    val pageHeight = 8_229_600L // A4 height minus 0.5in margins, in EMUs.
    return if (width.toLong() * pageHeight > height.toLong() * pageWidth) {
        pageWidth to (pageWidth * height / width)
    } else {
        (pageHeight * width / height) to pageHeight
    }
}
