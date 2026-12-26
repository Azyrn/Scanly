package com.skeler.scanely.core.text

/** What the inline parser has read so far, and how far into the source that is. */
internal class MarkdownInlineOutput(private val source: String) {
    val slots = mutableListOf<MdSlot>()
    var at = 0
        private set

    fun add(slot: MdSlot, end: Int) {
        slots += slot
        at = end
    }

    fun add(token: MdToken, end: Int) = add(MdSlot.Done(token), end)

    fun literal(length: Int = 1) = add(MdToken.Text(source.substring(at, at + length)), at + length)

    fun link(text: String, url: String, end: Int) {
        slots += MdSlot.Done(MdToken.LinkOpen(url, ""))
        slots += MdSlot.Done(MdToken.Text(text))
        add(MdToken.LinkClose, end)
    }
}

/** Runs of one character, and the code between two runs of backticks. */
internal class MarkdownTicks(private val source: String) {
    /** Lengths no run closes: once missed, one is not looked for again. */
    private val unclosed = HashSet<Int>()

    fun runLength(char: Char, start: Int): Int {
        var end = start
        while (end < source.length && source[end] == char) end++
        return end - start
    }

    /** The start of the next run of exactly [ticks] backticks, or -1. */
    fun end(from: Int, ticks: Int): Int {
        if (ticks in unclosed) return -1
        var at = source.indexOf('`', from)
        while (at >= 0) {
            val length = runLength('`', at)
            if (length == ticks) return at
            at = source.indexOf('`', at + length)
        }
        unclosed += ticks
        return -1
    }
}

/** The bracket stack of the CommonMark spec ("look for link or image"). */
internal class MarkdownBrackets(
    private val source: String,
    private val references: Map<String, MdReference>,
    private val emphasis: MarkdownEmphasis,
    private val out: MarkdownInlineOutput
) {
    private val stack = ArrayDeque<Opener>()

    /** Where a link took its address from a definition, and the address. */
    val resolved = mutableListOf<Pair<IntRange, String>>()
    val isInside: Boolean get() = stack.isNotEmpty()

    private class Opener(val slot: MdSlot.Bracket, val start: Int, val below: MdDelimiter?, val image: Boolean) {
        var isActive = true
        var hasInner = false
    }

    private class Target(val url: String, val title: String, val end: Int)

    fun open(image: Boolean) {
        val text = if (image) "![" else "["
        val slot = MdSlot.Bracket(text)
        stack.lastOrNull()?.hasInner = true
        out.add(slot, out.at + text.length)
        stack.addLast(Opener(slot, out.at, emphasis.last, image))
    }

    fun close() {
        val opener = stack.removeLastOrNull()
        val target = opener?.takeIf { it.isActive }?.let { inlineTarget(out.at + 1) ?: referenceTarget(it) }
        if (opener == null || target == null) {
            out.literal()
            return
        }
        emphasis.process(opener.below)
        if (opener.image) {
            opener.slot.token = MdToken.ImageOpen(target.url, target.title)
            out.add(MdToken.ImageClose, target.end)
        } else {
            opener.slot.token = MdToken.LinkOpen(target.url, target.title)
            out.add(MdToken.LinkClose, target.end)
            // A link holds no other link.
            stack.forEach { if (!it.image) it.isActive = false }
        }
    }

    /** `(destination "title")` at [start]. */
    private fun inlineTarget(start: Int): Target? {
        if (source.getOrNull(start) != '(') return null
        val url = MarkdownLinks.destination(source, MarkdownLinks.skipSpace(source, start + 1)) ?: return null
        val afterUrl = MarkdownLinks.skipSpace(source, url.end)
        val title = if (afterUrl > url.end) MarkdownLinks.title(source, afterUrl) else null
        val end = title?.let { MarkdownLinks.skipSpace(source, it.end) } ?: afterUrl
        return if (source.getOrNull(end) == ')') Target(url.text, title?.text.orEmpty(), end + 1) else null
    }

    /** `[label]`, `[]` or nothing after the bracket that closes where the parser stands. */
    private fun referenceTarget(opener: Opener): Target? {
        if (references.isEmpty()) return null
        val after = out.at + 1
        val label = MarkdownLinks.label(source, after)
        val own = label == null || label.text.isEmpty()
        // The text is its own label only when no other bracket is in it.
        if (own && opener.hasInner) return null
        val name = if (own) source.substring(opener.start, out.at) else label.text
        val reference = references[MarkdownLinks.normalized(name)] ?: return null
        val end = label?.end ?: after
        resolved += (after until end) to reference.url
        return Target(reference.url, reference.title, end)
    }
}
