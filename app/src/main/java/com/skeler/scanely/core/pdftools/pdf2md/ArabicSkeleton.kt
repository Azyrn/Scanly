/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

/**
 * Arabic letters by their skeleton (rasm): the shape left without dots and hamza. Letters that differ
 * only by their dots share one, so "ض" and "ص", "ة" and "ه", "ي" and "ٮ" compare alike.
 */
internal object ArabicSkeleton {
    private val classes = mapOf(
        'B' to "بتثنيىئٮںپ",
        'H' to "جحخچ",
        'D' to "دذ",
        'R' to "رزژ",
        'S' to "سش",
        'C' to "صض",
        'T' to "طظ",
        'E' to "عغ",
        'F' to "فقڡٯڤ",
        'O' to "هةۀ",
        'A' to "اأإآٱء",
        'W' to "وؤ",
        'K' to "كکگ"
    )
    private val skeleton: Map<Int, Int> = buildMap {
        for ((key, letters) in classes) letters.forEach { put(it.code, key.code) }
    }

    fun of(code: Int): Int = skeleton[code] ?: code
}
