package com.skeler.scanely.core.ai

import com.skeler.scanely.core.network.MeResponse
import com.skeler.scanely.core.network.TolerantJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScanAllowanceTest {

    /** A `/v1/me` answer as the Worker sends it, with [fields] overriding the Pro defaults. */
    private fun me(vararg fields: Pair<String, Any?>): MeResponse {
        val base = linkedMapOf<String, Any?>(
            "tier" to "pro", "pagesRemainingMonth" to 700, "pagesRemainingDay" to 350, "pagesPerMonth" to 700,
            "maxPagesPerDoc" to 100, "ocrPagesPerDay" to 200, "ocrPagesRemainingDay" to 200,
            "maxUploadBytes" to 31457280, "allowsOffice" to true, "allowsTranslation" to true,
            "allowsExtraction" to true, "extractionPageCost" to 2, "periodResetsAt" to 0,
        )
        fields.forEach { (key, value) -> base[key] = value }
        val json = base.entries.filter { it.value != null }.joinToString(",", "{", "}") { (key, value) ->
            "\"$key\":" + if (value is String && !value.startsWith("{")) "\"$value\"" else "$value"
        }
        return TolerantJson.decodeFromString(json)
    }

    @Test
    fun `a fresh Pro day offers the plan's 100 pages at a credit each`() {
        assertEquals(ScanAllowance(100, AllowanceReason.PLAN, 1), ScanAllowance.of(me(), extraction = false))
    }

    @Test
    fun `20 AI Scan pages left today is the limit, and says so`() {
        assertEquals(
            ScanAllowance(20, AllowanceReason.DAILY_PAGES, 1),
            ScanAllowance.of(me("ocrPagesRemainingDay" to 20), extraction = false),
        )
    }

    @Test
    fun `credits left bind when they are fewer, monthly or daily`() {
        assertEquals(12, ScanAllowance.of(me("pagesRemainingMonth" to 12), false).pages)
        assertEquals(AllowanceReason.CREDITS, ScanAllowance.of(me("pagesRemainingDay" to 7), false).reason)
    }

    @Test
    fun `extraction reads 8 at most and costs its own rate, so credits buy half the pages`() {
        assertEquals(ScanAllowance(8, AllowanceReason.EXTRACTION, 2), ScanAllowance.of(me(), extraction = true))
        assertEquals(
            ScanAllowance(5, AllowanceReason.CREDITS, 2),
            ScanAllowance.of(me("pagesRemainingMonth" to 11), extraction = true),
        )
    }

    @Test
    fun `an extraction trial costs no credits and is bound by the trial pages left`() {
        val free = me(
            "tier" to "free", "maxPagesPerDoc" to 3, "allowsExtraction" to false, "ocrPagesRemainingDay" to 6,
            "trials" to "{\"extractionPages\":{\"limit\":3,\"remaining\":2}}",
        )
        assertEquals(ScanAllowance(2, AllowanceReason.TRIAL, 0), ScanAllowance.of(free, extraction = true))
    }

    @Test
    fun `equal limits name the plan, and nothing goes below zero`() {
        assertEquals(AllowanceReason.PLAN, ScanAllowance.of(me("ocrPagesRemainingDay" to 100), false).reason)
        assertEquals(0, ScanAllowance.of(me("pagesRemainingMonth" to 0), false).pages)
    }

    @Test
    fun `a server without the AI Scan day limit leaves it out, and no answer yet means Free's 3`() {
        val old = me("ocrPagesPerDay" to null, "ocrPagesRemainingDay" to null)
        assertNull(old.ocrPagesRemainingDay)
        assertEquals(ScanAllowance(100, AllowanceReason.PLAN, 1), ScanAllowance.of(old, false))
        assertEquals(ScanAllowance(3, AllowanceReason.PLAN, 1), ScanAllowance.of(null, false))
    }

    @Test
    fun `among files picked together the first PDF over the plan gets the picker, the next fits what is left`() {
        // Pro with 200 AI Scan pages today: 180 pages is over 100; once 100 are chosen, 50 fits.
        val me = me()
        assertEquals(OverLimit(0, ScanAllowance(100, AllowanceReason.PLAN, 1), 0), nextOverLimit(me, listOf(180, 50), 0, 0))
        assertNull(nextOverLimit(me, listOf(180, 50), from = 1, used = 100))
    }

    @Test
    fun `a later file shares the day with the earlier ones and says so`() {
        // 60 AI Scan pages left: a 40-page PDF fits, the 50-page one after it gets 20.
        val me = me("ocrPagesRemainingDay" to 60)
        assertEquals(
            OverLimit(1, ScanAllowance(20, AllowanceReason.DAILY_PAGES, 1), usedBefore = 40),
            nextOverLimit(me, listOf(40, 50), 0, 0),
        )
    }

    @Test
    fun `uncounted files are skipped, and a file with nothing left is left to the server`() {
        assertNull(nextOverLimit(me(), listOf(null, 90), 0, 0))
        assertNull(nextOverLimit(me("ocrPagesRemainingDay" to 10), listOf(10, 30), 0, 0))
    }
}
