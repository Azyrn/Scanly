package com.skeler.scanely.core.text

private const val MAX_DEPTH = 40

/** What a line did to the block it was offered to. */
internal enum class MdStart { NONE, CONTAINER, LEAF }

/**
 * Splits a document into its block tree, a line at a time, by the algorithm of the CommonMark spec
 * (as commonmark.js and cmark-gfm run it): a line first continues the open blocks it can, then opens
 * new ones, and what is left of it is text. Never fails: every input is some document.
 */
internal class MarkdownBlockParser(source: String) {
    val lines: List<String> = source.replace("\r\n", "\n").replace('\r', '\n').replace('\u0000', '\uFFFD').split("\n")
    private val root = MdNode(MdKind.DOCUMENT)
    private val references = HashMap<String, MdReference>()

    var line = MarkdownLine("")
        private set
    var lineIndex = 0
        private set

    /** The deepest open block. */
    var tip = root
        private set
    private var previousTip = root
    private var lastMatched = root

    fun parse(): MdDocument {
        lines.forEachIndexed { index, text ->
            lineIndex = index
            line = MarkdownLine(text)
            take()
        }
        while (tip !== root) close(tip)
        return MdDocument(root, references)
    }

    private fun take() {
        previousTip = tip
        val matched = continued() ?: return
        lastMatched = matched
        var container = matched
        var leaf = matched.takesLines && matched.kind != MdKind.PARAGRAPH
        while (!leaf) {
            line.findNonspace()
            when (startBlock(container)) {
                MdStart.NONE -> {
                    line.skipSpaces()
                    break
                }
                MdStart.CONTAINER -> container = tip
                MdStart.LEAF -> {
                    container = tip
                    leaf = true
                }
            }
        }
        addText(container)
    }

    /** The deepest open block this line continues, or null when it was the line that ends one. */
    private fun continued(): MdNode? {
        var container = root
        while (true) {
            val child = container.children.lastOrNull()?.takeIf { it.isOpen } ?: return container
            line.findNonspace()
            when (continueBlock(child)) {
                MdContinue.YES -> container = child
                MdContinue.NO -> return container
                MdContinue.ENDS_HERE -> {
                    close(child)
                    return null
                }
            }
        }
    }

    private fun addText(container: MdNode) {
        // A paragraph goes on without the marks of the quote or list it is in.
        if (!line.isBlank && mayGoOnWithParagraph()) {
            tip.addLine()
            return
        }
        closeUnmatched()
        if (container.takesLines) {
            container.addLine()
            if (container.kind == MdKind.HTML && endsHtml(container.htmlType, line.remainder())) close(container)
        } else if (!line.atEnd && !line.isBlank) {
            open(MdKind.PARAGRAPH)
            tip.addLine()
        }
    }

    private fun MdNode.addLine() {
        text.append(line.remainder()).append('\n')
    }

    /** True when the last line left a paragraph open that this one might only be going on with. */
    fun mayGoOnWithParagraph(): Boolean =
        previousTip !== lastMatched && tip === previousTip && tip.kind == MdKind.PARAGRAPH

    fun canNest(): Boolean = tip.depth < MAX_DEPTH

    /** Opens a block where the line stands, closing the ones it did not continue. */
    fun open(kind: MdKind): MdNode {
        closeUnmatched()
        while (!tip.canContain(kind)) close(tip)
        val node = MdNode(kind)
        tip.append(node)
        tip = node
        return node
    }

    /** Puts [node] in the place of the open paragraph [paragraph], keeping what [paragraph] still says before it. */
    fun replaceParagraph(paragraph: MdNode, node: MdNode) {
        closeUnmatched()
        paragraph.isOpen = false
        if (paragraph.text.isBlank()) paragraph.replaceWith(node) else paragraph.insertAfter(node)
        tip = node
    }

    private fun closeUnmatched() {
        while (previousTip !== lastMatched) {
            val parent = previousTip.parent
            if (previousTip.isOpen) close(previousTip)
            previousTip = parent ?: root
        }
    }

    fun close(node: MdNode) {
        node.isOpen = false
        tip = node.parent ?: root
        if (node.kind == MdKind.PARAGRAPH) {
            takeReferences(node.text)
            if (node.text.isBlank()) node.unlink()
        }
    }

    /** Takes the link definitions (`[label]: /url`) off the top of a paragraph. */
    fun takeReferences(text: StringBuilder) {
        while (text.startsWith("[")) {
            val definition = MarkdownLinks.definition(text) ?: return
            if (definition.label !in references) references[definition.label] = definition.reference
            text.delete(0, definition.end)
        }
    }
}

private val MdNode.takesLines: Boolean
    get() = kind == MdKind.PARAGRAPH || kind == MdKind.CODE || kind == MdKind.HTML || kind == MdKind.EQUATION

private fun MdNode.canContain(child: MdKind): Boolean = when (kind) {
    MdKind.DOCUMENT, MdKind.QUOTE, MdKind.ITEM -> child != MdKind.ITEM
    MdKind.LIST -> child == MdKind.ITEM
    else -> false
}
