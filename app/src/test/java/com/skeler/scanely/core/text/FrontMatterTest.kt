package com.skeler.scanely.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

class FrontMatterTest {
    @Test fun theSettingsOfANoteAreNotAHeading() {
        val note = "---\ntitle: My note\ntags:\n  - one\n---\n# Hello\n"
        assertEquals(
            listOf(MdBlock.Code("title: My note\ntags:\n  - one", "yaml"), MdBlock.Heading(1, "Hello")),
            MarkdownParser.parse(note)
        )
        assertEquals(MarkdownParser.parse(note), MarkdownParser.parse(note.replace("\n", "\r\n")))
    }

    @Test fun itMayBeTheWholeFile() {
        assertEquals(listOf(MdBlock.Code("a: 1", "yaml")), MarkdownParser.parse("---\na: 1\n---"))
        assertEquals(listOf(MdBlock.Code("a: 1", "yaml")), MarkdownParser.parse("---\na: 1\n..."))
    }

    @Test fun aRuleStaysARule() {
        val ruled = listOf("---\nHello\n---\nWorld", "---\n\na: 1\n---", "---\n---", "---", "---\na: 1\nno end", "text\n---\na: 1\n---")
        ruled.forEach { source ->
            assertEquals(source, emptyList<MdBlock>(), MarkdownParser.parse(source).filterIsInstance<MdBlock.Code>())
        }
    }
}
