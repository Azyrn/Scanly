/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

import com.skeler.scanely.core.pdfeditor.engine.PdfiumLink
import com.skeler.scanely.core.pdfeditor.engine.PdfiumPage
import com.skeler.scanely.core.pdfeditor.engine.PdfiumRule
import com.skeler.scanely.core.pdftools.pdf2office.LayoutBox
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactPageLayout

/**
 * A picture on the page in points from the page's top left, and the path the Markdown links to
 * when pictures are exported (null leaves it out).
 */
class MdImage(val left: Float, val top: Float, val right: Float, val bottom: Float, val path: String?)

/**
 * One page as the converter reads it: its text ([layout], from [DocumentConverter.layout], or for a
 * page without a text layer what OCR read from its picture, then [ocr] is set and the output marks
 * the page, because recognition can't be exact), its links and its pictures.
 */
class MdPage(
    val layout: ExactPageLayout,
    val links: List<PdfiumLink> = emptyList(),
    val images: List<MdImage> = emptyList(),
    val ocr: Boolean = false,
    /** The page's ruling lines ([PdfiumPage.rules]): a table they draw is a table, whatever its cells hold. */
    val rules: List<PdfiumRule> = emptyList(),
    val tableRegions: List<LayoutBox>? = null
)

/**
 * [pageMarkers]: an HTML comment before each page's text, so a reader can cite the page.
 * [removeEdgeText]: the user's "Remove headers and footers" switch; on a one-page PDF it also drops short text
 * set apart at the edges ([MdEdgeText]), which is otherwise kept as content.
 */
class DocumentOptions(val pageMarkers: Boolean = false, val removeEdgeText: Boolean = false)
