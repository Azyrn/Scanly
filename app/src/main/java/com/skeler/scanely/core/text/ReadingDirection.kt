package com.skeler.scanely.core.text

/** Whether [text] starts in a right-to-left script; marks, digits and spaces before its first letter do not count. */
internal fun readsRightToLeft(text: String): Boolean {
    var i = 0
    while (i < text.length) {
        val code = text.codePointAt(i)
        when (Character.getDirectionality(code)) {
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
            Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
        }
        i += Character.charCount(code)
    }
    return false
}

/** Which side a block's bullet, number or quote bar goes on. A table keeps the order the page has its columns in. */
internal fun MdBlock.isRightToLeft(): Boolean = when (val block = unwrapped()) {
    is MdBlock.Heading -> block.text
    is MdBlock.Paragraph -> block.text
    is MdBlock.Bullet -> block.text
    is MdBlock.Numbered -> block.text
    is MdBlock.Quote -> block.text
    else -> null
}?.let { readsRightToLeft(MarkdownParser.plain(it)) } ?: false

private const val ARABIC_LETTERS = "[\\u0600-\\u06FF\\u0750-\\u077F\\u08A0-\\u08FF\\uFB50-\\uFDFF\\uFE70-\\uFEFF]+"

/** Words of Arabic script in a row, with the spaces between them. */
internal val ARABIC_WORDS = Regex("$ARABIC_LETTERS(?:\\s+$ARABIC_LETTERS)*")

internal fun hasArabic(text: String): Boolean = ARABIC_WORDS.containsMatchIn(text)
