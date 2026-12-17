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
            extraction -> me?.extractionPageCost?.coerceAtLeast(1) ?: 2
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

/** A file scanned with others that is over what is left for it, and the pages its picker may offer. */
data class OverLimit(val index: Int, val allowance: ScanAllowance, val usedBefore: Int)

/**
 * Files scanned together share the day's AI Scan pages and the credits, in the order they were
 * picked; each still has the plan's pages per scan. [counts] are physical pages, null where the app
 * cannot count them (Office files), which the server then counts itself.
 *
 * Returns the first file at or after [from] that is longer than what is left for it once [used]
 * pages went to earlier files, or null when the rest all fit. A file with nothing left at all is not
 * offered a picker: the server's refusal explains it and offers the paywall, as for a single file.
 */
fun nextOverLimit(me: MeResponse?, counts: List<Int?>, from: Int, used: Int): OverLimit? {
    var spent = used
    for (index in from until counts.size) {
        val pages = counts[index] ?: continue
        val allowance = ScanAllowance.of(me?.after(spent), extraction = false)
        if (pages > allowance.pages && allowance.pages > 0) return OverLimit(index, allowance, spent)
        spent += pages
    }
    return null
}

/** [me] once [pages] more pages are spoken for: one credit and one AI Scan page each. */
private fun MeResponse.after(pages: Int): MeResponse = copy(
    pagesRemainingMonth = (pagesRemainingMonth - pages).coerceAtLeast(0),
    pagesRemainingDay = (pagesRemainingDay - pages).coerceAtLeast(0),
    ocrPagesRemainingDay = ocrPagesRemainingDay?.let { (it - pages).coerceAtLeast(0) }
)
