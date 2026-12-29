package com.skeler.scanely.ui.components

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.skeler.scanely.core.common.LocalReadingTextScale
import com.skeler.scanely.core.common.ReadingTextScale
import com.skeler.scanely.core.text.MarkdownParser
import com.skeler.scanely.core.text.MdPicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import android.graphics.Color as AndroidColor

/** Every kind of block, and one inside the other, is drawn with its whole text. */
@RunWith(AndroidJUnit4::class)
class MarkdownContentDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun showOverLockScreen() {
        compose.activityRule.scenario.onActivity {
            it.setShowWhenLocked(true)
            it.setTurnScreenOn(true)
        }
    }

    @Test
    fun everyBlockIsDrawnWithItsText() {
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ExtractedTextSection(ExtractedTextState(""), MARKDOWN_SAMPLE, markdown = true, find = TextFindState())
            }
        }
        val texts = findableTexts(MarkdownParser.parse(MARKDOWN_SAMPLE)).flatten().filter { it.isNotBlank() }
        assertTrue(texts.size > 30)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText(texts.last()).fetchSemanticsNodes().isNotEmpty() }
        texts.forEach { text ->
            assertTrue(text, compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty())
        }
        compose.onNodeWithText("deep quote").assertExists()
    }

    @Test
    fun picturesAreDrawnWhereTheyStand() {
        val file = File.createTempFile("picture", ".png", compose.activity.cacheDir)
        try {
            val red = createBitmap(60, 30).apply { eraseColor(AndroidColor.RED) }
            file.outputStream().use { red.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val source = "![a](a.png)\n\ntext ![a](a.png) text\n\n| h |\n| --- |\n| ![a](a.png) |"
            compose.setContent {
                WithPictures(mapOf("a.png" to MdPicture(file, MdPicture.Format.PNG, 60, 30))) {
                    ExtractedTextSection(ExtractedTextState(""), source, markdown = true)
                }
            }
            val one = with(compose.density) { 60.dp.toPx() * 30.dp.toPx() }
            var share = 0f
            compose.waitUntil(TIMEOUT_MS) {
                val image = compose.onRoot().captureToImage().asAndroidBitmap()
                val pixels = IntArray(image.width * image.height)
                image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
                share = pixels.count { it == AndroidColor.RED } / one
                share > 2.8f
            }
            assertEquals(3f, share, 0.2f)
        } finally {
            file.delete()
        }
    }

    @Test
    fun everyTextTakesTheReadingSize() = assertFollowsReadingSize(MARKDOWN_SAMPLE, markdown = true)

    @Test
    fun theJsonViewTakesTheReadingSize() = assertFollowsReadingSize("{\"pages\": 12}", mono = true)

    private fun assertFollowsReadingSize(text: String, markdown: Boolean = false, mono: Boolean = false) {
        var scale by mutableFloatStateOf(1f)
        compose.setContent {
            CompositionLocalProvider(LocalReadingTextScale provides ReadingTextScale(scale)) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ExtractedTextSection(remember { ExtractedTextState("") }, text, markdown = markdown, mono = mono)
                }
            }
        }
        val last = if (markdown) "The note itself." else text
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithText(last, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        val before = drawnStyles()
        scale = 1.5f
        compose.waitForIdle()
        val after = drawnStyles()
        assertEquals(before.size, after.size)
        // The word count under the text is part of the screen, not of the document.
        before.zip(after).dropLast(1).forEach { (old, new) ->
            assertEquals(old.first, old.second.fontSize.value * 1.5f, new.second.fontSize.value, 0.01f)
            assertEquals(old.first, old.second.lineHeight.value * 1.5f, new.second.lineHeight.value, 0.01f)
        }
    }

    private fun drawnStyles(): List<Pair<String, TextStyle>> =
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { node ->
                val layouts = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                layouts.single().layoutInput.let { it.text.text to it.style }
            }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}

internal val MARKDOWN_SAMPLE = """
# Heading *one*

Second level
---

A paragraph with **bold**, _italic_, ~~struck~~, `code`, ==marked==, H<sub>2</sub>O, x<sup>2</sup>,
a [named link][site], https://example.com and a note[^1].

- first
  - nested
    1. counted
  - [x] done
  - [ ] open

  under the first item

3. third
4. fourth
   ```kotlin
   val x = 1
   ```

> quoted text
>
> | Key | Value |
> |:----|------:|
> | a | 1 |
>
> > deep quote

> [!WARNING]
> Mind the step

| Left | Centre | Right |
|:-----|:------:|------:|
| one | two | 3.50 |
| a longer cell | [link](https://example.com/a/very/long/address) | 12.00 |

<table><tr><th colspan="2">Merged head</th></tr><tr><td>c1</td><td>c2</td></tr></table>

${'$'}${'$'}
E = mc^2
${'$'}${'$'}

- عنصر أول من القائمة
- عنصر ثان

> اقتباس بالعربية

A long one, ${'$'}f(x) = a_0 + a_1 x + a_2 x^2 + a_3 x^3 + a_4 x^4${'$'}, and ${'$'}\frac{1}{2}mv^2${'$'} and 5 ${'$'}^\circ${'$'}C in a line.

${'$'}${'$'}
A = \begin{pmatrix} a & b \\ c & d \end{pmatrix}
${'$'}${'$'}

```json
{"pages": 12}
```

***

[^1]: The note itself.

[site]: https://example.com "Example"
""".trim()
