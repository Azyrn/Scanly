package com.skeler.scanely.core.ocr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.core.graphics.createBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.skeler.scanely.core.ocr.paddle.PaddleModelStore
import com.skeler.scanely.core.ocr.paddle.PaddleOcrEngine
import com.skeler.scanely.core.ocr.paddle.PaddleOcrService
import com.skeler.scanely.settings.data.SettingsKeys
import com.skeler.scanely.settings.domain.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val TAG = "PaddleCancellationTest"

// The dense page takes over 20 s to read; one inference step on it takes well under this.
private const val MAX_STOP_MS = 5_000L

/** Leaving the results screen cancels the scan: the page must not be read to its end for nobody. */
@RunWith(AndroidJUnit4::class)
class PaddleCancellationTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val engine = PaddleOcrEngine(context, PaddleModelStore(context, dagger.Lazy { OkHttpClient() }))
    private val service = PaddleOcrService(context, engine, DefaultSettings(), PdfRendererHelper(context))

    @After
    fun tearDown() = engine.close()

    private fun page(asset: String): Bitmap =
        instrumentation.context.assets.open(asset).use { BitmapFactory.decodeStream(it) }

    @Test
    fun cancelledScanStopsBetweenInferences() = runBlocking {
        val page = page("ocr_ar/img2_alwatan.png")
        for (closeAfter in listOf(300L, 1_000L, 2_000L, 4_000L, 8_000L)) {
            val scan = async(Dispatchers.Default) { service.recognize(page) }
            delay(closeAfter)
            assertTrue("The page was read before it could be cancelled", scan.isActive)

            // join returns only once the blocking OCR work has really ended.
            val cancelledAt = SystemClock.elapsedRealtime()
            scan.cancelAndJoin()
            val stopMs = SystemClock.elapsedRealtime() - cancelledAt

            Log.i(TAG, "closed at $closeAfter ms, stopped after $stopMs ms")
            instrumentation.sendStatus(0, Bundle().apply { putString("stop_$closeAfter", "$stopMs ms") })
            assertTrue("Still reading $stopMs ms after it was cancelled", stopMs < MAX_STOP_MS)
        }

        val next = service.recognize(page("ocr_ar/img3_munch.png"))
        assertTrue("A scan after a cancelled one returned $next", next is OcrResult.Success)
    }

    @Test
    fun aSecondScanWaitsForTheFirst() = runBlocking {
        val long = page("ocr_ar/img2_alwatan.png")
        // One line, so read alongside the long page it would finish many seconds before it.
        val short = createBitmap(800, 200).also {
            it.eraseColor(Color.WHITE)
            Canvas(it).drawText("Invoice number 4471", 60f, 120f, Paint().apply { textSize = 48f })
        }

        val first = async(Dispatchers.Default) { service.recognize(long) }
        delay(500)
        assertTrue("The first page was read before the second began", first.isActive)
        val second = async(Dispatchers.Default) { service.recognize(short) }
        second.await()

        assertTrue("Two pages were being read at once", first.isCompleted)
        assertTrue(first.await() is OcrResult.Success)
    }

    private class DefaultSettings : SettingsRepository {
        override fun getBoolean(key: SettingsKeys) = flowOf(key.default as Boolean)
        override fun getInt(key: SettingsKeys) = flowOf(key.default as Int)
        override fun getFloat(key: SettingsKeys) = flowOf(key.default as Float)
        override fun getString(key: SettingsKeys) = flowOf(key.default as String)
        override fun getStringSet(key: SettingsKeys): Flow<Set<String>> = flowOf(emptySet())
        override suspend fun setBoolean(key: SettingsKeys, value: Boolean) = Unit
        override suspend fun setInt(key: SettingsKeys, value: Int) = Unit
        override suspend fun setFloat(key: SettingsKeys, value: Float) = Unit
        override suspend fun setString(key: SettingsKeys, value: String) = Unit
        override suspend fun setStringSet(key: SettingsKeys, value: Set<String>) = Unit
        override suspend fun toggleSetting(key: SettingsKeys) = Unit
    }
}
