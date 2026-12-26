package com.skeler.scanely.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

class SectionNamesTest {
    @Test fun headingsAreNamedAsGitHubNamesThem() {
        val source = "# Get *started*!\ntext\n## API & `code_x`\n## Usage\n> ## Usage\n### 1. التثبيت السريع\n## हिन्दी में"
        val names = sectionNames(MarkdownParser.parse(source)).keys.toList()
        assertEquals(listOf("get-started", "api--code_x", "usage", "usage-1", "1-التثبيت-السريع", "हिन्दी-में"), names)
    }
}
