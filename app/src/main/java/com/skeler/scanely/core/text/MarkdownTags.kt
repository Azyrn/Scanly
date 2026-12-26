package com.skeler.scanely.core.text

internal const val HTML_ANY_TAG = 7

/** Blocks of this type and the next end at a blank line; the ones before it, at their own closing mark. */
internal const val HTML_ENDS_AT_BLANK = 6

private const val VERBATIM = 1
private const val MAX_SCHEME = 32

private val VERBATIM_TAGS = setOf("script", "pre", "textarea", "style")
private val BLOCK_TAGS = (
    "address article aside base basefont blockquote body caption center col colgroup dd details dialog dir div dl dt " +
        "fieldset figcaption figure footer form frame frameset h1 h2 h3 h4 h5 h6 head header hr html iframe legend " +
        "li link main menu menuitem nav noframes ol optgroup option p param search section summary table tbody td " +
        "tfoot th thead title tr track ul"
    ).split(' ').toSet()
private val INLINE_TAGS = (
    "a abbr acronym b bdi bdo big br button canvas cite code data del dfn em embed font i img input ins kbd label " +
        "map mark meter nobr object output picture progress q rp rt ruby s samp select slot small source span " +
        "strike strong sub sup svg template time tt u var video audio wbr"
    ).split(' ').toSet()

/** Which of the spec's seven kinds of HTML block [line] opens, or 0. */
internal fun htmlBlockType(line: String): Int {
    val type = maxOf(specialType(line, 0), namedBlockType(line))
    return if (type == 0 && isLoneTag(line)) HTML_ANY_TAG else type
}

private fun namedBlockType(line: String): Int {
    val name = tagName(line)
    val closing = line.startsWith("</")
    val after = line.drop(name.length + if (closing) 2 else 1)
    return when {
        name in VERBATIM_TAGS && !closing && endsName(after) -> VERBATIM
        name in BLOCK_TAGS && (endsName(after) || after.startsWith("/>")) -> HTML_ENDS_AT_BLANK
        else -> 0
    }
}

private fun endsName(after: String): Boolean = after.isEmpty() || after.first().isWhitespace() || after.startsWith(">")

private fun isLoneTag(line: String): Boolean {
    val end = htmlTagEnd(line, 0)
    return end > 0 && line.substring(end).isBlank()
}

internal fun endsHtml(type: Int, line: String): Boolean =
    if (type == VERBATIM) {
        VERBATIM_TAGS.any { line.contains("</$it>", ignoreCase = true) }
    } else {
        closingMark(type)?.let { it in line } == true
    }

/** The lower-case name of the tag [tag] starts with, or "". */
internal fun tagName(tag: String): String {
    val start = if (tag.startsWith("</")) 2 else 1
    val end = nameEnd(tag, start)
    return if (end < 0) "" else tag.substring(start, end).lowercase()
}

/** `<name>` on a form is something to fill in, not a tag: only HTML's own names are read as tags. */
internal fun isHtmlName(name: String): Boolean = name in INLINE_TAGS || name in BLOCK_TAGS || name in VERBATIM_TAGS

/** The value of attribute [name] in [tag], with its character references read, or null. */
internal fun tagAttribute(tag: String, name: String): String? {
    val found = Regex("\\s$name\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE).find(tag)
    return found?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.let(MarkdownEntities::decode)
}

internal fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'

/** The inside of `<https://…>`: a scheme of two to 32 characters, a colon, and no spaces. */
internal fun isAddress(inside: String): Boolean {
    val scheme = inside.substringBefore(':', "")
    return scheme.length in 2..MAX_SCHEME && scheme[0].isAsciiLetter() &&
        scheme.all { it.isAsciiLetterOrDigit() || it in "+.-" } && inside.none { it <= ' ' || it == '<' }
}

internal fun isMail(inside: String): Boolean = MAIL.matches(inside)

private val MAIL = Regex(
    "[a-zA-Z0-9.!#\$%&'*+/=?^_`\\{|\\}~\\-]+@[a-zA-Z0-9](?:[a-zA-Z0-9\\-]{0,61}[a-zA-Z0-9])?" +
        "(?:\\.[a-zA-Z0-9](?:[a-zA-Z0-9\\-]{0,61}[a-zA-Z0-9])?)*"
)
