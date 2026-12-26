package com.skeler.scanely.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.skeler.scanely.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The formats behind the save button: a panel like the result menu's, over the bar and not on it. */
@RunWith(AndroidJUnit4::class)
class ExportPanelDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val picked = mutableListOf<TextExportFormat>()

    @Before
    fun showOverLockScreen() {
        compose.activityRule.scenario.onActivity {
            it.setShowWhenLocked(true)
            it.setTurnScreenOn(true)
        }
    }

    private fun show(direction: LayoutDirection = LayoutDirection.Ltr) {
        val content = ExportContent("no table in here")
        val export = ResultExport(content, PADDLE_EXPORT_FORMATS, unavailableFormats(content)) { _, format -> picked += format }
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                val panel = rememberPanelState()
                Box(Modifier.fillMaxSize()) {
                    Column(Modifier.align(Alignment.BottomCenter)) {
                        ResultActionBar(ExtractedTextState(""), content.text, onExport = panel::open, onCopy = {}, onSaveEdit = {})
                    }
                    ExportPanel(panel, export)
                }
            }
        }
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("PDF").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("PDF").assertIsNotDisplayed()
        save().performClick()
        compose.onNodeWithText("PDF").assertIsDisplayed()
    }

    private fun save() = compose.onNodeWithContentDescription(compose.activity.getString(R.string.cmp_export))

    @Test
    fun aFormatIsPickedOnceAndTheTableIsOffWithoutOne() {
        show()
        compose.onNodeWithText("JSON").assertIsEnabled()
        compose.onNodeWithText("CSV").assertIsNotEnabled()
        compose.onNodeWithText("Markdown").performClick()
        compose.onNodeWithText("PDF").assertIsNotDisplayed()
        assertEquals(listOf(TextExportFormat.MARKDOWN), picked)
    }

    @Test
    fun theLastFormatStandsClearOfTheBar() = clearOfBar(LayoutDirection.Ltr)

    @Test
    fun theLastFormatStandsClearOfTheBarInArabic() = clearOfBar(LayoutDirection.Rtl)

    private fun clearOfBar(direction: LayoutDirection) {
        show(direction)
        val json = compose.onNodeWithText("JSON").fetchSemanticsNode().boundsInRoot
        val button = save().fetchSemanticsNode().boundsInRoot
        assertTrue("$json is over the save button $button", json.bottom <= button.top)
        val middle = compose.onRoot().fetchSemanticsNode().boundsInRoot.center.x
        assertEquals("The panel is not at the end of the screen", direction == LayoutDirection.Ltr, json.center.x > middle)
    }

    @Test
    fun aPressOutsideAndBackBothCloseIt() {
        show()
        compose.onRoot().performTouchInput { click(Offset(20f, height / 3f)) }
        compose.onNodeWithText("PDF").assertIsNotDisplayed()
        save().performClick()
        compose.onNodeWithText("PDF").assertIsDisplayed()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("PDF").assertIsNotDisplayed()
        assertEquals(emptyList<TextExportFormat>(), picked)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
