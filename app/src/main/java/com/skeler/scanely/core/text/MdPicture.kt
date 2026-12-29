package com.skeler.scanely.core.text

import java.io.File

/** A picture of a document, ready in [file] and upright. Its [width] and [height] are in the pixels a page is laid out in. */
data class MdPicture(val file: File, val format: Format, val width: Int, val height: Int) {

    enum class Format(val extension: String, val mimeType: String) {
        PNG("png", "image/png"),
        JPEG("jpg", "image/jpeg"),
        GIF("gif", "image/gif")
    }

    /** How large [place] wants it: by the width or height the document sets, in its own proportions, else as it is. */
    fun sizeIn(place: MdBlock.Image): MdSize = when {
        place.width > 0 -> MdSize(place.width.toFloat(), place.width.toFloat() * height / width)
        place.height > 0 -> MdSize(place.height.toFloat() * width / height, place.height.toFloat())
        else -> MdSize(width.toFloat(), height.toFloat())
    }
}

data class MdSize(val width: Float, val height: Float) {
    fun scaled(by: Float) = MdSize(width * by, height * by)

    /** No larger than [maxWidth] by [maxHeight], in the same proportions. */
    fun within(maxWidth: Float, maxHeight: Float = Float.MAX_VALUE): MdSize =
        scaled(minOf(1f, maxWidth / width, maxHeight / height))
}

/** The pictures of a document that could be had, by the address it gives them. */
typealias MdPictures = Map<String, MdPicture>

/** The addresses of all pictures in [blocks], in the order they are shown. */
fun pictureAddresses(blocks: List<MdBlock>): List<String> = blocks.flatMap { outer ->
    val block = outer.unwrapped()
    if (block is MdBlock.Image) listOf(block.url) else inlineTexts(block).flatMap(::picturesIn).map { it.url }
}.filter { it.isNotBlank() }.distinct()

/** The pictures in a line of text. */
internal fun picturesIn(text: String): List<MdBlock.Image> =
    if ("![" in text || "<img" in text.lowercase()) {
        MarkdownParser.parseInline(text).mapNotNull { it.image }
    } else {
        emptyList()
    }

private fun inlineTexts(block: MdBlock): List<String> = when (block) {
    is MdBlock.Heading -> listOf(block.text)
    is MdBlock.Paragraph -> listOf(block.text)
    is MdBlock.Bullet -> listOf(block.text)
    is MdBlock.Numbered -> listOf(block.text)
    is MdBlock.Quote -> listOf(block.text)
    is MdBlock.Table -> block.header + block.rows.flatten()
    else -> emptyList()
}

private val PIXELS = Regex("(\\d{1,5})(?:px)?")

/** An HTML `<img>`, with the size it sets in pixels. */
internal fun pictureOf(tag: String): MdBlock.Image {
    fun pixels(name: String) =
        tagAttribute(tag, name)?.let { PIXELS.matchEntire(it.trim()) }?.groupValues?.get(1)?.toInt() ?: 0
    return MdBlock.Image(
        alt = tagAttribute(tag, "alt").orEmpty(),
        url = tagAttribute(tag, "src").orEmpty().trim(),
        width = pixels("width"),
        height = pixels("height")
    )
}
