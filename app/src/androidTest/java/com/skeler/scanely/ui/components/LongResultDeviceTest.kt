package com.skeler.scanely.ui.components

import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A 100-page scan opens without freezing the screen, and all of it can still be scrolled to. */
@RunWith(AndroidJUnit4::class)
class LongResultDeviceTest {
    // No Compose test rule: it would drive the frames from its own clock.
    @get:Rule
    val activity = ActivityScenarioRule(ComponentActivity::class.java)

    @Before
    fun showOverLockScreen() {
        activity.scenario.onActivity {
            it.setShowWhenLocked(true)
            it.setTurnScreenOn(true)
        }
    }

    @Test
    fun plainTextOpensSmoothly() = opensSmoothly("plain") { Section(it) }

    @Test
    fun markdownOpensSmoothly() = opensSmoothly("markdown") { Section(it, markdown = true) }

    @Test
    fun jsonOpensSmoothly() = opensSmoothly("json") { Section(it, mono = true) }

    @Test
    fun tableOpensSmoothly() = opensSmoothly("table", TABLE) { Section(it, markdown = true) }

    @Test
    fun equationsAndCodeOpenSmoothly() = opensSmoothly("equations", LESSON) { Section(it, markdown = true) }

    /** A file the Markdown reader opens may have no blank line in it: a log, or words from an old program. */
    @Test
    fun oneEndlessParagraphOpensSmoothly() = opensSmoothly("paragraph", LOG) { Section(it, markdown = true) }

    @Test
    fun theLongestFileOpensSmoothly() = opensSmoothly("longest", LONGEST) { Section(it, markdown = true) }

    private fun opensSmoothly(name: String, document: String = DOCUMENT, content: @Composable (String) -> Unit) {
        val shown = mutableStateOf("warm up")
        val scroll = ScrollState(0)
        val stall = MainStall()
        activity.scenario.onActivity {
            it.setContent { Column(Modifier.fillMaxSize().verticalScroll(scroll)) { content(shown.value) } }
        }
        SystemClock.sleep(SETTLE_MS)
        val before = heapMb()
        activity.scenario.onActivity {
            stall.start()
            shown.value = document
        }
        SystemClock.sleep(OPEN_MS)
        activity.scenario.onActivity { stall.stop() }
        val report = "$name: longest stall ${stall.worstMs} ms, heap +${heapMb() - before} MB, ${scroll.maxValue} px tall"
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("stream", "\n$report") })
        assertTrue("$name never showed the document", scroll.maxValue > 0)
        assertTrue("$name froze for ${stall.worstMs} ms", stall.worstMs < MAX_STALL_MS)
    }

    private fun heapMb(): Long {
        Runtime.getRuntime().gc()
        SystemClock.sleep(SETTLE_MS)
        val java = Runtime.getRuntime().run { totalMemory() - freeMemory() }
        return (java + Debug.getNativeHeapAllocatedSize()) / (1024 * 1024)
    }

    /** The longest the main looper went without running a 2 ms heartbeat. */
    private class MainStall {
        private val handler = Handler(Looper.getMainLooper())
        private var last = 0L
        private var running = false
        var worstMs = 0L
        private val beat = object : Runnable {
            override fun run() {
                val now = SystemClock.uptimeMillis()
                worstMs = maxOf(worstMs, now - last)
                last = now
                if (running) handler.postDelayed(this, 2)
            }
        }

        fun start() {
            last = SystemClock.uptimeMillis()
            running = true
            handler.post(beat)
        }

        fun stop() {
            running = false
        }
    }

    private companion object {
        const val SETTLE_MS = 500L
        const val OPEN_MS = 4_000L
        const val MAX_STALL_MS = 400L
    }
}

/** Blocks are added while the reader scrolls, so the end must still be reachable. */
@RunWith(AndroidJUnit4::class)
class LongResultScrollTest {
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
    fun plainText() = scrollsToTheEnd { Section(it) }

    @Test
    fun markdown() = scrollsToTheEnd { Section(it, markdown = true) }

    @Test
    fun json() = scrollsToTheEnd { Section(it, mono = true) }

    @Test
    fun equationsAndCode() = scrollsToTheEnd(LESSON) { Section(it, markdown = true) }

    @Test
    fun table() = scrollsToTheEnd(TABLE) { Section(it, markdown = true) }

    private fun scrollsToTheEnd(document: String = DOCUMENT, content: @Composable (String) -> Unit) {
        val scroll = ScrollState(0)
        compose.setContent { Column(Modifier.fillMaxSize().verticalScroll(scroll)) { content(document) } }
        compose.waitUntil(TIMEOUT_MS) {
            compose.runOnIdle { scroll.dispatchRawDelta(SCROLL_STEP_PX) }
            compose.onAllNodesWithText(LAST_LINE, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private companion object {
        const val SCROLL_STEP_PX = 4_000f
        const val TIMEOUT_MS = 30_000L
    }
}

@Composable
private fun Section(text: String, markdown: Boolean = false, mono: Boolean = false) {
    ExtractedTextSection(remember { ExtractedTextState("") }, text, markdown = markdown, mono = mono)
}

private const val PAGES = 100
private const val PARAGRAPHS = 15
private const val ROWS = 800
private const val LAST_LINE = "The last line of the document."

private val DOCUMENT = buildString {
    repeat(PAGES) { page ->
        append("## Page ${page + 1}\n\n")
        repeat(PARAGRAPHS) {
            append("Paragraph $it of **page ${page + 1}** with enough words to fill two or three lines on a phone, as scans do.\n\n")
        }
    }
    append(LAST_LINE)
}

/** Pages of a textbook: every paragraph has equations in it, and every page some alone, and a program. */
private val LESSON = buildString {
    repeat(PAGES) { page ->
        append("## Lesson ${page + 1}\n\n")
        repeat(PARAGRAPHS) {
            append("The root \\(x_{$it} = \\sqrt{b^2 - 4ac}\\) and the mean \\(\\bar{x} = \\frac{1}{n}\\sum x_i\\) of it.\n\n")
        }
        append("\\[\\int_0^\\infty e^{-x^2}\\,dx = \\frac{\\sqrt{\\pi}}{2} + $page\\]\n\n")
        append("```kotlin\nfun area(r: Double): Double = PI * r * r // page $page\nval text = \"$page\"\n```\n\n")
    }
    append(LAST_LINE)
}

private const val FILE_CHARS = 2_000_000
private val LOG = "12:00:01 a line of a log, as long as they usually are, with nothing to set it apart\n".let {
    it.repeat(FILE_CHARS / it.length)
}
private val LONGEST = DOCUMENT.repeat(FILE_CHARS / DOCUMENT.length)

private val TABLE = buildString {
    append("| No | Item | Amount |\n|---|---|---|\n")
    repeat(ROWS) { append("| $it | Item number $it of the list | ${it * 3}.00 |\n") }
    append("| end | $LAST_LINE | 0 |\n")
}
