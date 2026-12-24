package com.skeler.scanely.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.skeler.scanely.core.actions.ScanAction
import com.skeler.scanely.core.ocr.OcrResult
import com.skeler.scanely.core.ocr.OcrSource
import com.skeler.scanely.core.ocr.TextOcrService
import com.skeler.scanely.core.scan.UnifiedScanResult
import com.skeler.scanely.core.scan.UnifiedScanService
import com.skeler.scanely.history.data.HistoryManager
import dagger.Lazy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/** An edit made on an offline result is what History shows afterwards, whichever screen it was made on. */
@OptIn(ExperimentalCoroutinesApi::class)
class ResultEditTest {

    @get:Rule val folder = TemporaryFolder()

    private val uri = mock(Uri::class.java)
    private lateinit var history: HistoryManager

    // The offline engine leaves page headers out of its Markdown and joins the lines of a paragraph.
    private val scanned = OcrResult.Success(
        text = "RENTAL AGREEMENT\nThis agreement starts\nin the month.\nPage 1 of 2",
        source = OcrSource.PADDLE,
        markdown = "This agreement starts in the month."
    )
    private val photo by lazy {
        val service = mock(UnifiedScanService::class.java) { UnifiedScanResult(scanned, emptyList(), emptyList()) }
        UnifiedScanViewModel(mock(Context::class.java), service, history)
    }
    private val pdf by lazy {
        val service = mock(TextOcrService::class.java) { scanned }
        OcrViewModel(Lazy { service }, history)
    }

    @Before fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = mock(Context::class.java)
        `when`(context.filesDir).thenReturn(folder.root)
        history = HistoryManager(context)
    }

    @After fun cleanup() {
        photo.viewModelScope.cancel()
        pdf.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `an edited photo scan is saved to history`() {
        photo.processImage(uri)
        awaitSaved(scanned.text)
        photo.updateExtractedText("corrected")
        awaitSaved("corrected")
    }

    @Test
    fun `an edited PDF scan is saved to history`() {
        pdf.processPdf(uri)
        awaitSaved(scanned.text)
        pdf.updateText("corrected")
        awaitSaved("corrected")
    }

    @Test
    fun `editing the Markdown of a PDF scan keeps the page header it never showed`() {
        pdf.processPdf(uri)
        awaitSaved(scanned.text)
        pdf.updateMarkdown("This **contract** starts in the month.")
        awaitSaved("RENTAL AGREEMENT\nThis contract starts in the month.\nPage 1 of 2")
    }

    @Test
    fun `editing the Markdown of a photo scan keeps it Markdown, and the text plain`() {
        photo.processImage(uri)
        awaitSaved(scanned.text)
        photo.updateMarkdown("## Terms\n\nThis **contract** starts in the month.")
        awaitSaved("RENTAL AGREEMENT\nTerms\n\nThis contract starts in the month.\nPage 1 of 2")
        assertEquals("## Terms\n\nThis **contract** starts in the month.", photo.uiState.value.markdown)
        assertEquals(history.getHistory().single().text, photo.uiState.value.extractedText)
    }

    @Test
    fun `a corrected address is the one a photo scan offers to write to`() {
        photo.processImage(uri)
        photo.updateExtractedText("Contact: info@acme.example")
        val offered = photo.uiState.value.textActions.filterIsInstance<ScanAction.SendEmail>().map { it.email }
        assertEquals(listOf("info@acme.example"), offered)
    }

    private fun awaitSaved(text: String) {
        val end = System.nanoTime() + 5_000_000_000
        while (history.getHistory().singleOrNull()?.text != text && System.nanoTime() < end) Thread.sleep(10)
        assertEquals(text, history.getHistory().single().text)
    }
}
