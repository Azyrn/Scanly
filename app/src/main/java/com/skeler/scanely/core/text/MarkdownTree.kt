package com.skeler.scanely.core.text

internal enum class MdKind { DOCUMENT, QUOTE, LIST, ITEM, PARAGRAPH, HEADING, CODE, HTML, RULE, TABLE, EQUATION }

/** One block of the syntax tree the CommonMark algorithm grows; [MarkdownFlattener] turns it into [MdBlock]s. */
internal class MdNode(val kind: MdKind) {
    var parent: MdNode? = null
        private set
    val children = mutableListOf<MdNode>()
    var isOpen = true
    var depth = 0
        private set

    /** The lines of a leaf. */
    val text = StringBuilder()
    var level = 0

    /** An equation in `\[…\]`, not `$$…$$`. */
    var isBracketed = false
    var fence: MdFence? = null
    var htmlType = 0
    var marker: MdMarker? = null
    var table: MdTableRows? = null

    fun append(child: MdNode) {
        child.parent = this
        child.depth = depth + 1
        children += child
    }

    fun replaceWith(other: MdNode) {
        val siblings = parent?.children ?: return
        siblings[siblings.lastIndexOf(this)] = other
        other.parent = parent
        other.depth = depth
        parent = null
    }

    fun insertAfter(other: MdNode) {
        val siblings = parent?.children ?: return
        siblings.add(siblings.lastIndexOf(this) + 1, other)
        other.parent = parent
        other.depth = depth
    }

    fun unlink() {
        parent?.children?.let { it.removeAt(it.lastIndexOf(this)) }
        parent = null
    }
}

internal class MdFence(val char: Char, val length: Int, val offset: Int, val language: String)

/** A list item's mark: [number] is null for a bullet, [sign] the bullet or what follows the number. */
internal class MdMarker(val sign: Char, val number: Int?, val offset: Int, val padding: Int) {
    fun sameList(other: MdMarker): Boolean = sign == other.sign && (number == null) == (other.number == null)
}

internal class MdTableRows(val bordered: Boolean, val aligns: List<MdAlign>, val rows: MutableList<List<String>>)

internal class MdReference(val url: String, val title: String)

internal class MdDocument(val root: MdNode, val references: Map<String, MdReference>)

/** Whether an open block goes on with the current line. */
internal enum class MdContinue { YES, NO, ENDS_HERE }
