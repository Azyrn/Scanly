package com.skeler.scanely.core.text

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The examples of the CommonMark spec 0.31.2 and of GitHub's extensions (cmark-gfm's spec.txt), read by
 * the parser the app ships. An example the app reads otherwise on purpose is listed with the reason; one
 * that starts or stops passing fails the test.
 */
class MarkdownSpecTest {

    @Test
    fun `CommonMark examples read as the spec says`() = check("commonmark-0.31.2.json", COMMONMARK_ON_PURPOSE)

    @Test
    fun `GitHub's tables, tasks, strikethrough and addresses read as its spec says`() =
        check("gfm-extensions.json", GITHUB_ON_PURPOSE)

    private fun check(file: String, onPurpose: Map<Int, String>) {
        val examples = JSONArray(javaClass.getResource("/markdown/$file")!!.readText())
        val different = (0 until examples.length()).map(examples::getJSONObject).filterNot(::passes)
        assertEquals(
            different.filter { it.getInt("example") !in onPurpose }.joinToString("\n\n", transform = ::describe),
            onPurpose.keys.sorted(),
            different.map { it.getInt("example") }
        )
    }

    private fun passes(example: JSONObject) = normal(example.getString("html")) == normal(render(example))

    private fun render(example: JSONObject) =
        SpecHtml(MarkdownBlockParser(example.getString("markdown")).parse()).render()

    private fun describe(example: JSONObject) = "#${example.getInt("example")} ${example.getString("section")}\n" +
        "${example.getString("markdown")}--- expected\n${example.getString("html")}--- actual\n${render(example)}"

    /** The app spaces every list alike, so whether an item's text is a `<p>` is not compared, nor a language name. */
    private fun normal(html: String): String {
        var items = 0
        return TAG.replace(html) { match ->
            when (match.value) {
                "<li>" -> items++
                "</li>" -> items--
            }
            if (items > 0 && match.value in PARAGRAPH) "\n" else match.value
        }
            .replace(Regex(" class=\"language-[^\"]*\""), "")
            .replace(Regex("<input [^>]*checked[^>]*>"), "[x]").replace(Regex("<input [^>]*>"), "[ ]")
            .replace("&lt;title", "<title").replace("&lt;style", "<style").replace("&lt;xmp", "<xmp").replace("&lt;XMP", "<XMP")
            .replace(Regex("(?<=>)\\s*\\n\\s*|\\s*\\n\\s*(?=<)"), "")
            .trim()
    }

    private companion object {
        val TAG = Regex("</?(?:li|p)>")
        val PARAGRAPH = setOf("<p>", "</p>")
        val COMMONMARK_ON_PURPOSE = mapOf(
            25 to "&ngE; is two characters; the table holds names that stand for one",
            194 to "a definition needs an address-like target, or `[Signature]: ____` on a form would vanish",
            203 to "the same",
            204 to "the same",
            602 to "a bare address is a link, as on GitHub",
            606 to "the same, for mail",
            608 to "a bare address is a link, as on GitHub",
            611 to "the same",
            612 to "the same, for mail"
        )
        val GITHUB_ON_PURPOSE = mapOf(
            5 to "a line without a pipe under a scanned table is the text after it, not a row",
            6 to "a ruler too short for its header still makes a table: scanned ones often come so",
            7 to "a cell too many gets a column; dropping it would lose what was scanned"
        )
    }
}
