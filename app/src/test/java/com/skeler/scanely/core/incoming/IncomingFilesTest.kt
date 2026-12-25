package com.skeler.scanely.core.incoming

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.mockito.Mockito.mock

class IncomingFilesTest {
    private val files = IncomingFiles()
    private val uri = mock(Uri::class.java)

    private fun request() = IncomingRequest(listOf(uri), "application/pdf", opens = true, fromOutside = true)

    @Test
    fun finishingAnOldRequestKeepsTheOneThatArrivedSince() {
        val first = request().also(files::arrived)
        val second = request().also(files::arrived)

        files.handled(first)
        assertSame(second, files.request.value)

        files.handled(second)
        assertNull(files.request.value)
    }

    @Test
    fun handedOverFilesAreTakenOnce() {
        val key = files.handOver(listOf(uri))

        assertEquals(listOf(uri), files.take(key))
        assertNull(files.take(key))
    }
}
