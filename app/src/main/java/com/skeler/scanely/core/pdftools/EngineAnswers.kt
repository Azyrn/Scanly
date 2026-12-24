/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools

import android.util.Log
import com.skeler.scanely.core.pdf.ScanExporter
import com.skeler.scanely.core.pdfeditor.engine.QpdfResult
import java.io.File
import java.io.IOException

private const val TAG = "PdfTools"

/** Turns a qpdf answer into the failure the user can act on. */
internal fun QpdfResult.requireOk(label: String) {
    val message = when (this) {
        QpdfResult.Ok -> return
        QpdfResult.WrongPassword -> throw ToolException(ToolFailure.WrongPassword)
        is QpdfResult.Failed -> message
        is QpdfResult.BadUsage -> message
    }
    throw engineFailure(label, message)
}

/**
 * What to throw when the engine failed with [message]. qpdf reports a full disk only as text, so the
 * message goes through the same ENOSPC check as an import: a full disk is something the user can fix.
 */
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
internal fun File.requireWritten(label: String) {
    if (!isFile || length() == 0L) {
        Log.w(TAG, "$label reported success but wrote no output")
        throw ToolException(ToolFailure.Failed("$label wrote no output"))
    }
}

internal fun File.toPdfOutput(label: String, password: String = ""): ToolOutput {
    requireWritten(label)
    return ToolOutput(this, name, ScanExporter.PDF_MIME_TYPE, length(), password)
}
