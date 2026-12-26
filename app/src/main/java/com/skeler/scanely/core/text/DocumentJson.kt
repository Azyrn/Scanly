package com.skeler.scanely.core.text

import org.json.JSONArray
import org.json.JSONObject

/**
 * The scan as data: one JSON element per Markdown block, each carrying its type (heading,
 * paragraph, table, equation, image, …), so other tools can consume the document without
 * re-parsing Markdown. This is what the JSON view shows and the JSON export writes.
 */
object DocumentJson {

    fun fromMarkdown(source: String): String {
        val blocks = MarkdownParser.parse(source)
        val elements = JSONArray()
        blocks.forEachIndexed { index, block -> elements.put(element(index, block)) }

        val plain = MarkdownParser.toPlainText(source)
        return JSONObject()
            .put("format", "scanly.document.v1")
            .put(
                "stats",
                JSONObject()
                    .put("elements", blocks.size)
                    .put("words", plain.split(WHITESPACE).count { it.isNotBlank() })
                    .put("characters", plain.length)
            )
            .put("elements", elements)
            .toString(INDENT_SPACES)
    }

    private fun element(index: Int, block: MdBlock): JSONObject {
        val json = JSONObject().put("index", index)
        when (block) {
            is MdBlock.Heading, is MdBlock.Paragraph, is MdBlock.Quote, is MdBlock.Code, MdBlock.Divider ->
                putProse(json, block)
            is MdBlock.Bullet, is MdBlock.Numbered -> putListItem(json, block)
            is MdBlock.Table, is MdBlock.Equation, is MdBlock.Image -> putStructured(json, block)
            is MdBlock.Quoted -> return element(index, block.block).put("quoted", true)
            is MdBlock.InItem -> return element(index, block.block).put("in_item", true).put("indent", block.indent)
        }
        return json
    }

    /** Headings, paragraphs, quotes, code and dividers. */
    private fun putProse(json: JSONObject, block: MdBlock) {
        when (block) {
            is MdBlock.Heading ->
                json
                    .put("type", "heading")
                    .put("level", block.level)
                    .put("text", MarkdownParser.plain(block.text))

            is MdBlock.Paragraph ->
                json
                    .put("type", "paragraph")
                    .put("text", MarkdownParser.plain(block.text))

            is MdBlock.Quote ->
                json
                    .put("type", "quote")
                    .put("text", MarkdownParser.plain(block.text))

            is MdBlock.Code ->
                json
                    .put("type", "code")
                    .put("text", block.text)
                    .apply { if (block.language.isNotEmpty()) put("language", block.language) }

            MdBlock.Divider -> json.put("type", "divider")

            else -> Unit
        }
    }

    /** Bullets, checkboxes and numbered items. */
    private fun putListItem(json: JSONObject, block: MdBlock) {
        when (block) {
            is MdBlock.Bullet -> {
                json.put("type", if (block.checked != null) "checkbox" else "list_item")
                    .put("text", MarkdownParser.plain(block.text))
                    .put("indent", block.indent)
                block.checked?.let { json.put("checked", it) }
            }

            is MdBlock.Numbered ->
                json
                    .put("type", "numbered_item")
                    .put("marker", block.marker)
                    .put("text", MarkdownParser.plain(block.text))
                    .put("indent", block.indent)

            else -> Unit
        }
    }

    /** Tables, equations and images. */
    private fun putStructured(json: JSONObject, block: MdBlock) {
        when (block) {
            is MdBlock.Table ->
                json
                    .put("type", "table")
                    .put("columns", block.header.size)
                    .put("header", JSONArray(block.header.map(MarkdownParser::plain)))
                    .put(
                        "rows",
                        JSONArray(block.rows.map { row -> JSONArray(row.map(MarkdownParser::plain)) })
                    )

            is MdBlock.Equation ->
                json
                    .put("type", "equation")
                    .put("latex", block.latex)
                    .put("text", MathText.prettify(block.latex))

            is MdBlock.Image ->
                json
                    .put("type", "image")
                    .put("alt", block.alt)
                    .put("source", block.url)

            else -> Unit
        }
    }

    private val WHITESPACE = Regex("\\s+")
    private const val INDENT_SPACES = 2
}
