/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.engine

import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** What a recipient may still do with an encrypted document. */
data class PdfPermissions(
    val printing: Boolean = true,
    val highResPrinting: Boolean = true,
    val modifying: Boolean = false,
    val extracting: Boolean = false,
    val annotating: Boolean = true,
    val fillingForms: Boolean = true,
    val assembling: Boolean = false,
    /** Extraction for screen readers. Disabling it is hostile; kept separate so it stays opt-out. */
    val accessibility: Boolean = true
)

/**
 * What one compression pass may do.
 *
 * [jpegQuality] zero leaves images untouched, the only pixel-identical setting. Higher re-encodes
 * as JPEG, but only images at least [minImageEdge] on a side: re-encoding a 32-pixel icon costs
 * quality and saves nothing, and an image that would not shrink clearly is kept as it is.
 *
 * [targetDpi] is the resolution images are brought down to when they hold well over that many
 * pixels per inch at the size the page shows them; zero never resamples.
 */
data class CompressionSettings(
    val jpegQuality: Int,
    val minImageEdge: Int,
    val targetDpi: Int = 0,
    val flateLevel: Int = MAX_FLATE_LEVEL
) {
    val touchesImages: Boolean get() = jpegQuality > 0

    companion object {
        const val MAX_FLATE_LEVEL = 9
        const val MIN_QUALITY = 10
        const val MAX_QUALITY = 95

        /** Low enough to catch a scanned page's images without chasing icons and rules. */
        const val DEFAULT_MIN_EDGE = 200
    }
}

enum class EncryptionState {
    /** Readable, not encrypted. */
    PLAIN,

    /** Encrypted, and the password given (possibly empty, for owner-only restrictions) opened it. */
    OPENED,

    /** Encrypted, and the password given didn't open it. */
    NEEDS_PASSWORD,

    /** Not readable at all: damaged, or not a PDF. */
    UNREADABLE
}

enum class CompressionLevel(val settings: CompressionSettings) {
    /** Re-packs structure only. Images are untouched, so the result is visually identical. */
    LOSSLESS(CompressionSettings(jpegQuality = 0, minImageEdge = 0)),
    BALANCED(CompressionSettings(jpegQuality = 75, minImageEdge = 200, targetDpi = 150)),
    SMALLEST(CompressionSettings(jpegQuality = 50, minImageEdge = 200, targetDpi = 110))
}

/**
 * Structural PDF surgery. pdfium renders and reads, qpdf rewrites — this is the rewrite half.
 *
 * Every operation is out-of-place: it reads [input] and writes a new [output]. Nothing mutates a
 * file the user still has open, which is what makes the staged edit stack in `EditSession`
 * safely discardable.
 */
@Singleton
class QpdfEngine @Inject constructor() {

    /**
     * Joins whole documents into one, with their bookmarks, links, form fields, layers and
     * attachments. [passwords] opens the input at the same place; none for a plain one. The result
     * is unlocked, unless [keepLock] gives it the first input's passwords and permissions.
     */
    suspend fun merge(
        inputs: List<File>,
        output: File,
        passwords: List<String> = emptyList(),
        keepLock: Boolean = false,
        onProgress: (Float) -> Unit = {}
    ): QpdfResult {
        require(inputs.isNotEmpty()) { "merge needs at least one input" }
        return Qpdf.cancellable(onProgress) { control ->
            Qpdf.toResult(
                Qpdf.nativeMerge(
                    Array(inputs.size) { inputs[it].absolutePath },
                    Array(inputs.size) { passwords.getOrElse(it) { "" } },
                    output.absolutePath,
                    keepLock,
                    control
                )
            )
        }
    }

    /**
     * Keeps [pages] (0-based), in that order: deletion, extraction and reordering are all this one
     * operation. What only belonged to the other pages leaves the file with them.
     */
    suspend fun selectPages(
        input: File,
        output: File,
        pages: List<Int>,
        password: String = "",
        onProgress: (Float) -> Unit = {}
    ): QpdfResult = Qpdf.cancellable(onProgress) { control ->
        Qpdf.toResult(
            Qpdf.nativeSelectPages(input.absolutePath, output.absolutePath, password, pages.toIntArray(), control)
        )
    }

    suspend fun rotatePages(
        input: File,
        output: File,
        degrees: Int,
        spec: String,
        password: String = ""
    ): QpdfResult = onIo {
        Qpdf.run(
            *passwordArgs(password),
            "--rotate=${if (degrees >= 0) "+" else ""}$degrees:$spec",
            input.absolutePath,
            output.absolutePath
        )
    }

    /**
     * Stamps [stamp] over [input]. This is how annotations, signatures and retyped text reach the
     * page: they are rendered to a transparent overlay PDF with Android's own PdfDocument, then
     * composited here, leaving the original page objects untouched. [targets] pairs a page with
     * the stamp page it receives, both 0-based.
     */
    @Suppress("LongParameterList")
    suspend fun overlay(
        input: File,
        stamp: File,
        output: File,
        targets: List<Pair<Int, Int>>,
        under: Boolean = false,
        password: String = "",
        onProgress: (Float) -> Unit = {}
    ): QpdfResult = Qpdf.cancellable(onProgress) { control ->
        Qpdf.toResult(
            Qpdf.nativeStamp(
                input.absolutePath,
                stamp.absolutePath,
                output.absolutePath,
                password,
                IntArray(targets.size) { targets[it].first },
                IntArray(targets.size) { targets[it].second },
                under,
                control
            )
        )
    }

    suspend fun compress(
        input: File,
        output: File,
        settings: CompressionSettings,
        password: String = "",
        onProgress: (Float) -> Unit = {}
    ): QpdfResult = Qpdf.cancellable(onProgress) { control ->
        Qpdf.toResult(
            Qpdf.nativeCompress(
                input.absolutePath,
                output.absolutePath,
                password,
                settings.jpegQuality,
                settings.targetDpi,
                settings.minImageEdge,
                settings.flateLevel,
                control
            )
        )
    }

    suspend fun encrypt(
        input: File,
        output: File,
        userPassword: String,
        ownerPassword: String,
        permissions: PdfPermissions = PdfPermissions(),
        openPassword: String = ""
    ): QpdfResult = onIo {
        Qpdf.run(
            *passwordArgs(openPassword),
            "--encrypt",
            "--user-password=$userPassword",
            "--owner-password=$ownerPassword",
            "--bits=256",
            *permissionArgs(permissions),
            "--",
            input.absolutePath,
            output.absolutePath
        )
    }

    suspend fun decrypt(input: File, output: File, password: String): QpdfResult = onIo {
        Qpdf.run(
            "--password=$password",
            "--decrypt",
            input.absolutePath,
            output.absolutePath
        )
    }

    /**
     * Makes emoji of several characters (a skin tone, a family) copy and search as themselves in a PDF
     * Chrome printed; false, with nothing written, when they already do or the file can't be changed.
     */
    suspend fun nameEmoji(input: File, output: File): Boolean = withContext(Dispatchers.IO) {
        Qpdf.nativeNameEmoji(input.absolutePath, output.absolutePath) == 1
    }

    /** [boxes] are page-point rectangles from the top left of the page as shown, keyed by page index. */
    suspend fun setCropBoxes(
        input: File,
        output: File,
        boxes: Map<Int, Rect>,
        password: String = ""
    ): QpdfResult = onIo {
        val indices = boxes.keys.toIntArray()
        val flat = FloatArray(indices.size * CROP_BOX_FLOATS)
        indices.forEachIndexed { i, pageIndex ->
            val box = boxes.getValue(pageIndex)
            floatArrayOf(box.left, box.top, box.right, box.bottom).copyInto(flat, i * CROP_BOX_FLOATS)
        }
        Qpdf.toResult(
            Qpdf.nativeSetCropBoxes(input.absolutePath, output.absolutePath, password, indices, flat)
        )
    }

    suspend fun stripMetadata(
        input: File,
        output: File,
        stripXmp: Boolean = true,
        password: String = ""
    ): QpdfResult = onIo {
        Qpdf.toResult(
            Qpdf.nativeStripMetadata(
                input.absolutePath,
                output.absolutePath,
                password,
                stripXmp
            )
        )
    }

    /** The four answers [isEncrypted] folds together, for callers that must tell them apart. */
    suspend fun encryptionState(file: File, password: String = ""): EncryptionState = onIo {
        when (Qpdf.nativeEncryptionState(file.absolutePath, password)) {
            0 -> EncryptionState.PLAIN
            1 -> EncryptionState.OPENED
            Qpdf.ERR_PASSWORD -> EncryptionState.NEEDS_PASSWORD
            else -> EncryptionState.UNREADABLE
        }
    }

    /**
     * True for an encrypted file, including one [password] doesn't open; false for a readable
     * unencrypted one; null when the file couldn't be read at all — damaged, or not a PDF.
     */
    suspend fun isEncrypted(file: File, password: String = ""): Boolean? = onIo {
        when (Qpdf.nativeEncryptionState(file.absolutePath, password)) {
            0 -> false
            1, Qpdf.ERR_PASSWORD -> true
            else -> null
        }
    }

    /** Moves the cross-reference table to the front so a shared file starts rendering sooner. */
    suspend fun linearize(input: File, output: File, password: String = ""): QpdfResult = onIo {
        Qpdf.run(
            *passwordArgs(password),
            "--linearize",
            input.absolutePath,
            output.absolutePath
        )
    }
}

private const val CROP_BOX_FLOATS = 4

private fun passwordArgs(password: String): Array<String> =
    if (password.isEmpty()) emptyArray() else arrayOf("--password=$password")

private fun permissionArgs(p: PdfPermissions): Array<String> = arrayOf(
    "--print=" + when {
        !p.printing -> "none"
        p.highResPrinting -> "full"
        else -> "low"
    },
    "--modify=" + if (p.modifying) "all" else "none",
    "--extract=" + yn(p.extracting),
    "--annotate=" + yn(p.annotating),
    "--form=" + yn(p.fillingForms),
    "--assemble=" + yn(p.assembling),
    "--accessibility=" + yn(p.accessibility)
)

private fun yn(value: Boolean): String = if (value) "y" else "n"

private suspend fun <T> onIo(block: () -> T): T = withContext(Dispatchers.IO) { block() }
