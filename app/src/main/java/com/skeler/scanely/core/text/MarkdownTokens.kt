package com.skeler.scanely.core.text

internal enum class MdStyle { BOLD, ITALIC, STRIKE, HIGHLIGHT }

/** A piece of a line's inline Markdown. Opens and closes always come in pairs and never cross. */
internal sealed interface MdToken {
    class Text(val text: String) : MdToken
    class Code(val text: String) : MdToken
    class Math(val latex: String) : MdToken
    class Html(val tag: String) : MdToken
    class Footnote(val label: String) : MdToken
    class LineBreak(val hard: Boolean) : MdToken
    class Open(val style: MdStyle) : MdToken
    class Close(val style: MdStyle) : MdToken
    class LinkOpen(val url: String, val title: String) : MdToken
    data object LinkClose : MdToken
    class ImageOpen(val url: String, val title: String) : MdToken
    data object ImageClose : MdToken
}

/** A place in the token list whose tokens are known only once the whole line has been read. */
internal sealed interface MdSlot {
    class Done(val token: MdToken) : MdSlot

    /** A `[` or `![`: literal text until its link is complete. */
    class Bracket(val text: String) : MdSlot {
        var token: MdToken? = null
    }

    /** A run of `*`, `_`, `~` or `=`: what emphasis did not use of it stays literal. */
    class Run(val char: Char, var left: Int) : MdSlot {
        val closes = mutableListOf<MdStyle>()
        val opens = mutableListOf<MdStyle>()
    }
}

/** The finished tokens in order, with neighbouring texts joined. */
internal fun List<MdSlot>.tokens(): List<MdToken> = MdTokenList().also { list -> forEach(list::add) }.finish()

private class MdTokenList {
    private val tokens = ArrayList<MdToken>()
    private val text = StringBuilder()

    fun add(slot: MdSlot) = when (slot) {
        is MdSlot.Done -> add(slot.token)
        is MdSlot.Bracket -> add(slot.token ?: MdToken.Text(slot.text))
        is MdSlot.Run -> {
            slot.closes.forEach { add(MdToken.Close(it)) }
            if (slot.left > 0) add(MdToken.Text(slot.char.toString().repeat(slot.left)))
            slot.opens.asReversed().forEach { add(MdToken.Open(it)) }
        }
    }

    private fun add(token: MdToken) {
        if (token is MdToken.Text) {
            text.append(token.text)
        } else {
            finish() += token
        }
    }

    fun finish(): MutableList<MdToken> {
        if (text.isNotEmpty()) tokens += MdToken.Text(text.toString())
        text.clear()
        return tokens
    }
}
