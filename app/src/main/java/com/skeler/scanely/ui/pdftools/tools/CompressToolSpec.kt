/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.ui.pdftools.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.skeler.scanely.R
import com.skeler.scanely.core.pdfeditor.engine.CompressionLevel
import com.skeler.scanely.core.pdftools.PdfTool
import com.skeler.scanely.core.pdftools.PdfToolEngine
import com.skeler.scanely.core.pdftools.PdfToolKey
import com.skeler.scanely.core.pdftools.ToolInput
import com.skeler.scanely.core.pdftools.ToolJobInput
import com.skeler.scanely.core.pdftools.ToolResult
import com.skeler.scanely.ui.pdftools.OPTIONS_ROW_GAP
import com.skeler.scanely.ui.pdftools.PrimaryActionButton
import com.skeler.scanely.ui.pdftools.SelectableRow
import com.skeler.scanely.ui.pdftools.ToolOptionsState
import com.skeler.scanely.ui.pdftools.ToolSpec
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap
import javax.inject.Inject

sealed interface CompressOptions {
    data class Level(val level: CompressionLevel) : CompressOptions

    /** The best quality that comes to at most [bytes], for an upload limit. */
    data class Fit(val bytes: Long) : CompressOptions
}

/** Compress is the one tool whose whole point is the size, so its result shows the saving. */
class CompressToolSpec @Inject constructor(private val engine: PdfToolEngine) : ToolSpec {
    override val tool = PdfTool.COMPRESS
    override val input = ToolInput.PDF

    @Composable
    override fun Options(state: ToolOptionsState, onRun: (options: Any) -> Unit) {
        val document = state.documents.firstOrNull() ?: return
        var level by rememberSaveable { mutableStateOf(CompressionLevel.BALANCED) }
        var fitting by rememberSaveable { mutableStateOf(false) }
        val suggested = remember(document.file) { TargetSize.suggestedFor(document.sizeBytes) }
        var amount by rememberSaveable(document.file.path) { mutableStateOf(suggested.amount) }
        var unit by rememberSaveable(document.file.path) { mutableStateOf(suggested.unit) }
        val target = TargetSize(amount, unit)

        Column(
            modifier = Modifier.selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(OPTIONS_ROW_GAP)
        ) {
            COMPRESS_CHOICES.forEach { choice ->
                SelectableRow(
                    title = stringResource(choice.title),
                    body = stringResource(choice.body),
                    selected = !fitting && level == choice.level,
                    onSelect = {
                        fitting = false
                        level = choice.level
                    }
                )
            }
            SelectableRow(
                title = stringResource(R.string.pdf_tool_compress_fit),
                body = stringResource(R.string.pdf_tool_compress_fit_body),
                selected = fitting,
                onSelect = { fitting = true }
            )
        }
        if (fitting) {
            TargetSizeControls(
                target = target,
                sizeBytes = document.sizeBytes,
                onChange = {
                    amount = it.amount
                    unit = it.unit
                }
            )
        }
        val bytes = target.bytes?.takeIf { it < document.sizeBytes }
        PrimaryActionButton(
            text = stringResource(R.string.pdf_tool_compress_action),
            enabled = !fitting || bytes != null,
            onClick = {
                onRun(if (fitting && bytes != null) CompressOptions.Fit(bytes) else CompressOptions.Level(level))
            }
        )
    }

    override suspend fun run(input: ToolJobInput, options: Any): ToolResult {
        val document = input.documents.first()
        return when (val chosen = options as CompressOptions) {
            is CompressOptions.Level -> engine.compress(document, chosen.level, input.run, input.onProgress)
            is CompressOptions.Fit -> engine.compressToFit(document, chosen.bytes, input.run, input.onProgress)
        }.copy(showSizeChange = true)
    }
}

private data class CompressChoice(val level: CompressionLevel, val title: Int, val body: Int)

private val COMPRESS_CHOICES = listOf(
    CompressChoice(
        CompressionLevel.LOSSLESS,
        R.string.pdf_tool_compress_lossless,
        R.string.pdf_tool_compress_lossless_body
    ),
    CompressChoice(
        CompressionLevel.BALANCED,
        R.string.pdf_tool_compress_balanced,
        R.string.pdf_tool_compress_balanced_body
    ),
    CompressChoice(
        CompressionLevel.SMALLEST,
        R.string.pdf_tool_compress_smallest,
        R.string.pdf_tool_compress_smallest_body
    )
)

@Module
@InstallIn(SingletonComponent::class)
abstract class CompressToolModule {
    @Binds
    @IntoMap
    @PdfToolKey(PdfTool.COMPRESS)
    abstract fun bind(spec: CompressToolSpec): ToolSpec
}
