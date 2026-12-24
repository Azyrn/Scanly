package com.skeler.scanely.core.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewHistoryTest {

    private val day = 20_000L

    @Test fun `a new user is not asked`() {
        assertFalse(ReviewHistory().shouldAsk(day))
    }

    @Test fun `many files on one day count once`() {
        val history = (1..30).fold(ReviewHistory()) { h, _ -> h.saved(day) }
        assertEquals(1, history.saveDays)
        assertFalse(history.shouldAsk(day))
    }

    @Test fun `a save on a second day asks that day only`() {
        val history = ReviewHistory().saved(day).saved(day + 5)
        assertTrue(history.shouldAsk(day + 5))
        assertFalse(history.shouldAsk(day + 6))
    }

    @Test fun `asks again only after 90 days`() {
        val asked = ReviewHistory(saveDays = 2, lastSaveDay = day, lastAskDay = day)
        assertFalse(asked.shouldAsk(day))
        assertFalse(asked.saved(day + 89).shouldAsk(day + 89))
        assertTrue(asked.saved(day + 90).shouldAsk(day + 90))
    }
}
