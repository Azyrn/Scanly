package com.skeler.scanely.core.text

/** Each heading's address in [blocks], as GitHub makes it: `## Get started!` is `get-started`, a second one `get-started-1`. */
internal fun sectionNames(blocks: List<MdBlock>): Map<String, Int> {
    val names = LinkedHashMap<String, Int>()
    val used = HashMap<String, Int>()
    blocks.forEachIndexed { index, block ->
        val heading = block.unwrapped() as? MdBlock.Heading ?: return@forEachIndexed
        val name = sectionName(MarkdownParser.plain(heading.text))
        val earlier = used.getOrDefault(name, 0)
        used[name] = earlier + 1
        names.putIfAbsent(if (earlier == 0) name else "$name-$earlier", index)
    }
    return names
}

private fun sectionName(heading: String): String = buildString {
    heading.trim().lowercase().forEach { char ->
        when {
            char == ' ' -> append('-')
            char == '-' || char == '_' || char.isLetterOrDigit() || char.isMark() -> append(char)
        }
    }
}

/** Vowel signs of Arabic and Hindi are part of the word, not punctuation. */
private fun Char.isMark(): Boolean =
    category == CharCategory.NON_SPACING_MARK || category == CharCategory.COMBINING_SPACING_MARK
