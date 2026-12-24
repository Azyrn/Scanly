package com.skeler.scanely.core.ocr

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.skeler.scanely.R
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

private const val TAG = "MlKitOcrService"

@Singleton
class MlKitOcrService @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val pdfRendererHelper: PdfRendererHelper
) {

    // Lazy: client construction is not safe on the main thread.
    private val recognizer: TextRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun recognizeFromBitmap(bitmap: Bitmap): OcrResult = suspendCancellableCoroutine { continuation ->
        val inputImage = InputImage.fromBitmap(bitmap, 0)

        recognizer.process(inputImage)
            .addOnSuccessListener { visionText -> continuation.resume(visionText.toOcrResult()) }
            .addOnFailureListener { e ->
                Log.e(TAG, "ML Kit processing failed", e)
                continuation.resume(OcrResult.Error(e.message ?: context.getString(R.string.ocr_err_recognition)))
            }
    }

    suspend fun recognizeFromPdf(
        pdfUri: Uri,
        pageIndex: Int? = null,
        onPage: (Int) -> Unit = {}
    ): OcrResult = withContext(Dispatchers.IO) {
        try {
            if (pageIndex != null) {
                val bitmap = pdfRendererHelper.renderPage(pdfUri, pageIndex)
                    ?: return@withContext OcrResult.Error(context.getString(R.string.ocr_err_render_page, pageIndex))

                recognizeFromBitmap(bitmap)
            } else {
                recognizeAllPages(pdfUri, onPage)
            }
        } catch (e: Exception) {
            Log.e(TAG, "PDF recognition failed", e)
            OcrResult.Error(e.message ?: context.getString(R.string.ocr_err_pdf_processing))
        }
    }

    /** Every page, joined with page markers; confidence is the mean over pages that read. */
    private suspend fun recognizeAllPages(pdfUri: Uri, onPage: (Int) -> Unit): OcrResult {
        val allText = StringBuilder()
        val allBlocks = mutableListOf<TextBlockData>()
        var totalConfidence = 0f
        var successCount = 0

        val opened = pdfRendererHelper.forEachPage(pdfUri) { index, bitmap ->
            when (val result = recognizeFromBitmap(bitmap)) {
                is OcrResult.Success -> {
                    if (allText.isNotEmpty()) {
                        allText.append("\n\n--- Page ${index + 1} ---\n\n")
                    }
                    allText.append(result.text)
                    allBlocks.addAll(result.blocks)
                    totalConfidence += result.confidence
                    successCount++
                }
                is OcrResult.Empty -> { }
                is OcrResult.Error -> {
                    Log.w(TAG, "Page $index failed: ${result.message}")
                }
            }
            bitmap.recycle()
            onPage(index)
        }
        if (!opened) {
            return OcrResult.Error(context.getString(R.string.ocr_err_render_pages))
        }

        return if (allText.isEmpty()) {
            OcrResult.Empty
        } else {
            OcrResult.Success(
                text = allText.toString(),
                blocks = allBlocks,
                confidence = if (successCount > 0) totalConfidence / successCount else 0f
            )
        }
    }

    fun close() {
        recognizer.close()
    }
}

internal fun Text.toOcrResult(): OcrResult {
    if (text.isBlank()) return OcrResult.Empty

    val blocks = textBlocks.map { block ->
        TextBlockData(
            text = block.text,
            boundingBoxLeft = block.boundingBox?.left ?: 0,
            boundingBoxTop = block.boundingBox?.top ?: 0,
            boundingBoxRight = block.boundingBox?.right ?: 0,
            boundingBoxBottom = block.boundingBox?.bottom ?: 0
        )
    }

    val allConfidences = textBlocks.flatMap { block ->
        block.lines.flatMap { line ->
            line.elements.mapNotNull { it.confidence }
        }
    }
    val avgConfidence = if (allConfidences.isNotEmpty()) {
        allConfidences.average().toFloat()
    } else {
        1.0f
    }

    return OcrResult.Success(
        text = text,
        blocks = blocks,
        confidence = avgConfidence
    )
}
