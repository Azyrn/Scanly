package com.skeler.scanely.ui.pdftools.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TargetSizeTest {

    @Test
    fun readsWhatEveryKeyboardTypes() {
        assertEquals(1_500_000L, TargetSize("1.5", SizeUnit.MB).bytes)
        assertEquals(1_500_000L, TargetSize("1,5", SizeUnit.MB).bytes)
        assertEquals(1_500_000L, TargetSize("١٫٥", SizeUnit.MB).bytes)
        assertEquals(200_000L, TargetSize("२००", SizeUnit.KB).bytes)
        assertEquals(500_000L, TargetSize(".5", SizeUnit.MB).bytes)
    }

    @Test
    fun whatIsNotASizeIsNull() {
        listOf("", ".", "0", "0.0", "1.2.3").forEach { assertNull(it, TargetSize(it, SizeUnit.MB).bytes) }
    }

    @Test
    fun suggestsTheLargestLimitTheFileMisses() {
        assertEquals(TargetSize("10", SizeUnit.MB), TargetSize.suggestedFor(48_000_000))
        assertEquals(TargetSize("5", SizeUnit.MB), TargetSize.suggestedFor(10_000_000))
        assertEquals(TargetSize("1", SizeUnit.MB), TargetSize.suggestedFor(1_000_001))
        assertEquals(TargetSize("500", SizeUnit.KB), TargetSize.suggestedFor(1_000_000))
        assertEquals(TargetSize("1", SizeUnit.KB), TargetSize.suggestedFor(900))
    }
}
