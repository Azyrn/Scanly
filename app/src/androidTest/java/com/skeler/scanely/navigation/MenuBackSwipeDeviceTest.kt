package com.skeler.scanely.navigation

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A back swipe over an open menu closes the menu on its first touch, while the system keeps sending
 * back progress to the menu's window. navigationevent 1.1.x threw "This input is not added to any
 * dispatcher" there and took the app down. Real time and real input: the crash needs both.
 */
@RunWith(AndroidJUnit4::class)
class MenuBackSwipeDeviceTest {

    @Test
    fun aBackSwipeOverAnOpenMenuClosesItWithoutCrashing() {
        val open = mutableStateOf(false)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            var width = 0
            var height = 0
            scenario.onActivity { activity ->
                width = activity.windowManager.currentWindowMetrics.bounds.width()
                height = activity.windowManager.currentWindowMetrics.bounds.height()
                activity.setContent {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        Box {
                            Text("anchor")
                            DropdownMenu(expanded = open.value, onDismissRequest = { open.value = false }) {
                                DropdownMenuItem(text = { Text("item") }, onClick = {})
                            }
                        }
                    }
                }
            }
            for (durationMs in listOf(150, 270, 390, 510)) {
                scenario.onActivity { open.value = true }
                SystemClock.sleep(MENU_OPENS_MS)
                shell("input swipe 3 ${height / 2} ${width / 2} ${height / 2} $durationMs")
                SystemClock.sleep(MENU_CLOSES_MS)
                scenario.onActivity { assertFalse("menu still open after a $durationMs ms swipe", open.value) }
            }
        }
    }

    /** Runs [command] and waits for it to end. */
    private fun shell(command: String) {
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
    }

    private companion object {
        const val MENU_OPENS_MS = 500L
        const val MENU_CLOSES_MS = 700L
    }
}
