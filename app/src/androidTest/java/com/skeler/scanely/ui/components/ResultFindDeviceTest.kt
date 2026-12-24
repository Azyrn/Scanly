package com.skeler.scanely.ui.components

import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.skeler.scanely.R
import com.skeler.scanely.core.text.TextFix
import com.skeler.scanely.ui.viewmodel.FixTextState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The result menu, search and the list of corrections, as the results screens put them together. */
@RunWith(AndroidJUnit4::class)
class ResultFindDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val find = TextFindState()
    private val scroll = ScrollState(0)
    private val export = ResultExport(ExportContent("text", isMarkdown = false), emptyList(), emptySet()) { _, _ -> }

    @Before
    fun showOverLockScreen() {
        compose.activityRule.scenario.onActivity {
            it.setShowWhenLocked(true)
            it.setTurnScreenOn(true)
        }
    }

    private fun text(id: Int) = compose.activity.getString(id)

    private fun show(document: String, markdown: Boolean = true) = compose.setContent {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                if (find.isOpen) ResultFindField(find)
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll)) {
                    if (!find.isOpen) ResultsTitle()
                    ExtractedTextSection(remember { ExtractedTextState("") }, document, markdown = markdown, find = find)
                }
                if (find.isOpen) ResultFindBar(find)
            }
            if (!find.isOpen) ResultMenu(export, ResultMenuActions(onFind = { find.open() }, onPrint = {}))
        }
    }

    private fun search(query: String) {
        compose.onNodeWithContentDescription(text(R.string.scr_more)).performClick()
        compose.onNodeWithText(text(R.string.cmp_find)).performClick()
        compose.onNode(hasSetTextAction()).assertIsFocused().performTextInput(query)
        compose.waitUntil(TIMEOUT_MS) { find.count != null && find.count != 0 }
    }

    @Test
    fun aClosedMenuIsNotThereAndBackClosesIt() {
        show("Some text")
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText(text(R.string.cmp_find)).fetchSemanticsNodes().isNotEmpty() }
        assertMenuIsUnreachable()
        compose.onNodeWithContentDescription(text(R.string.scr_more)).performClick()
        compose.onNodeWithText(text(R.string.cmp_find)).assertIsDisplayed()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertMenuIsUnreachable()
    }

    /** The panel is composed ahead of the tap, so what matters is what is drawn and what a screen reader is given. */
    private fun assertMenuIsUnreachable() {
        compose.onNodeWithText(text(R.string.cmp_find)).assertIsNotDisplayed()
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val read = { id: Int -> readOut(automation.rootInActiveWindow).count { it == text(id) } }
        // The tree is only built once something asks for it.
        compose.waitUntil(TIMEOUT_MS) { read(R.string.scr_results_title) == 1 }
        assertEquals(0, read(R.string.cmp_find))
    }

    private fun readOut(node: AccessibilityNodeInfo?): List<String> =
        if (node == null) emptyList() else listOfNotNull(node.text?.toString()) + (0 until node.childCount).flatMap { readOut(node.getChild(it)) }

    @Test
    fun aMatchFarDownALongScanIsScrolledTo() {
        show(LONG)
        search("needle in the hay")
        compose.waitUntil(TIMEOUT_MS) { runCatching { compose.onNodeWithText(NEEDLE, true).assertIsDisplayed() }.isSuccess }
        assertEquals(1, find.count)
    }

    @Test
    fun aMatchDeepInATableIsScrolledTo() {
        show(buildString {
            append("| No | Item |\n|---|---|\n")
            repeat(300) { append("| $it | row $it |\n") }
            append("| x | $NEEDLE |\n")
        })
        search("needle")
        compose.waitUntil(TIMEOUT_MS) { runCatching { compose.onNodeWithText(NEEDLE, true).assertIsDisplayed() }.isSuccess }
    }

    @Test
    fun nextGoesRoundAndClosingClearsTheSearch() {
        show("one fish\n\ntwo fish\n\nred fish", markdown = false)
        search("FISH")
        assertEquals(3, find.count)
        val next = compose.onNodeWithContentDescription(text(R.string.cmp_find_next))
        repeat(3) { next.performClick() }
        compose.runOnIdle { assertEquals(0, find.position) }
        compose.onNodeWithContentDescription(text(R.string.cmp_find_previous)).performClick()
        compose.runOnIdle {
            assertEquals(2, find.position)
            find.close()
            assertNull(find.count)
        }
    }

    @Test
    fun aCorrectionOpensTheSearchOnItsWord() {
        val fixed = FixTextState.Fixed(listOf(TextFix(1, "Tbe", "The")))
        compose.setContent { FixTextStrip(fixed, onUndo = {}, onDismiss = {}, onShow = find::open) }
        compose.onNodeWithText("The").performClick()
        compose.runOnIdle { assertEquals("The", find.query.text.toString()) }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val NEEDLE = "Here is the needle in the hay."
        val LONG = (1..600).joinToString("\n\n") { "Paragraph $it with some words in it." } + "\n\n$NEEDLE"
    }
}
