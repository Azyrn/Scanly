/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.organize

import android.util.Log
import com.skeler.scanely.core.pdf.ScanExporter
import com.skeler.scanely.core.pdfeditor.engine.QpdfResult
import com.skeler.scanely.core.pdftools.ToolException
import com.skeler.scanely.core.pdftools.ToolFailure
import com.skeler.scanely.core.pdftools.ToolOutput
import com.skeler.scanely.core.pdftools.ToolWorkspace
import com.skeler.scanely.core.pdftools.isOutOfSpace
import java.io.File
import java.io.IOException

private const val TAG = "OrganizeJobs"

internal const val PDF_EXTENSION = ".pdf"

/** Space for an output and qpdf's own temporaries, which can briefly outgrow the output. */
internal const val SPACE_FACTOR = 1.2

/**
 * Turns a qpdf answer into the failure the user can act on, the same mapping PdfToolEngine uses:
 * a full disk only arrives as text, so the message goes through the ENOSPC check.
 */
internal fun QpdfResult.requireOk(label: String) {
    val message = when (this) {
        QpdfResult.Ok -> return
        QpdfResult.WrongPassword -> throw ToolException(ToolFailure.WrongPassword)
        is QpdfResult.Failed -> message
        is QpdfResult.BadUsage -> message
    }
    throw engineFailure(label, message)
}

/** What to throw when the engine failed with [message]. */
internal fun engineFailure(label: String, message: String): ToolException {
    // qpdf messages name the file path and the failing object, never contents or passwords.
    Log.w(TAG, "$label failed: $message")
    return if (IOException(message).isOutOfSpace()) {
        ToolException(ToolFailure.LowStorage)
    } else {
        ToolException(ToolFailure.Failed(message))
    }
}

/** A success that wrote nothing is still a failure; nothing empty is ever offered to share. */
internal fun File.toPdfOutput(label: String, password: String = ""): ToolOutput {
    if (!isFile || length() == 0L) {
        Log.w(TAG, "$label reported success but wrote no output")
        throw ToolException(ToolFailure.Failed("$label wrote no output"))
    }
    return ToolOutput(this, name, ScanExporter.PDF_MIME_TYPE, length(), password)
}

/** The display name without its extension, sanitised before any suffix goes on so ".pdf" survives the cap. */
internal fun baseName(displayName: String): String =
    ToolWorkspace.safeFileName(displayName.substringBeforeLast('.').ifBlank { displayName })

/** "01", "02" … wide enough for [count], so the parts sort in order in any file manager. */
internal fun partNumber(index: Int, count: Int): String =
    (index + 1).toString().padStart(maxOf(MIN_PART_DIGITS, count.toString().length), '0')

private const val MIN_PART_DIGITS = 2
