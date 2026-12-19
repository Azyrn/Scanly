package com.skeler.scanely.core.transcribe

import android.content.Context
import com.skeler.scanely.core.ai.PendingJobKeys
import android.net.Uri
import com.skeler.scanely.core.ai.AiResult
import com.skeler.scanely.core.ai.GenerativeAiService
import com.skeler.scanely.core.ai.TranscriptionResult
import com.skeler.scanely.core.billing.EntitlementRepository
import com.skeler.scanely.testing.EnglishStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.invocation.InvocationOnMock
import java.io.File
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A run publishes its outcome before its coroutine ends, and a cancelled upload can still be unwinding
 * after the screen shows Idle. A Try again in that gap used to be dropped silently (the CI flake in
 * TranscriptionKeyTest: the retry never started, so Failed never came). It now waits for the old run.
 */
class TranscriptionRetryTest {
    private val dir: File = Files.createTempDirectory("transcribe-retry").toFile()
    private val audio = File(dir, "upload.m4a").apply { writeBytes(ByteArray(4096) { (it % 251).toByte() }) }
    private val uploading = CountDownLatch(1)

    /** Start and end of each upload, to prove two never overlap. */
    private val uploads = Collections.synchronizedList(mutableListOf<LongRange>())

    private val preparer = mock(AudioPreparer::class.java) { call: InvocationOnMock ->
        if (call.method.name != "prepare") return@mock null
        val copy = File.createTempFile("prepared", ".m4a", dir).also { audio.copyTo(it, overwrite = true) }
        AudioPreparer.PreparedAudio(copy, "audio/mp4", 60_000, transcoded = false)
    }

    /**
     * The first upload blocks like a slow network write, then ends as a cancelled call does: by throwing
     * CancellationException once it returns. With [cancelFirst] false it fails normally instead.
     */
    private var cancelFirst = true
    private val service = mock(GenerativeAiService::class.java) { call: InvocationOnMock ->
        if (call.method.name != "transcribe") return@mock null
        val began = System.nanoTime()
        val first = uploads.isEmpty()
        uploading.countDown()
        if (first) Thread.sleep(SLOW_UPLOAD_MS)
        uploads += began..System.nanoTime()
        if (first && cancelFirst) throw CancellationException("upload cancelled")
        TranscriptionResult.Failure(AiResult.Error("The connection was lost."))
    }
    private val entitlements = mock(EntitlementRepository::class.java) { call: InvocationOnMock ->
        if (call.method.name == "getEntitlement") MutableStateFlow(null) else null
    }
    private val runner = TranscriptionRunner(
        EnglishStrings.context(), preparer, service, TranscriptStore(mock(Context::class.java)), entitlements,
        PendingJobKeys(dir)
    )
    private val source = TranscriptionRunner.Source.Picked(mock(Uri::class.java), "Meeting")

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    @Test fun `try again right after cancelling a slow upload runs once that upload has ended`() = runBlocking<Unit> {
        runner.start(source, TranscribeOptions())
        assertTrue(uploading.await(5, TimeUnit.SECONDS))
        runner.cancel()
        assertEquals(TranscriptionRunner.State.Idle, runner.state.value)

        // The cancelled upload is still blocked here: before the fix this start was dropped.
        runner.start(source, TranscribeOptions())
        withTimeout(10_000) { runner.state.first { it is TranscriptionRunner.State.Failed } }

        assertEquals(2, uploads.size)
        val (cancelled, retried) = uploads.sortedBy { it.first }
        assertTrue("the retry waited for the cancelled upload", retried.first >= cancelled.last)
    }

    @Test fun `a second tap while uploading is ignored, so the recording is sent once`() = runBlocking<Unit> {
        cancelFirst = false
        runner.start(source, TranscribeOptions())
        assertTrue(uploading.await(5, TimeUnit.SECONDS))
        runner.start(source, TranscribeOptions())
        withTimeout(10_000) { runner.state.first { it is TranscriptionRunner.State.Failed } }
        Thread.sleep(300)
        assertEquals(1, uploads.size)
    }

    private companion object {
        const val SLOW_UPLOAD_MS = 600L
    }
}
