package com.skeler.scanely.core.text

private const val STAR_KEYS = 3
private const val KEYS_PER_CHAR = 8

/** A run of emphasis marks that may open, close, or both; a linked list, as runs leave it from the middle. */
internal class MdDelimiter(
    val run: MdSlot.Run,
    val canOpen: Boolean,
    val canClose: Boolean,
    var previous: MdDelimiter?
) {
    val length = run.left
    var next: MdDelimiter? = null

    /** `~~` and `==` pair only as they are; `*` and `_` runs are spent one or two marks at a time. */
    val isPair: Boolean get() = run.char == '~' || run.char == '='
}

/** The delimiter stack of the CommonMark spec ("process emphasis"). */
internal class MarkdownEmphasis {
    var last: MdDelimiter? = null
        private set

    fun push(run: MdSlot.Run, canOpen: Boolean, canClose: Boolean) {
        val delimiter = MdDelimiter(run, canOpen, canClose, last)
        last?.next = delimiter
        last = delimiter
    }

    /** Pairs the runs above [bottom] and takes them off the stack. */
    fun process(bottom: MdDelimiter?) {
        // Where a search for an opener of each kind has already failed, so it is not made again.
        val searched = HashMap<Int, MdDelimiter?>()
        var closer = if (bottom == null) first() else bottom.next
        while (closer != null) {
            if (!closer.canClose) {
                closer = closer.next
                continue
            }
            val key = closer.key()
            val floor = if (key in searched) searched[key] else bottom
            val opener = opener(closer, bottom, floor)
            if (opener != null) {
                closer = pair(opener, closer)
            } else {
                searched[key] = closer.previous
                val next = closer.next
                if (!closer.canOpen) remove(closer)
                closer = next
            }
        }
        last = bottom
        bottom?.next = null
    }

    private fun first(): MdDelimiter? {
        var delimiter = last ?: return null
        while (true) delimiter = delimiter.previous ?: return delimiter
    }

    private fun MdDelimiter.key(): Int =
        run.char.code * KEYS_PER_CHAR + (if (canOpen) STAR_KEYS else 0) + length % STAR_KEYS

    private fun opener(closer: MdDelimiter, bottom: MdDelimiter?, floor: MdDelimiter?): MdDelimiter? {
        var opener = closer.previous
        while (opener != null && opener !== bottom && opener !== floor) {
            if (opener.canOpen && opener.run.char == closer.run.char && matches(opener, closer)) return opener
            opener = opener.previous
        }
        return null
    }

    /** The spec's rule of three keeps `*a**b*` one italic with two stars in it. */
    private fun matches(opener: MdDelimiter, closer: MdDelimiter): Boolean {
        if (closer.isPair) return true
        val both = closer.canOpen || opener.canClose
        return !both || closer.length % STAR_KEYS == 0 || (opener.length + closer.length) % STAR_KEYS != 0
    }

    /** Spends marks of both runs on one style; returns the closer to go on with. */
    private fun pair(opener: MdDelimiter, closer: MdDelimiter): MdDelimiter? {
        val used = if (opener.run.left >= 2 && closer.run.left >= 2) 2 else 1
        val style = when {
            closer.run.char == '~' -> MdStyle.STRIKE
            closer.run.char == '=' -> MdStyle.HIGHLIGHT
            used == 2 -> MdStyle.BOLD
            else -> MdStyle.ITALIC
        }
        opener.run.left -= used
        closer.run.left -= used
        opener.run.opens += style
        closer.run.closes += style
        opener.next = closer
        closer.previous = opener
        if (opener.run.left == 0) remove(opener)
        if (closer.run.left > 0) return closer
        val next = closer.next
        remove(closer)
        return next
    }

    private fun remove(delimiter: MdDelimiter) {
        delimiter.previous?.next = delimiter.next
        if (delimiter.next == null) last = delimiter.previous else delimiter.next?.previous = delimiter.previous
    }
}
