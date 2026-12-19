package com.skeler.scanely.ui.pdftools

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.skeler.scanely.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class OnlineReadingDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyUseCreditsAuthorizesTheDisplayedPages() = checkChoice(R.string.online_read_use, true)

    @Test fun convertWithoutDeclinesTheCharge() = checkChoice(R.string.online_read_without, false)

    private fun checkChoice(action: Int, expected: Boolean) {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        var decision: Boolean? = null
        compose.setContent {
            OnlineReadingDialog(2, 20, { decision = true }, { decision = false }, null, {})
        }
        compose.onNodeWithText(resources.getQuantityString(R.plurals.online_read_body, 2, 2)).assertExists()
        assertNull(decision)
        compose.onNodeWithText(resources.getString(action)).performClick()
        compose.runOnIdle { assertEquals(expected, decision) }
    }
}
