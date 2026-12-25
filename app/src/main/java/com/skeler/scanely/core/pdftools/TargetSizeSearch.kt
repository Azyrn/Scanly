/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools

import com.skeler.scanely.core.pdfeditor.engine.CompressionLevel
import com.skeler.scanely.core.pdfeditor.engine.CompressionSettings
import kotlin.math.pow
import kotlin.math.roundToInt

/** One finished compression pass: the size it reached and what it wrote. */
internal data class SizeAttempt<T>(val bytes: Long, val output: T)

/**
 * Finds the best-looking compression that fits a size.
 *
 * Every pass is a real compression, never an estimate, so the size reported is the size delivered.
 * Resolution and JPEG quality go down together: quality alone leaves a phone scan several times
 * larger than it needs to be and covers it in blocks long before it is small.
 */
internal object TargetSizeSearch {

    /** Lossless, the strongest, then a bisection of what lies between. */
    const val MAX_PASSES = 2 + 6

    private const val STRONGEST = 63

    private const val GENTLE_DPI = 300.0
    private const val STRONG_DPI = 80.0
    private const val GENTLE_QUALITY = 90
    private const val STRONG_QUALITY = 32

    /** Small enough to reach the logos and stamps that add up in a file with thousands of them. */
    private const val MIN_IMAGE_EDGE = 32

    /** A fit this close to the target has no visible quality left to win. */
    private const val CLOSE_ENOUGH = 0.92

    /** [strength] 0 is barely touched, [STRONGEST] is as far as a scanned page stays readable. */
    fun settingsAt(strength: Int): CompressionSettings {
        val t = strength.coerceIn(0, STRONGEST) / STRONGEST.toDouble()
        return CompressionSettings(
            jpegQuality = (GENTLE_QUALITY + (STRONG_QUALITY - GENTLE_QUALITY) * t).roundToInt(),
            minImageEdge = MIN_IMAGE_EDGE,
            targetDpi = (GENTLE_DPI * (STRONG_DPI / GENTLE_DPI).pow(t)).roundToInt()
        )
    }

    /**
     * The gentlest result of at most [targetBytes], or the smallest one reached when none fits.
     * [attempt] gets the settings and the pass number; every result but the one returned goes to
     * [discard] as soon as it is beaten, so no more than two are ever kept.
     */
    suspend fun <T> run(
        targetBytes: Long,
        attempt: suspend (settings: CompressionSettings, pass: Int) -> SizeAttempt<T>,
        discard: (T) -> Unit
    ): SizeAttempt<T> {
        var pass = 0
        val lossless = attempt(CompressionLevel.LOSSLESS.settings, pass++)
        if (lossless.bytes <= targetBytes) return lossless

        val strongest = attempt(settingsAt(STRONGEST), pass++)
        if (strongest.bytes > targetBytes) {
            val smallest = minOf(lossless, strongest, compareBy { it.bytes })
            discard((if (smallest === strongest) lossless else strongest).output)
            return smallest
        }
        discard(lossless.output)

        var best = strongest
        var tooLarge = -1
        var fits = STRONGEST
        while (fits - tooLarge > 1 && best.bytes < targetBytes * CLOSE_ENOUGH && pass < MAX_PASSES) {
            val strength = (tooLarge + fits) / 2
            val next = attempt(settingsAt(strength), pass++)
            if (next.bytes <= targetBytes) {
                discard(best.output)
                best = next
                fits = strength
            } else {
                discard(next.output)
                tooLarge = strength
            }
        }
        return best
    }
}
