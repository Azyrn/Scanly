package com.skeler.scanely.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** `[Install](#install)` goes to that heading, however far below it is, and back up again. */
@RunWith(AndroidJUnit4::class)
class SectionLinksDeviceTest {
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
    fun aContentsLinkGoesToItsHeadingAndBack() {
        val filler = (1..SECTIONS).joinToString("\n\n") { "## Part $it\n\nSome words of part $it.\n\n- one\n- two" }
        val document = "# Top\n\n[Down](#the-end)\n\n$filler\n\n## The End!\n\n[Up](#top)\n\n$filler"
        compose.setContent {
            Column(Modifier.fillMaxSize().verticalScroll(ScrollState(0))) { MarkdownContent(document) }
        }
        follow("Down", heading = "The End!")
        follow("Up", heading = "Top")
        // The same link once more.
        follow("Down", heading = "The End!")
    }

    private fun follow(link: String, heading: String) {
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText(link).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(link).performFirstLinkClick()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText(heading).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        val top = compose.onNodeWithText(heading).getUnclippedBoundsInRoot().top
        assertTrue("$heading is at $top", top in 0.dp..NEAR_TOP)
    }

    private companion object {
        const val SECTIONS = 150
        const val TIMEOUT_MS = 30_000L
        val NEAR_TOP = 120.dp
    }
}
