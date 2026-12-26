package com.skeler.scanely.ui.motion

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.skeler.scanely.ui.scan.AutoCapture
import com.skeler.scanely.ui.screens.rememberLast
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MotionStateDeviceTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun aPanelFadingOutKeepsWhatItShowed() {
        var clock by mutableStateOf<String?>("1:23")
        rule.mainClock.autoAdvance = false
        rule.setContent {
            AnimatedContent(clock != null, label = "panel") { recording ->
                if (recording) Text(rememberLast(clock) ?: "0:00") else Text("start")
            }
        }
        rule.mainClock.advanceTimeByFrame()
        clock = null
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        rule.onNodeWithText("start").assertExists()
        rule.onNodeWithText("1:23").assertExists()
        rule.onNodeWithText("0:00").assertDoesNotExist()
    }
}

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AutoCaptureCountdownDeviceTest {

    /** The system's "Remove animations": every animation takes no time. */
    private object NoAnimations : MotionDurationScale {
        override val scaleFactor = 0f
    }

    @get:Rule
    val still = createComposeRule(effectContext = NoAnimations)

    @Test
    fun theAutoCaptureCountdownRunsInRealTimeWithAnimationsRemoved() {
        var captures = 0
        still.mainClock.autoAdvance = false
        still.setContent {
            MaterialTheme {
                val progress = remember { Animatable(0f) }
                AutoCapture(progress, armed = true, steady = true, windowMillis = WINDOW_MS) { captures++ }
            }
        }
        still.mainClock.advanceTimeBy(WINDOW_MS / 2)
        still.runOnIdle { assertEquals("half way through the countdown", 0, captures) }
        still.mainClock.advanceTimeBy(WINDOW_MS)
        still.runOnIdle { assertEquals("after the countdown", 1, captures) }
    }

    private companion object {
        const val WINDOW_MS = 800L
    }
}
