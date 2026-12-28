/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import com.skeler.scanely.core.pdfeditor.engine.PdfiumChar
import com.skeler.scanely.core.pdfeditor.model.OfficialFont
import com.skeler.scanely.core.pdftools.pdf2office.exact.OfficeFamily
import org.json.JSONObject

/** The bundled face that stands in for a font a form names, down to its weight: many official forms ask for bold. */
data class PrintFace(
    val family: OfficeFamily = OfficeFamily.ARIAL,
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
    val isNarrow: Boolean = false
) {
    val asset: String get() = family.asset(isBold, isItalic)

    companion object {
        /** [name] is a font's own name or the short one Acrobat gives it in a form; [flags] its descriptor's. */
        fun named(name: String, flags: Int = 0): PrintFace {
            val full = SHORT_NAMES[name] ?: name
            return PrintFace(
                // Myriad, Adobe's own form font, has Calibri's widths and shapes rather than Arial's.
                family = if (full.contains("myriad", ignoreCase = true)) {
                    OfficeFamily.CALIBRI
                } else {
                    OfficeFamily.of(full, flags)
                },
                isBold = OfficeFamily.isBold(full, flags, 0),
                isItalic = OfficeFamily.isItalic(full, flags),
                isNarrow = NARROW.containsMatchIn(full)
            )
        }

        /** The faces of a form's own [fonts], by the names its fields call them. */
        internal fun table(fonts: JSONObject?): Map<String, PrintFace> =
            fonts?.keys()?.asSequence().orEmpty().associateWith { key ->
                val font = fonts!!.getJSONObject(key)
                named(font.optString("name").ifEmpty { key }, font.optInt("flags"))
            }

        private val SHORT_NAMES = mapOf(
            "Helv" to "Helvetica",
            "HeBo" to "Helvetica-Bold",
            "HeOb" to "Helvetica-Oblique",
            "HeBO" to "Helvetica-BoldOblique",
            "TiRo" to "Times-Roman",
            "TiBo" to "Times-Bold",
            "TiIt" to "Times-Italic",
            "TiBI" to "Times-BoldItalic",
            "Cour" to "Courier",
            "CoBo" to "Courier-Bold",
            "CoOb" to "Courier-Oblique",
            "CoBO" to "Courier-BoldOblique"
        )
        private val NARROW = Regex("narrow|cond|-cn", RegexOption.IGNORE_CASE)
    }
}

/** The font most of a page is printed in; null when too little of it is text, as on a scan. */
internal fun printedFont(chars: List<PdfiumChar>): OfficialFont? {
    // A scan's searchable text is there but not drawn, in a font that says nothing.
    val seen = chars.filter { it.renderMode != INVISIBLE && !Character.isWhitespace(it.code) }
    if (seen.size < MIN_PRINT) return null
    val (name, flags) = seen.groupingBy { it.font to it.fontFlags }.eachCount().maxBy { it.value }.key
    val family = PrintFace.named(name, flags).family
    return OfficialFont.entries.first { it.metricEquivalent == family.officeName }
}

private const val INVISIBLE = 3
private const val MIN_PRINT = 20
