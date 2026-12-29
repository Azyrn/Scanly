package com.skeler.scanely.core.text

import com.skeler.scanely.core.text.code.CodeColors
import com.skeler.scanely.core.text.code.codePieces
import com.skeler.scanely.core.text.math.MathEquation
import com.skeler.scanely.core.text.math.MathMl

/** Markdown -> printable HTML: what the print dialog (and its Save-as-PDF) lays out. */
@Suppress("TooManyFunctions")
class MarkdownHtml private constructor(private val pictures: MdPictures) {

    companion object {
        /** Whoever loads the page answers for the pictures here, each by its file's name. */
        const val PICTURES = "https://pictures.invalid/"

        /** Prints the text exactly as shown in the plain view; no Markdown interpretation. */
        fun renderPlain(source: String): String =
            page("<div class=\"plain\">${escape(source)}</div>")

        /** [mathFont] gives the address of the font for equations, asked for only when there are any. */
        fun render(source: String, pictures: MdPictures = emptyMap(), mathFont: () -> String = { "" }): String {
            val writer = MarkdownHtml(pictures)
            val body = MarkdownParser.parse(source).joinToString("\n") { block -> writer.html(block) }
            val address = if ("<math" in body) mathFont() else ""
            val font = if (address.isEmpty()) "" else "@font-face { font-family: Equations; src: url($address); }"
            return page(body, font)
        }
    }

    private fun html(block: MdBlock): String = when (block) {
        is MdBlock.Heading, is MdBlock.Paragraph, is MdBlock.Quote, is MdBlock.Code, MdBlock.Divider -> prose(block)
        is MdBlock.Bullet -> bullet(block)
        is MdBlock.Numbered, is MdBlock.Table, is MdBlock.Equation, is MdBlock.Image -> structured(block)
        is MdBlock.Quoted -> "<blockquote${direction(block)}>${html(block.block)}</blockquote>"
        is MdBlock.InItem ->
            "<div${place(block, block.indent, ITEM_GUTTER_PX)}>${html(block.block)}</div>"
    }

    private fun prose(block: MdBlock): String = when (block) {
        is MdBlock.Heading -> {
            val level = block.level.coerceIn(1, 6)
            "<h$level dir=\"auto\">${inline(block.text)}</h$level>"
        }
        is MdBlock.Paragraph ->
            "<p dir=\"auto\">" + inline(block.text) + "</p>"
        is MdBlock.Quote ->
            "<blockquote dir=\"auto\">" + inline(block.text) + "</blockquote>"
        is MdBlock.Code -> "<pre>${code(block)}</pre>"
        else -> "<hr/>"
    }

    private fun structured(block: MdBlock): String = when (block) {
        is MdBlock.Numbered ->
            "<div class=\"num\"${place(block, block.indent, NUMBER_GUTTER_PX)}>" +
                "<b>${escape(block.marker)}</b> ${inline(block.text)}</div>"
        is MdBlock.Table -> table(block)
        is MdBlock.Equation ->
            equation(block)
        is MdBlock.Image ->
            picture(block)?.let { "<p>$it</p>" } ?: "<div class=\"figure\">${escape(block.label)}</div>"
        else -> ""
    }

    private fun bullet(block: MdBlock.Bullet): String {
        val box = when (block.checked) {
            true -> "&#9745; "
            false -> "&#9744; "
            null -> ""
        }
        return "<ul${place(block, block.indent, 0)}><li>$box${inline(block.text)}</li></ul>"
    }

    private fun code(block: MdBlock.Code): String =
        codePieces(block.text, block.language).joinToString("") { (text, kind) ->
            if (kind == null) escape(text) else "<span style=\"color:#${CodeColors.hex(kind)}\">${escape(text)}</span>"
        }

    /** One too long for the page is set smaller: paper does not scroll. */
    private fun equation(block: MdBlock.Equation): String {
        val equation = MathEquation.read(block.latex)
        val width = equation.picture({ it.length * LETTER_WIDTH }, isDisplay = true).width
        val fit = (PAGE_EMS / width).coerceIn(SMALLEST_FIT, 1f)
        val size = if (fit < 1f) " style=\"font-size:${fit}em\"" else ""
        return "<div class=\"equation\"$size>${MathMl.write(equation, isDisplay = true)}</div>"
    }

    private fun table(table: MdBlock.Table): String = buildString {
        append("<table><thead><tr>")
        table.header.forEachIndexed { column, cell ->
            append("<th dir=\"auto\"${align(table, column)}>${inline(cell)}</th>")
        }
        append("</tr></thead><tbody>")
        table.rows.forEach { row ->
            append("<tr>")
            table.header.indices.forEach { column ->
                append("<td dir=\"auto\"${align(table, column)}>${inline(row.getOrElse(column) { "" })}</td>")
            }
            append("</tr>")
        }
        append("</tbody></table>")
    }

    /** Null when it is not at hand, and its name is printed instead. */
    private fun picture(image: MdBlock.Image): String? = pictures[image.url]?.let { picture ->
        val width = picture.sizeIn(image).width.toInt()
        "<img src=\"$PICTURES${picture.file.name}\" alt=\"${escape(image.alt)}\" style=\"width:${width}px\"/>"
    }

    private fun inline(text: String): String =
        MarkdownParser.parseInline(text).joinToString("") { span ->
            if (span.math != null) return@joinToString MathMl.write(span.math, isDisplay = false)
            val shown = span.image?.let(::picture) ?: escape(span.text).replace("\n", "<br/>")
            val html = tags(span).fold(shown) { inner, tag -> "<$tag>$inner</$tag>" }
            if (span.link == null) html else "<a href=\"${escape(span.link)}\">$html</a>"
        }
}

private fun page(body: String, fonts: String = ""): String = """<!DOCTYPE html>
<html><head><meta charset="utf-8"/>
<meta name="viewport" content="width=device-width, initial-scale=1"/>
<style>
  $fonts
  @page { margin: 14mm; }
  body { font-family: -apple-system, Roboto, sans-serif; font-size: 12pt; line-height: 1.5; color: #111; }
  h1, h2, h3, h4, h5, h6 { margin: 14px 0 6px; }
  p { margin: 6px 0; }
  p, blockquote, .plain { unicode-bidi: plaintext; text-align: start; }
  .num { margin: 3px 0; }
  .plain { white-space: pre-wrap; }
  ul { margin: 3px 0; padding-inline-start: 18px; }
  blockquote { margin: 8px 0; padding-inline-start: 10px; border-inline-start: 3px solid #888; color: #444; font-style: italic; }
  pre { background: #f2f2f2; padding: 10px; border-radius: 6px; white-space: pre-wrap; font-size: 10pt; }
  code { background: #f2f2f2; padding: 1px 3px; border-radius: 3px; }
  table { border-collapse: collapse; width: 100%; margin: 10px 0; page-break-inside: auto; }
  th, td { border: 1px solid #555; padding: 6px 8px; text-align: start; vertical-align: top; }
  th { background: #eee; }
  tr { page-break-inside: avoid; }
  hr { border: none; border-top: 1px solid #999; margin: 12px 0; }
  math { font-family: Equations, math; font-size: 1.08em; font-style: normal; }
  .equation { text-align: center; margin: 10px 0; }
  img { max-width: 100%; max-height: 250mm; object-fit: contain; object-position: left; vertical-align: middle; }
  .figure { border: 1px dashed #999; border-radius: 6px; padding: 10px; margin: 10px 0; text-align: center; color: #666; font-style: italic; }
</style></head>
<body>
$body
</body></html>"""

private fun direction(block: MdBlock): String = if (block.isRightToLeft()) " dir=\"rtl\"" else ""

private fun place(block: MdBlock, indent: Int, gutter: Int): String =
    "${direction(block)} style=\"margin-inline-start:${indent * INDENT_PX + gutter}px\""

private const val INDENT_PX = 8

/** The width of the printed page in the size equations have on it. */
private const val PAGE_EMS = 39f
private const val SMALLEST_FIT = 0.4f
private const val LETTER_WIDTH = 0.6f
private const val NUMBER_GUTTER_PX = 16
private const val ITEM_GUTTER_PX = 18

private fun escape(text: String): String = text
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")

private fun align(table: MdBlock.Table, column: Int): String {
    val align = table.align(column)
    return if (align == MdAlign.NONE) "" else " style=\"text-align:${align.name.lowercase()}\""
}

/** The elements [span] is drawn with, innermost first. */
private fun tags(span: MdSpan): List<String> = listOfNotNull(
    "code".takeIf { span.code },
    "sup".takeIf { span.superscript },
    "sub".takeIf { span.subscript },
    "mark".takeIf { span.highlight },
    "b".takeIf { span.bold },
    "i".takeIf { span.italic },
    "s".takeIf { span.strike },
    "u".takeIf { span.underline }
)
