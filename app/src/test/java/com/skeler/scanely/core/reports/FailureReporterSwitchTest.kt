package com.skeler.scanely.core.reports

import android.content.Context
import android.content.SharedPreferences
import com.skeler.scanely.core.network.AppReportDto
import com.skeler.scanely.core.network.FeaturesResponse
import com.skeler.scanely.core.network.PasswordResetRequest
import com.skeler.scanely.core.network.ScanlyPublicApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import retrofit2.Response
import java.io.IOException

/** Settings > Help improve Scanly: on sends reports, off sends and keeps nothing. */
class FailureReporterSwitchTest {
    @get:Rule val folder = TemporaryFolder()

    private val saved = HashMap<String, Boolean>()
    private val sent = mutableListOf<AppReportDto>()
    private var online = true

    private val api = object : ScanlyPublicApi {
        override suspend fun sendPasswordReset(request: PasswordResetRequest) = Unit
        override suspend fun features() = FeaturesResponse()
        override suspend fun report(report: AppReportDto): Response<Unit> {
            if (!online) throw IOException("offline")
            sent += report
            return Response.success(Unit)
        }
    }

    @Test fun `reports are on until the user turns them off, and carry the device model`() {
        val reporter = launch()
        assertTrue(reporter.enabled.value)
        reporter.fail()
        assertEquals(listOf("pdf_to_word"), sent.map { it.direction })
        assertTrue(sent.single().deviceModel != null)
        assertEquals(emptyList<String>(), files())
    }

    @Test fun `a report made offline goes out with the next one`() {
        online = false
        launch().fail()
        assertEquals(1, files().size)
        online = true
        launch().fail()
        assertEquals(2, sent.size)
        assertEquals(emptyList<String>(), files())
    }

    @Test fun `turning it off deletes what was waiting and sends nothing more`() {
        online = false
        val reporter = launch()
        reporter.fail()
        reporter.conversionStarted("pdf_to_word", 3)
        reporter.setEnabled(false)
        assertEquals(emptyList<String>(), files())

        online = true
        reporter.conversionStarted("pdf_to_word", 3)
        reporter.fail()
        assertEquals(emptyList<String>(), files())
        assertEquals(emptyList<AppReportDto>(), sent)
    }

    @Test fun `the choice survives a restart, and turning it back on reports again`() {
        launch().setEnabled(false)
        val restarted = launch()
        assertFalse(restarted.enabled.value)
        restarted.setEnabled(true)
        restarted.fail()
        assertEquals(1, sent.size)
    }

    private fun FailureReporter.fail() = conversionFailed("pdf_to_word", "IOException", 1_000, 3)

    private fun files(): List<String> = folder.root.resolve("reports").list().orEmpty().toList()

    private fun launch(): FailureReporter {
        val editor = mock(SharedPreferences.Editor::class.java)
        `when`(editor.putBoolean(anyString(), anyBoolean())).thenAnswer {
            saved[it.getArgument(0)] = it.getArgument(1)
            editor
        }
        val prefs = mock(SharedPreferences::class.java)
        `when`(prefs.edit()).thenReturn(editor)
        `when`(prefs.getBoolean(anyString(), anyBoolean()))
            .thenAnswer { saved[it.getArgument(0)] ?: it.getArgument<Boolean>(1) }
        val context = mock(Context::class.java)
        `when`(context.filesDir).thenReturn(folder.root)
        `when`(context.getSharedPreferences(anyString(), anyInt())).thenReturn(prefs)
        return FailureReporter(context, api, CoroutineScope(Dispatchers.Unconfined))
    }
}
