package com.skeler.scanely.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.skeler.scanely.core.ocr.BatchProgress
import com.skeler.scanely.core.ocr.OcrResult
import com.skeler.scanely.core.ocr.TextOcrService
import com.skeler.scanely.core.text.MarkdownParser
import com.skeler.scanely.core.text.plainTextAfterEdit
import com.skeler.scanely.history.data.HistoryManager
import com.skeler.scanely.history.data.SavedScan
import dagger.Lazy
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class OcrUiState(
    val isProcessing: Boolean = false,
    val result: OcrResult? = null,
    val sourceUri: Uri? = null,
    val progress: BatchProgress? = null
)

@HiltViewModel
class OcrViewModel @Inject constructor(
    // Lazy: Home builds this view model in its first composition, on the main thread, and the
    // OCR graph behind TextOcrService (ML Kit, Paddle, an OkHttpClient) is only needed for a scan.
    private val ocrService: Lazy<TextOcrService>,
    historyManager: HistoryManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(OcrUiState())
    val uiState: StateFlow<OcrUiState> = _uiState.asStateFlow()

    private val savedScan = SavedScan(viewModelScope, historyManager)

    private var processingJob: Job? = null

    fun processPdf(pdfUri: Uri) = processPdfs(listOf(pdfUri))

    fun processPdfs(pdfUris: List<Uri>) {
        if (pdfUris.isEmpty()) return

        val sourceUri = pdfUris.first()
        processingJob?.cancel()
        processingJob = viewModelScope.launch {
            _uiState.value = OcrUiState(isProcessing = true, sourceUri = sourceUri)

            // Page progress across all the PDFs; a single page needs no counter.
            val result = ocrService.get().recognizeFromPdfs(pdfUris) { progress ->
                if (progress.total > 1) _uiState.update { it.copy(progress = progress) }
            }
            _uiState.value = OcrUiState(
                isProcessing = false,
                result = result,
                sourceUri = sourceUri
            )

            if (result is OcrResult.Success && result.text.isNotBlank()) {
                savedScan.save(result.text, sourceUri)
            }
        }
    }

    fun updateText(newText: String) {
        val current = _uiState.value.result
        if (current !is OcrResult.Success) return
        // Structured metadata describes the original scan, not user edits.
        applyEdit(current.copy(text = newText, blocks = emptyList(), markdown = null), newText)
    }

    fun updateMarkdown(newMarkdown: String) {
        val current = _uiState.value.result
        if (current !is OcrResult.Success) return
        val plain = current.markdown?.let { plainTextAfterEdit(current.text, it, newMarkdown) }
            ?: MarkdownParser.toPlainText(newMarkdown)
        applyEdit(
            current.copy(text = plain, blocks = emptyList(), markdown = newMarkdown),
            plain
        )
    }

    private fun applyEdit(result: OcrResult.Success, historyText: String) {
        _uiState.value = _uiState.value.copy(result = result)
        savedScan.update(historyText)
    }

    fun clearResult() {
        processingJob?.cancel()
        processingJob = null
        savedScan.forget()
        _uiState.value = OcrUiState()
    }
}
