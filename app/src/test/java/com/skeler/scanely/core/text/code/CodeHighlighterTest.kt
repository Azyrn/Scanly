package com.skeler.scanely.core.text.code

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CodeHighlighterTest {

    private fun found(code: String, language: String): List<Pair<String, CodeKind>> =
        CodeHighlighter.tokens(code, language).map { code.substring(it.start, it.end) to it.kind }

    @Test
    fun `kotlin's words, strings and comments are told apart`() {
        assertEquals(
            listOf(
                "@Test" to CodeKind.META,
                "fun" to CodeKind.KEYWORD,
                "sum" to CodeKind.FUNCTION,
                "List" to CodeKind.TYPE,
                "return" to CodeKind.KEYWORD,
                "\"a \\\" b\"" to CodeKind.STRING,
                "1.5f" to CodeKind.NUMBER,
                "// if" to CodeKind.COMMENT
            ),
            found("@Test fun sum(a: List) { return \"a \\\" b\" + 1.5f } // if", "kotlin")
        )
    }

    @Test
    fun `program text in a string is read as program text`() {
        assertEquals(
            listOf(CodeKind.STRING, CodeKind.STRING),
            found("\"a \${m[\"k\"]}", "kotlin").map { it.second }
        )
        val shell = found("x=\"\$(ls \"\$dir\") end\" # note", "bash")
        assertEquals("# note" to CodeKind.COMMENT, shell.last())
    }

    @Test
    fun `each language has its own rules`() {
        assertTrue("'a" to CodeKind.STRING !in found("fn f<'a>(x: &'a str) {}", "rust"))
        assertTrue("/a\"b/g" to CodeKind.STRING in found("s.replace(/a\"b/g, 1)", "js"))
        assertEquals(listOf(CodeKind.NUMBER, CodeKind.NUMBER), found("a = 4 / 2", "js").map { it.second })
        assertEquals("select" to CodeKind.KEYWORD, found("select 1 -- x", "SQL").first())
        assertEquals(listOf(CodeKind.NAME, CodeKind.NUMBER), found("{\"a\": 1}", "json").map { it.second })
        assertEquals(listOf(CodeKind.NAME, CodeKind.KEYWORD, CodeKind.COMMENT), found("on: true # x", "yaml").map { it.second })
        assertEquals(listOf(CodeKind.REMOVED, CodeKind.ADDED), found("-a\n+b\n c", "diff").map { it.second })
    }

    @Test
    fun `without a language only what is surely data is coloured`() {
        assertTrue(found("{\n  \"a\": [1, 2]\n}", "").isNotEmpty())
        assertTrue(found("<a href=\"x\">b</a>", "").isNotEmpty())
        assertEquals(emptyList<Any>(), found("for me, if \"while\" 12 // no", ""))
        assertEquals(emptyList<Any>(), found("for me, if", "nonsense"))
    }

    private val languages = listOf(
        "kotlin", "java", "js", "ts", "python", "bash", "rust", "go", "php", "ruby", "sql", "json", "html", "css", "yaml", "diff", "c",
        "cpp", "cs", "swift", "dart", "scala", "powershell", "lua", "r", "matlab", "haskell", "dockerfile", "toml", ""
    )

    /** Colours must cover the text in order, without one over the other, whatever the text is. */
    @Test
    fun `any text can be coloured`() {
        val random = Random(3)
        val pieces = listOf(
            "\"", "'", "`", "/*", "*/", "//", "#", "\${", "}", "{", "$(", ")", "\\", "\n", " ", "<", ">", "<!--", "-->", "&", ";", "@", "$",
            "a", "if", "12", ".", "1.", "0x", "e+", "r#\"", "f\"", "\"\"\"", "--", "[[", "]]", "=", ":", "/", "é", "س", "😀", "-", "+", "#{", "<%"
        )
        repeat(40_000) { round ->
            val code = buildString { repeat(random.nextInt(1, 18)) { append(pieces.random(random)) } }
            val language = languages[round % languages.size]
            var last = 0
            CodeHighlighter.tokens(code, language).forEach { token ->
                assertTrue("$language: $code", token.start >= last && token.end > token.start && token.end <= code.length)
                last = token.end
            }
            assertEquals(code, codePieces(code, language).joinToString("") { it.first })
        }
    }

    @Test(timeout = 30_000)
    fun `hostile code takes no more than a moment`() {
        val pieces = listOf(
            "\"", "'", "`", "/*", "\"\${", "\"$(", "{", "a", "<", "<a ", "&", "[", "1.", "/", "\\", "r#", "r#\"", "a:", ".a", "@", "$", "#", "-", "f\"", "\n["
        )
        languages.forEach { language ->
            pieces.forEach { CodeHighlighter.tokens(it.repeat(50_000 / it.length), language) }
        }
    }
}
