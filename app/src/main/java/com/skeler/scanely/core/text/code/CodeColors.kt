package com.skeler.scanely.core.text.code

/** The colours of program text, as 0xRRGGBB, each easy to read on a code block's background. */
object CodeColors {
    /** On paper and on a light screen. */
    val onLight: Map<CodeKind, Int> = mapOf(
        CodeKind.KEYWORD to 0xB3202B,
        CodeKind.TYPE to 0x8A3B00,
        CodeKind.FUNCTION to 0x6F3CC4,
        CodeKind.NAME to 0x0B4DA2,
        CodeKind.STRING to 0x0F5A2F,
        CodeKind.NUMBER to 0x0B4DA2,
        CodeKind.COMMENT to 0x555D66,
        CodeKind.META to 0x6F3CC4,
        CodeKind.ADDED to 0x0F5A2F,
        CodeKind.REMOVED to 0xB3202B
    )
    val onDark: Map<CodeKind, Int> = mapOf(
        CodeKind.KEYWORD to 0xFF8E86,
        CodeKind.TYPE to 0xFFB27A,
        CodeKind.FUNCTION to 0xD8B4FF,
        CodeKind.NAME to 0x8CCBFF,
        CodeKind.STRING to 0x9BE3A8,
        CodeKind.NUMBER to 0x8CCBFF,
        CodeKind.COMMENT to 0xA9B1BA,
        CodeKind.META to 0xD8B4FF,
        CodeKind.ADDED to 0x9BE3A8,
        CodeKind.REMOVED to 0xFF8E86
    )

    /** As a page's or a Word document's own notation has it. */
    fun hex(kind: CodeKind): String = "%06X".format(onLight.getValue(kind))
}

/** [code] cut into its pieces of one colour, in order; what has none comes with null. */
fun codePieces(code: String, language: String): List<Pair<String, CodeKind?>> {
    val pieces = mutableListOf<Pair<String, CodeKind?>>()
    var at = 0
    CodeHighlighter.tokens(code, language).forEach { token ->
        if (token.start > at) pieces += code.substring(at, token.start) to null
        pieces += code.substring(token.start, token.end) to token.kind
        at = token.end
    }
    if (at < code.length) pieces += code.substring(at) to null
    return pieces
}
