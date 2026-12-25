package com.skeler.scanely.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.skeler.scanely.core.actions.ScanAction
import com.skeler.scanely.core.actions.ScanActionDetector
import com.skeler.scanely.core.ocr.BatchProgress
import com.skeler.scanely.core.ocr.OcrResult
import com.skeler.scanely.core.ocr.OcrSource
import com.skeler.scanely.core.ocr.TextBlockData
import com.skeler.scanely.core.ocr.scanFailureMessage
import com.skeler.scanely.core.scan.UnifiedScanResult
import com.skeler.scanely.core.scan.UnifiedScanService
import com.skeler.scanely.core.text.plainTextAfterEdit
import com.skeler.scanely.history.data.HistoryManager
import com.skeler.scanely.history.data.SavedScan
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class UnifiedScanViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val unifiedScanService: UnifiedScanService,
    historyManager: HistoryManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(UnifiedScanUiState())
    val uiState: StateFlow<UnifiedScanUiState> = _uiState.asStateFlow()

    private var currentScanJob: Job? = null

    /** Which scan is showing, so a results screen being replaced clears its own scan and not the next one's. */
    var scanId = 0
        private set

    private val savedScan = SavedScan(viewModelScope, historyManager)

    fun processImage(uri: Uri) = processImages(listOf(uri))

    fun processImages(uris: List<Uri>) {
        if (uris.isEmpty()) return

        val uri = uris.first()
        currentScanJob?.cancel()
        scanId++
        _uiState.value = UnifiedScanUiState(
            isLoading = true,
            sourceUri = uri,
            progress = BatchProgress(0, uris.size).takeIf { uris.size > 1 }
        )

        currentScanJob = viewModelScope.launch {
            val result = if (uris.size == 1) {
                unifiedScanService.scanImage(uri)
            } else {
                unifiedScanService.scanImages(uris) { done ->
                    _uiState.update { it.copy(progress = BatchProgress(done, uris.size)) }
                }
            }

            val state = result.toUiState(context, uri)
            val extractedText = state.extractedText
            _uiState.value = state

            if (extractedText != null) savedScan.save(extractedText, uri)
        }
    }

    fun processBarcodeOnly(uri: Uri) {
        currentScanJob?.cancel()
        _uiState.value = UnifiedScanUiState(isLoading = true, sourceUri = uri)

        currentScanJob = viewModelScope.launch {
            val barcodeActions = unifiedScanService.scanBarcodeOnly(uri)

            _uiState.value = UnifiedScanUiState(
                isLoading = false,
                barcodeActions = barcodeActions,
                hasBarcodes = barcodeActions.isNotEmpty(),
                isEmpty = barcodeActions.isEmpty(),
                sourceUri = uri
            )
        }
    }

    // Structured Markdown describes the scan, not an edit of its plain text.
    fun updateExtractedText(text: String) = applyEdit(text, markdown = null)

    fun updateMarkdown(markdown: String) {
        val current = _uiState.value
        val before = current.markdown ?: return
        applyEdit(plainTextAfterEdit(current.extractedText.orEmpty(), before, markdown), markdown)
    }

    private fun applyEdit(text: String, markdown: String?) {
        _uiState.value = _uiState.value.copy(
            extractedText = text,
            // The boxes are the scan's; the offline engine's own export formats need them or its Markdown.
            textBlocks = emptyList(),
            markdown = markdown,
            isOfflineOcr = _uiState.value.isOfflineOcr && markdown != null,
            textActions = ScanActionDetector.detectActions(text)
        )
        savedScan.update(text)
    }

    fun clearResult(id: Int = scanId) {
        if (id != scanId) return
        currentScanJob?.cancel()
        currentScanJob = null
        savedScan.forget()
        _uiState.value = UnifiedScanUiState()
    }
}

data class UnifiedScanUiState(
    val isLoading: Boolean = false,
    val extractedText: String? = null,
    val textBlocks: List<TextBlockData> = emptyList(),
    val isOfflineOcr: Boolean = false,
    val markdown: String? = null,
    val barcodeActions: List<ScanAction> = emptyList(),
    val textActions: List<ScanAction> = emptyList(),
    val hasText: Boolean = false,
    val hasBarcodes: Boolean = false,
    val isEmpty: Boolean = true,
    val sourceUri: Uri? = null,
    val progress: BatchProgress? = null,
    /** Set when the scan failed rather than found nothing, so the screen can say which. */
    val failure: String? = null
)

internal fun UnifiedScanResult.toUiState(context: Context, uri: Uri?): UnifiedScanUiState {
    val success = textResult as? OcrResult.Success
    // A readable code is a result even when the text beside it failed; the failure screen is only
    // for a scan that produced nothing at all.
    val failure = scanFailureMessage(context, textResult).takeIf { isEmpty }
    return UnifiedScanUiState(
        isLoading = false,
        extractedText = success?.text,
        textBlocks = success?.blocks.orEmpty(),
        isOfflineOcr = success?.source == OcrSource.PADDLE,
        markdown = success?.markdown,
        barcodeActions = barcodeActions,
        textActions = textActions,
        hasText = hasText,
        hasBarcodes = hasBarcodes,
        isEmpty = isEmpty && failure == null,
        sourceUri = uri,
        failure = failure
    )
}
