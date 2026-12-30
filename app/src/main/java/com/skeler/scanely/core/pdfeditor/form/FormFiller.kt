/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import android.util.Log
import com.skeler.scanely.core.pdfeditor.engine.Qpdf
import com.skeler.scanely.core.pdfeditor.engine.QpdfResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Reads a PDF's form and writes values into it. */
@Singleton
class FormFiller @Inject constructor(private val appearance: FormAppearance) {

    /** The form of [file]; null when it has none, or one too broken to use as a form. */
    suspend fun read(file: File, password: String = ""): PdfForm? = withContext(Dispatchers.IO) {
        try {
            Qpdf.nativeFormFields(file.absolutePath, password)?.let(PdfForm::parse)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Unreadable form", e)
            null
        }
    }

    /**
     * Writes [input] to [output] with [values] in its fields, by field name. [lock] turns every field into
     * page content. With [onlyPage] the result is that page alone, which is what a preview needs. [styles] says how
     * the text of a box looks where that is not left to the form.
     */
    @Suppress("LongParameterList")
    suspend fun fill(
        input: File,
        output: File,
        values: Map<String, String>,
        workspace: File,
        password: String = "",
        lock: Boolean = false,
        onlyPage: Int? = null,
        form: PdfForm? = null,
        styles: Map<FormWidget, FormTextStyle> = emptyMap()
    ): QpdfResult = withContext(Dispatchers.IO) {
        val current = form ?: read(input, password) ?: PdfForm(emptyList())
        val filled = current.withTotals(values)
        val (shown, hidden) = current.revealed(filled).toList().partition { it.second }
        val looks = current.looksFor(filled).filter { onlyPage == null || it.widget.page == onlyPage }
            .map { it.copy(style = styles[it.widget] ?: it.style) }
        val drawings = File(workspace, "looks.pdf")
        try {
            if (looks.isNotEmpty()) appearance.compose(looks, drawings)
            Qpdf.toResult(
                Qpdf.nativeFillForm(
                    inPath = input.absolutePath,
                    looksPath = if (looks.isEmpty()) "" else drawings.absolutePath,
                    outPath = output.absolutePath,
                    password = password,
                    names = filled.keys.toTypedArray(),
                    values = filled.values.toTypedArray(),
                    widgets = looks.flatMap { listOf(it.widget.page, it.widget.index) }.toIntArray(),
                    states = Array(looks.size) { i ->
                        if (looks[i].field.type.isSwitch) looks[i].widget.onState else ""
                    },
                    shown = shown.map { it.first }.toTypedArray(),
                    hidden = hidden.map { it.first }.toTypedArray(),
                    lock = lock,
                    onlyPage = onlyPage ?: -1
                )
            )
        } finally {
            drawings.delete()
        }
    }

    private companion object {
        const val TAG = "FormFiller"
    }
}

/**
 * The boxes that need a new drawing once the fields hold [values]: every box of a changed text or choice
 * field, and switched-on buttons the file has no drawing for. A form that left the drawing to the viewer
 * gets one for each value it already held too, because after a save no viewer will redraw it.
 */
internal fun PdfForm.looksFor(values: Map<String, String>): List<FormLook> {
    val shown = revealed(values).filterValues { it }.keys
    return fields.flatMap { field -> looksFor(field, values, isShownNow = field.name in shown) }
}

private fun PdfForm.looksFor(field: FormField, values: Map<String, String>, isShownNow: Boolean): List<FormLook> {
    val value = values[field.name] ?: field.value
    val isChanged = field.name in values || isShownNow
    return field.widgets.filter { widget ->
        when {
            field.type.isSwitch -> !widget.isDrawn && value == widget.onState
            field.takesText -> isChanged || needsDrawing && value.isNotEmpty()
            else -> false
        }
    }.map { FormLook(field, it, value) }
}
