package com.skeler.scanely.core.ai

import com.skeler.scanely.core.network.MeResponse

/** Which limit made [ScanAllowance.pages] what it is. */
enum class AllowanceReason { PLAN, DAILY_PAGES, CREDITS, EXTRACTION, TRIAL }

/**
 * How many pages one AI Scan may read right now, for the page and photo pickers. It is the smallest
 * of the plan's pages per scan, AI Scan pages left today, what the credits left pay for, and, for
 * data extraction, its fixed page cap or the trial pages left. Every number comes from `/v1/me`; the
 * Worker counts the upload itself and refuses anything over, so this only keeps the app from
 * offering a choice the server would refuse.
 */
data class ScanAllowance(
    val pages: Int,
    val reason: AllowanceReason,
    /** Credits one page costs: 1 for a scan, the extraction rate, 0 on an extraction trial. */
    val creditsPerPage: Int,
) {
    companion object {
        /** worker/src/extraction.ts EXTRACTION_MAX_PAGES: the same on every plan. */
        const val EXTRACTION_MAX_PAGES = 8

        /** Free's pages per scan, until `/v1/me` has answered. */
        const val FREE_PAGES_PER_DOC = 3

        fun of(me: MeResponse?, extraction: Boolean): ScanAllowance {
            val trial = extraction && me != null && !me.allowsExtraction
            val perPage = creditsPerPage(me, extraction, trial)
            val (reason, pages) = limits(me, extraction, trial, perPage).minBy { it.second }
            return ScanAllowance(pages.coerceAtLeast(0), reason, perPage)
        }

        private fun creditsPerPage(me: MeResponse?, extraction: Boolean, trial: Boolean): Int = when {
            trial -> 0
            extraction -> me?.extractionPageCost?.coerceAtLeast(1) ?: 1
            else -> 1
        }

        /** Every limit that applies, the plan's first so that it is the one named when two are equal. */
        private fun limits(me: MeResponse?, extraction: Boolean, trial: Boolean, perPage: Int) = buildList {
            add(AllowanceReason.PLAN to (me?.maxPagesPerDoc ?: FREE_PAGES_PER_DOC))
            if (extraction) add(AllowanceReason.EXTRACTION to EXTRACTION_MAX_PAGES)
            if (trial) add(AllowanceReason.TRIAL to (me?.trials?.extractionPages?.remaining ?: 0))
            if (me == null) return@buildList
            me.ocrPagesRemainingDay?.let { add(AllowanceReason.DAILY_PAGES to it) }
            val credits = minOf(me.pagesRemainingMonth, me.pagesRemainingDay)
            if (perPage > 0) add(AllowanceReason.CREDITS to credits / perPage)
        }
    }
}
