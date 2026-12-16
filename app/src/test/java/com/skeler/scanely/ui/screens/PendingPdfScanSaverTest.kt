package com.skeler.scanely.ui.screens

import android.net.Uri
import androidx.compose.runtime.saveable.SaverScope
import com.skeler.scanely.core.ai.AiMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.mockito.Mockito.mock

/** The page-range dialog's pending pick has to survive the activity being recreated behind it. */
class PendingPdfScanSaverTest {

    private val scope = SaverScope { true }

    @Test
    fun `a pending pick round-trips through saved state`() {
        val pending = PendingPdfScan(mock(Uri::class.java), AiMode.EXTRACT_DATA, pageCount = 12, ownEndpoint = true)

        val saved = with(PendingPdfScanSaver) { scope.save(pending) }!!
        val restored = PendingPdfScanSaver.restore(saved)

        assertEquals(pending, restored)
    }

    @Test
    fun `nothing pending saves nothing`() {
        assertNull(with(PendingPdfScanSaver) { scope.save(null) })
        assertNull(with(PendingPhotosSaver) { scope.save(null) })
    }

    @Test
    fun `photos waiting to be chosen round-trip in their order`() {
        val pending = PendingPhotos(List(5) { mock(Uri::class.java) }, AiMode.EXTRACT_TEXT)

        val saved = with(PendingPhotosSaver) { scope.save(pending) }!!

        assertEquals(pending, PendingPhotosSaver.restore(saved))
    }

    @Test
    fun `documents picked together round-trip with their counts, ranges and place`() {
        val pending = PendingFiles(
            uris = List(3) { mock(Uri::class.java) },
            mode = AiMode.EXTRACT_PDF_TEXT,
            counts = listOf(180, null, 12),
            ranges = listOf("1-100", null, null),
            index = 2,
            used = 100
        )

        val saved = with(PendingFilesSaver) { scope.save(pending) }!!

        assertEquals(pending, PendingFilesSaver.restore(saved))
    }
}
