/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdf

import com.skeler.scanely.core.text.MdBlock
import com.skeler.scanely.core.text.MdPicture
import com.skeler.scanely.core.text.MdPictures
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Word's units in a page pixel and in a twentieth of a point. */
private const val EMU_PER_PIXEL = 9525
private const val EMU_PER_TWIP = 635

/** What an A4 page has between its margins, less a line. */
private const val MAX_HEIGHT = (16838 - 2 * 720 - 400) * EMU_PER_TWIP / EMU_PER_PIXEL.toFloat()

/** The width between the page's margins, in page pixels. */
internal const val WORD_CONTENT_PIXELS = WORD_CONTENT_TWIPS * EMU_PER_TWIP / EMU_PER_PIXEL.toFloat()

/** The namespaces a document with pictures names, besides Word's own. */
internal const val WORD_PICTURE_NAMESPACES =
    "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"" +
        " xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\"" +
        " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"" +
        " xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\""

/** The pictures shown in one Word file, each kept in it once however often it is shown. */
internal class WordPictures(private val pictures: MdPictures = emptyMap()) {
    private val used = LinkedHashMap<String, MdPicture>()
    private var shown = 0

    /** Each one's place in the file's `word` folder, in the order of the ids the document names. */
    val targets: List<String> get() = used.values.mapIndexed { index, picture -> target(index, picture) }

    /** Null when there is none, and its name is written instead. */
    fun run(image: MdBlock.Image, maxWidth: Float = WORD_CONTENT_PIXELS): String? {
        val picture = pictures[image.url] ?: return null
        used.getOrPut(image.url) { picture }
        val size = picture.sizeIn(image).within(maxWidth, MAX_HEIGHT).scaled(EMU_PER_PIXEL.toFloat())
        return wordPicture(
            relation = used.keys.indexOf(image.url) + 1,
            id = ++shown,
            name = image.alt.ifBlank { "Picture $shown" },
            cx = size.width.toLong(),
            cy = size.height.toLong()
        )
    }

    fun writeTo(zip: ZipOutputStream) = used.values.forEachIndexed { index, picture ->
        zip.putNextEntry(ZipEntry("word/" + target(index, picture)))
        picture.file.inputStream().use { it.copyTo(zip) }
        zip.closeEntry()
    }

    private fun target(index: Int, picture: MdPicture) = "media/image${index + 1}.${picture.format.extension}"
}

/** A run that is the picture with the relationship id [relation], in Word's own units. */
internal fun wordPicture(relation: Int, id: Int, name: String, cx: Long, cy: Long): String {
    val title = escapeXml(name)
    return "<w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">" +
        "<wp:extent cx=\"$cx\" cy=\"$cy\"/><wp:docPr id=\"$id\" name=\"$title\"/><a:graphic>" +
        "<a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic>" +
        "<pic:nvPicPr><pic:cNvPr id=\"0\" name=\"$title\"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill>" +
        "<a:blip r:embed=\"rId$relation\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr>" +
        "<a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>" +
        "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData>" +
        "</a:graphic></wp:inline></w:drawing></w:r>"
}
