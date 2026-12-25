package com.skeler.scanely.core.pdftools

import com.skeler.scanely.core.pdfeditor.engine.CompressionSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TargetSizeSearchTest {

    private val kept = mutableSetOf<Int>()
    private var mostKept = 0
    private var passes = 0

    /** Runs the search over a made-up document whose size depends only on the settings. */
    private suspend fun search(target: Long, size: (CompressionSettings) -> Long): SizeAttempt<Int> {
        kept.clear()
        passes = 0
        mostKept = 0
        return TargetSizeSearch.run(
            target,
            attempt = { settings, pass ->
                assertEquals("passes are numbered in order", passes, pass)
                passes++
                kept += pass
                mostKept = maxOf(mostKept, kept.size)
                SizeAttempt(size(settings), pass)
            },
            discard = { assertTrue("discarded twice", kept.remove(it)) }
        )
    }

    /** A scan: pixels times bytes per pixel. */
    private fun scan(settings: CompressionSettings): Long =
        if (!settings.touchesImages) {
            20 * MB
        } else {
            (12 * MB * (settings.targetDpi / 300.0) * (settings.targetDpi / 300.0) * settings.jpegQuality / 90.0).toLong()
        }

    @Test
    fun aLosslessFitIsTakenWithoutTouchingAnImage() = runTest {
        val best = search(5 * MB) { if (it.touchesImages) error("images touched") else 4 * MB }

        assertEquals(4 * MB, best.bytes)
        assertEquals(1, passes)
    }

    @Test
    fun aScanLandsJustUnderEachLimit() = runTest {
        listOf(1L, 2L, 5L, 10L).forEach { limit ->
            val best = search(limit * MB, ::scan)

            assertTrue("${best.bytes} over $limit MB", best.bytes <= limit * MB)
            assertTrue("${best.bytes} wastes the $limit MB allowed", best.bytes >= limit * MB * 0.85)
            assertEquals("only the result is kept", setOf(best.output), kept)
            assertTrue("$mostKept files kept at once", mostKept <= 2)
            assertTrue("$passes passes", passes <= TargetSizeSearch.MAX_PASSES)
        }
    }

    @Test
    fun anImpossibleTargetReturnsTheSmallestSeen() = runTest {
        val scanned = search(1_000, ::scan)
        assertEquals(scan(TargetSizeSearch.settingsAt(Int.MAX_VALUE)), scanned.bytes)
        assertEquals(setOf(scanned.output), kept)
        assertEquals("told after two passes, not eight", 2, passes)

        // Re-encoding can grow a file of tiny pictures: then the lossless copy is the smallest.
        val text = search(1_000) { if (it.touchesImages) 300_000 else 250_000 }
        assertEquals(250_000, text.bytes)
        assertEquals(setOf(text.output), kept)
    }

    /** Sizes step where images start to be resampled, and need not fall evenly; a fit must still be a fit. */
    @Test
    fun aSizeThatFallsInStepsStillEndsUnderTheTarget() = runTest {
        val best = search(3 * MB) { if (it.targetDpi > 150 || !it.touchesImages) 9 * MB else 1 * MB }

        assertEquals(1 * MB, best.bytes)
        assertEquals(setOf(best.output), kept)
    }

    @Test
    fun strengthOnlyEverLowersQualityAndResolution() {
        val all = (0..63).map(TargetSizeSearch::settingsAt)

        all.zipWithNext { gentler, stronger ->
            assertTrue(stronger.jpegQuality <= gentler.jpegQuality)
            assertTrue(stronger.targetDpi <= gentler.targetDpi)
        }
        assertTrue(all.all { it.jpegQuality in CompressionSettings.MIN_QUALITY..CompressionSettings.MAX_QUALITY })
    }

    private companion object {
        const val MB = 1_000_000L
    }
}
