package com.skeler.scanely.ui.components

import android.graphics.Color.WHITE
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.get
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.skeler.scanely.core.text.MarkdownHtml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer

/** Equations are drawn into the lines of a text, which make room for them. */
@RunWith(AndroidJUnit4::class)
class EquationTextDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, color = Color.Black)
    private val colors = MarkdownColors(Color.Blue, Color.Gray, Color.Yellow)

    @Before
    fun showOverLockScreen() {
        compose.activityRule.scenario.onActivity {
            it.setShowWhenLocked(true)
            it.setTurnScreenOn(true)
        }
    }

    private fun styled(source: String) = styledMarkdown(source, colors, EquationWriter(compose.activity, widest = 20f))

    private fun heights(source: String): List<Float> {
        val layout = mutableStateOf<TextLayoutResult?>(null)
        compose.setContent {
            val fitted = fitted(styled(source), style, Color.Black)
            Box(Modifier.width(260.dp)) {
                Text(
                    fitted.text,
                    style = fitted.style,
                    inlineContent = fitted.equations?.content.orEmpty(),
                    onTextLayout = { layout.value = it }
                )
            }
        }
        return compose.runOnIdle { layout.value!!.let { l -> (0 until l.lineCount).map { l.getLineBottom(it) - l.getLineTop(it) } } }
    }

    @Test
    fun onlyTheLineWithTheTallEquationGrows() {
        val words = "Some ordinary words that are here only to fill a line or two of it."
        val heights = heights("$words Then \$\\frac{x^2}{\\sqrt{y}}\$ comes. $words $words")
        val set = with(compose.density) { style.lineHeight.toPx() }
        val tall = heights.filter { it > set * 1.2f }
        assertEquals("$heights", 1, tall.size)
        heights.filter { it !in tall }.forEach { assertEquals("$heights", set, it, set * 0.12f) }
    }

    @Test
    fun anEquationIsDrawn() {
        compose.setContent {
            val equation = displayEquation("\\frac{a}{b}", compose.activity)
            Box(Modifier.testTag("drawn").background(Color.White)) { EquationText(equation, style.copy(fontSize = 40.sp)) }
        }
        val image = compose.onNodeWithTag("drawn").captureToImage().asAndroidBitmap()
        val rows = (0 until image.height).filter { y -> (0 until image.width).any { x -> image[x, y] != WHITE } }
        assertTrue("${rows.size} rows of ${image.height}", rows.size > image.height / 2)
        val line = (0 until image.width).count { x -> rows.any { y -> image[x, y] != WHITE } }
        assertTrue("as wide as its line", line > image.width / 2)
    }

    @Test
    fun aMatchInAnEquationMarksAllOfIt() {
        val text = styled("The mean \$\\bar{x} = \\frac{1}{n}\$ of it")
        val place = text.places.single()
        var layer: EquationLayer? = null
        compose.setContent { layer = fitted(text, style, Color.Black).equations }
        compose.waitForIdle()
        assertEquals(place, layer!!.whole(place.first + 1..place.first + 1))
        assertEquals(0..2, layer!!.whole(0..2))
    }

    @Test
    fun aPrintedPageHasTheFontOfItsEquations() {
        val page = MarkdownHtml.render("The root \$\\sqrt{x}\$") { mathFont(compose.activity) }
        val font = page.substringAfter("base64,").substringBefore(")")
        assertEquals(0x00010000, ByteBuffer.wrap(Base64.decode(font, Base64.DEFAULT)).int)
    }
}
