package com.skeler.scanely.ui.components

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Changing how a result is shown never passes through an empty screen. */
@RunWith(AndroidJUnit4::class)
class ResultViewSwitchDeviceTest {
    private enum class View { TEXT, MARKDOWN, JSON }

    // No Compose test rule: it would wait for the background parse and never see the frames before it.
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
    fun shortResultStaysOnScreen() = staysOnScreen(paragraphs = 30)

    @Test
    fun longResultStaysOnScreen() = staysOnScreen(paragraphs = 1_500)

    @Test
    fun aCancelledEditLeavesTheTextWhereItWas() {
        val state = ExtractedTextState("")
        val heights = mutableListOf<Int>()
        activity.scenario.onActivity {
            it.setContent {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    ExtractedTextSection(
                        state = state,
                        text = (1..300).joinToString("\n\n") { part -> "Paragraph $part" },
                        markdown = true,
                        modifier = Modifier.onSizeChanged { size -> heights += size.height }
                    )
                }
            }
        }
        SystemClock.sleep(SETTLE_MS)
        activity.scenario.onActivity { state.editing = true }
        SystemClock.sleep(SETTLE_MS)
        activity.scenario.onActivity {
            heights.clear()
            state.editing = false
        }
        SystemClock.sleep(SETTLE_MS)
        activity.scenario.onActivity {
            assertTrue("The text came back piece by piece: $heights", heights.min() > it.resources.displayMetrics.heightPixels)
        }
    }

    private fun staysOnScreen(paragraphs: Int) {
        val document = (1..paragraphs).joinToString("\n\n") { "## Part $it\n\nParagraph $it of the document." }
        val view = mutableStateOf(View.TEXT)
        val heights = mutableListOf<Int>()
        var screen = 0
        activity.scenario.onActivity {
            screen = it.resources.displayMetrics.heightPixels
            it.setContent {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    ExtractedTextSection(
                        state = remember { ExtractedTextState("") },
                        text = document,
                        markdown = view.value == View.MARKDOWN,
                        mono = view.value == View.JSON,
                        modifier = Modifier.onSizeChanged { size -> heights += size.height }
                    )
                }
            }
        }
        SystemClock.sleep(SETTLE_MS)
        activity.scenario.onActivity {
            assertTrue("The first view never filled the screen: $heights", heights.last() > screen * FILLED)
            heights.clear()
        }
        listOf(View.MARKDOWN, View.JSON, View.TEXT, View.MARKDOWN).forEach { next ->
            activity.scenario.onActivity { view.value = next }
            SystemClock.sleep(SETTLE_MS)
        }
        activity.scenario.onActivity {
            assertTrue("The views never changed: $heights", heights.isNotEmpty())
            assertTrue("The text went away between views: $heights", heights.min() > screen * FILLED)
        }
    }

    private companion object {
        // The rest of the screen is the title, the view chips and the action bar.
        const val FILLED = 0.7f
        const val SETTLE_MS = 600L
    }
}
