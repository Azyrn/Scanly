package com.skeler.scanely.core.transcribe

import org.junit.Assert.assertEquals
import org.junit.Test

class TranscriptionCostTest {
    @Test
    fun estimatesTotalProcessedTimeAndExcludesOwnKeys() {
        val english = TranscribeOptions(language = "en")
        assertEquals(1, english.estimatedCredits(180000, 180, false))
        assertEquals(2, english.estimatedCredits(180001, 180, false))
        assertEquals(2, TranscribeOptions().estimatedCredits(170000, 180, false))
        assertEquals(0, TranscribeOptions().estimatedCredits(170000, 180, true))
    }
}
