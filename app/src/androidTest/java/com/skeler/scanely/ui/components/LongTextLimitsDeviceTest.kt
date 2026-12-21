package com.skeler.scanely.ui.components

import android.os.Bundle
import android.os.Parcel
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Android passes saved state and the clipboard through a buffer of about 1 MB; a long scan is bigger. */
@RunWith(AndroidJUnit4::class)
class LongTextLimitsDeviceTest {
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
    fun editingALongResultKeepsItsTextOutOfTheSavedState() {
        activity.scenario.onActivity {
            it.setContent {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    EditableReadableText(value = "A line of a scan.\n".repeat(LINES), onValueChange = {})
                }
            }
        }
        SystemClock.sleep(SETTLE_MS)
        var bytes = 0
        activity.scenario.onActivity {
            val state = Bundle()
            InstrumentationRegistry.getInstrumentation().callActivityOnSaveInstanceState(it, state)
            val parcel = Parcel.obtain()
            parcel.writeBundle(state)
            bytes = parcel.dataSize()
            parcel.recycle()
        }
        assertTrue("saved state is $bytes bytes", bytes < MAX_STATE_BYTES)
    }

    @Test
    fun copyingATextTheClipboardCannotTakeDoesNotCrash() {
        activity.scenario.onActivity { copyText(it, "نص طويل من مستند ممسوح ضوئيا. ".repeat(REPEATS)) }
    }

    private companion object {
        const val LINES = 4_000
        const val REPEATS = 60_000
        const val SETTLE_MS = 3_000L
        const val MAX_STATE_BYTES = 20_000
    }
}
