package com.skeler.scanely.ui.components

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SnowfallTest {

    private val width = 1080f
    private val height = 2340f
    private val unit = 2.8125f

    @Test
    fun `a flake only jumps to another column while it is off the stage`() {
        val step = 1 / 60.0
        FLAKES.forEach { flake ->
            var before = flake.at(0.0, width, height, unit)
            val half = flake.sizeDp * unit / 2
            repeat(60 * 240) { frame ->
                val now = flake.at((frame + 1) * step, width, height, unit)
                if (now.y < before.y) {
                    assertTrue("left at ${before.y}", before.y >= height + half - 3)
                    assertTrue("came in at ${now.y}", now.y <= -half + 3)
                } else {
                    assertTrue("fell ${now.y - before.y}", now.y - before.y < 3)
                    assertTrue("swayed ${now.x - before.x}", abs(now.x - before.x) < 1.5f)
                }
                before = now
            }
        }
    }

    /** Frame time counts from boot: a phone up for weeks must see the same fall as one just started. */
    @Test
    fun `the fall stays smooth after weeks of uptime`() {
        val weeks = 60 * 24 * 3600.0
        FLAKES.forEach { flake ->
            val fallen = (0 until 60).map { flake.at(weeks + it / 60.0, width, height, unit).y }.zipWithNext { a, b -> b - a }
                .filter { it > 0 }
            assertEquals(flake.fallDp * unit / 60, fallen.average(), 0.01)
            assertTrue(fallen.max() - fallen.min() < 0.01)
        }
    }

    @Test
    fun `snow covers the whole stage at any time`() {
        for (second in 0..600 step 5) {
            val seen = FLAKES.map { it.at(second.toDouble(), width, height, unit) }
            val quarters = seen.groupBy { (it.y / height * 4).toInt().coerceIn(0, 3) }
            assertEquals("at $second s", 4, quarters.size)
            assertTrue("at $second s", seen.any { it.x < width / 3 } && seen.any { it.x > width * 2 / 3 })
        }
    }
}
