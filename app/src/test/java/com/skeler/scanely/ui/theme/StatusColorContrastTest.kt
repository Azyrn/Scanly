package com.skeler.scanely.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.skeler.scanely.ui.components.product.inkOn
import com.skeler.scanely.ui.components.product.novaColor
import com.skeler.scanely.ui.components.product.nutriScoreColor
import com.skeler.scanely.ui.pdfeditor.VerdictAmberDark
import com.skeler.scanely.ui.pdfeditor.VerdictAmberLight
import com.skeler.scanely.ui.pdfeditor.VerdictGreenDark
import com.skeler.scanely.ui.pdfeditor.VerdictGreenLight
import org.junit.Assert.assertTrue
import org.junit.Test

/** The colours that do not come from the scheme still have to be readable on every palette. */
class StatusColorContrastTest {

    private fun assertReadable(what: String, text: Color, background: Color) {
        val (hi, lo) = listOf(text.luminance(), background.luminance()).sortedDescending()
        val ratio = (hi + 0.05) / (lo + 0.05)
        assertTrue("$what contrast $ratio", ratio >= 4.5)
    }

    @Test
    fun signatureVerdictsAreReadableOnTheirCard() {
        SeedPalettes.ALL.forEach { seed ->
            val light = seedColorScheme(seed, dark = false).surfaceContainerHigh
            val dark = seedColorScheme(seed, dark = true).surfaceContainerHigh
            assertReadable("${seed.name} light green", VerdictGreenLight, light)
            assertReadable("${seed.name} light amber", VerdictAmberLight, light)
            assertReadable("${seed.name} dark green", VerdictGreenDark, dark)
            assertReadable("${seed.name} dark amber", VerdictAmberDark, dark)
        }
    }

    @Test
    fun gradesAreReadableOnTheirBadge() {
        val badges = listOf("A", "B", "C", "D", "E", "?").map { it to nutriScoreColor(it) } +
            (0..4).map { "NOVA $it" to novaColor(it) }
        badges.forEach { (grade, color) -> assertReadable(grade, inkOn(color), color) }
    }
}
