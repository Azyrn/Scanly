/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.organize

import com.skeler.scanely.core.pdfeditor.engine.QpdfEngine
import com.skeler.scanely.core.pdftools.ToolDocument
import com.skeler.scanely.core.pdftools.ToolResult
import com.skeler.scanely.core.pdftools.ToolWorkspace
import com.skeler.scanely.core.pdftools.requireOk
import com.skeler.scanely.core.pdftools.toPdfOutput
import kotlinx.coroutines.ensureActive
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

private const val SUFFIX_MERGED = "_merged"

/**
 * Joins PDFs, in the order the user arranged them, into one new document.
 *
 * Each input may have its own password: a locked one is read with the password the user already
 * typed for it instead of failing the whole merge. The result starts from an empty document, so no
 * single input's encryption or metadata is carried over to the combined file.
 */
@Singleton
class MergeJob @Inject constructor(
    private val qpdf: QpdfEngine,
    private val workspace: ToolWorkspace
) {

    suspend fun merge(
        documents: List<ToolDocument>,
        run: File,
        onProgress: (Float?) -> Unit
    ): ToolResult {
        require(documents.size >= 2) { "merge needs at least two documents" }
        val inputBytes = documents.sumOf { it.sizeBytes }
        workspace.requireSpace((inputBytes * SPACE_FACTOR).toLong())

        val output = File(run, baseName(documents.first().displayName) + SUFFIX_MERGED + PDF_EXTENSION)
        var delivered = false
        try {
            val passwords = documents.map { it.password }
            val result = qpdf.merge(documents.map { it.file }, output, passwords, onProgress = onProgress)
            coroutineContext.ensureActive()
            result.requireOk("merge")
            val toolOutput = output.toPdfOutput("merge")
            onProgress(1f)
            delivered = true
            return ToolResult(listOf(toolOutput), inputBytes)
        } finally {
            if (!delivered) output.delete()
        }
    }
}
