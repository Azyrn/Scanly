package com.skeler.scanely.ui.pdfeditor

import android.net.Uri
import com.skeler.scanely.core.pdfeditor.model.EditSession
import com.skeler.scanely.core.pdfeditor.PdfEditorSession
import com.skeler.scanely.core.pdfeditor.PdfEntitlementGate
import com.skeler.scanely.core.pdfeditor.PdfOpenResult
import com.skeler.scanely.core.pdfeditor.signature.SignatureValidator
import com.skeler.scanely.testing.EnglishStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/** The password prompt names the file, which isn't open yet. */
@OptIn(ExperimentalCoroutinesApi::class)
class LockedDocumentNameTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `the prompt for a locked file has its name`() = runTest {
        val uri = mock(Uri::class.java)
        val session = mock(PdfEditorSession::class.java)
        `when`(session.document).thenReturn(MutableStateFlow(null))
        `when`(session.edits).thenReturn(EditSession())
        `when`(session.open(uri)).thenReturn(PdfOpenResult.NeedsPassword("contract.pdf"))
        val gate = mock(PdfEntitlementGate::class.java)
        `when`(gate.isPro).thenReturn(MutableStateFlow(false))

        val viewModel = PdfStudioViewModel(EnglishStrings.context(), session, gate, mock(SignatureValidator::class.java))
        viewModel.open(uri)

        val state = viewModel.uiState.value
        assertTrue(state.needsPassword)
        assertEquals("contract.pdf", state.displayName)
    }
}
