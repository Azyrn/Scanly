package com.skeler.scanely.core.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.graphics.scale
import dagger.hilt.android.qualifiers.ApplicationContext
import okio.Buffer
import okio.ByteString
import okio.source
import javax.inject.Inject
import javax.inject.Singleton

/** Builds upload payloads; the server alone determines billable page counts. */
@Singleton
internal class PayloadFactory @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    class PayloadException(message: String) : Exception(message)

    sealed interface Payload {
        class File(
            val bytes: ByteString,
            val mimeType: String,
            val fileName: String
        ) : Payload

        data class LocalText(val text: String) : Payload
    }

    fun isPlainText(uri: Uri): Boolean =
        context.contentResolver.getType(uri) == TEXT_MIME_TYPE

    fun create(uri: Uri, maxUploadBytes: Long = MAX_UPLOAD_BYTES): Payload {
        val mimeType = context.contentResolver.getType(uri) ?: "application/octet-stream"
        val uploadLimit = maxUploadBytes.coerceIn(0, MAX_UPLOAD_BYTES)

        return when {
            mimeType == TEXT_MIME_TYPE -> textPayload(uri)
            mimeType.startsWith("image/") -> imagePayload(uri, uploadLimit)
            mimeType == PDF_MIME_TYPE || mimeType in OFFICE_MIME_TYPES -> documentPayload(uri, mimeType, uploadLimit)
            else -> throw unsupportedType(mimeType)
        }
    }

    private fun textPayload(uri: Uri): Payload {
        val bytes = loadFileBytes(uri) ?: throw PayloadException("Failed to read text file")
        return Payload.LocalText(bytes.utf8())
    }

    private fun imagePayload(uri: Uri, uploadLimit: Long): Payload {
        val bitmap = loadBitmapFromUri(uri) ?: throw PayloadException("Failed to load image")
        return try {
            // Downscaling limits upload size without changing image page cost.
            val bytes = encodeJpeg(bitmap)
            if (bytes.size > uploadLimit) throw PayloadException("This image exceeds your plan's upload limit.")
            Payload.File(bytes, "image/jpeg", "scan.jpg")
        } finally {
            bitmap.recycle()
        }
    }

    private fun documentPayload(uri: Uri, mimeType: String, uploadLimit: Long): Payload {
        val bytes = loadFileBytes(uri, uploadLimit) ?: throw PayloadException("Failed to read document")
        return Payload.File(bytes, mimeType, if (mimeType == PDF_MIME_TYPE) "document.pdf" else "document")
    }

    private fun unsupportedType(mimeType: String) = PayloadException(
        "Unsupported file type: $mimeType\n\n" +
            "Supported:\n" +
            "• PDF files (.pdf)\n" +
            "• Word (.doc, .docx)\n" +
            "• PowerPoint (.ppt, .pptx)\n" +
            "• OpenDocument (.odt, .odp)\n" +
            "• Text files (.txt)\n" +
            "• Images (.jpg, .png, .webp)\n\n" +
            "For Excel files, please convert to PDF first."
    )

    private fun encodeJpeg(bitmap: Bitmap): ByteString {
        val scaled = downscale(bitmap)
        val output = Buffer()
        return try {
            if (!scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output.outputStream())) {
                throw PayloadException("Failed to encode image")
            }
            output.snapshot()
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    private fun downscale(bitmap: Bitmap): Bitmap {
        val maxDim = maxOf(bitmap.width, bitmap.height)
        if (maxDim <= MAX_IMAGE_DIMENSION) return bitmap
        val ratio = MAX_IMAGE_DIMENSION.toFloat() / maxDim
        val width = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val height = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return bitmap.scale(width, height)
    }

    private fun loadFileBytes(uri: Uri, maxBytes: Long = MAX_UPLOAD_BYTES): ByteString? = try {
        context.contentResolver.openInputStream(uri)?.source()?.use { input ->
            val bytes = Buffer()
            while (bytes.size <= maxBytes) {
                // Snapshot shares these segments with the immutable, replayable upload body.
                if (input.read(bytes, maxBytes - bytes.size + 1) < 0) return@use bytes.snapshot()
            }
            throw PayloadException("This file exceeds the upload size limit.")
        }
    } catch (e: PayloadException) {
        throw e
    } catch (e: Exception) {
        aiDebug { "read file failed: ${e.message}" }
        null
    }

    private fun loadBitmapFromUri(uri: Uri): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            var sample = 1
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            while (longest / sample > MAX_IMAGE_DIMENSION * 2) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }
    } catch (e: Exception) {
        aiDebug { "load bitmap failed: ${e.message}" }
        null
    }

    companion object {
        private const val PDF_MIME_TYPE = "application/pdf"
        private const val TEXT_MIME_TYPE = "text/plain"

        val OFFICE_MIME_TYPES = setOf(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        )

        // Client memory ceiling, not an entitlement. Per-plan limits still come from /v1/me.
        const val MAX_UPLOAD_BYTES = 50L * 1024 * 1024
        private const val MAX_IMAGE_DIMENSION = 1536
        private const val JPEG_QUALITY = 85
    }
}
