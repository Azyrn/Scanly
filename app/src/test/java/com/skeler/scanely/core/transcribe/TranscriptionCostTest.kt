package com.skeler.scanely.core.transcribe

import org.junit.Assert.assertEquals
import org.junit.Test

class TranscriptionCostTest {
    @Test
    fun estimatesAudioDurationOnceAndExcludesOwnKeys() {
        val english = TranscribeOptions(language = "en")
        assertEquals(1, english.estimatedCredits(180000, 180, false))
        assertEquals(2, english.estimatedCredits(180001, 180, false))
        for ((minutes, credits) in listOf(1 to 1, 3 to 1, 4 to 2, 10 to 4)) {
            for (language in listOf(null, "en")) {
                val options = TranscribeOptions(language = language)
                assertEquals(credits, options.estimatedCredits(minutes * 60_000L, 180, false))
            }
        }
        assertEquals(0, TranscribeOptions().estimatedCredits(170000, 180, true))
    }
}
