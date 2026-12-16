/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.ui.pdftools.tools

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.skeler.scanely.R
import com.skeler.scanely.core.pdftools.PdfTool
import com.skeler.scanely.core.pdftools.PdfToolKey
import com.skeler.scanely.core.pdftools.ToolInput
import com.skeler.scanely.core.pdftools.ToolJobInput
import com.skeler.scanely.core.pdftools.ToolResult
import com.skeler.scanely.core.pdftools.text.ExtractTextJob
import com.skeler.scanely.core.pdftools.text.TextFormat
import com.skeler.scanely.ui.pdftools.PrimaryActionButton
import com.skeler.scanely.ui.pdftools.SelectableRow
import com.skeler.scanely.ui.pdftools.ToolOptionsState
import com.skeler.scanely.ui.pdftools.ToolSpec
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap

data class ExtractTextOptions(
    val format: TextFormat,
    val pageSeparators: Boolean,
    val images: Boolean,
    val removeEdgeText: Boolean = false
)

/**
 * One file for the whole document: plain text, or the text with its structure as Markdown or HTML.
 * The grid shows it twice, as Extract text (plain text first) and as PDF to Markdown (Markdown
 * first), so people find it under either name; both run the same job.
 *
 * Page markers default on for plain text: without them a reader can't tell which page a passage came
 * from. Markdown and HTML read as one document, so there they default off.
 */
class ExtractTextToolSpec(
    private val job: ExtractTextJob,
    override val tool: PdfTool,
    private val defaultFormat: TextFormat
) : ToolSpec {
    override val input = ToolInput.PDF

    @Composable
    override fun Options(state: ToolOptionsState, onRun: (options: Any) -> Unit) {
        var format by rememberSaveable { mutableStateOf(defaultFormat) }
        var separators by rememberSaveable { mutableStateOf(defaultFormat == TextFormat.TEXT) }
        var images by rememberSaveable { mutableStateOf(false) }
        var edgeText by rememberSaveable { mutableStateOf(false) }
        val structured = format != TextFormat.TEXT
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
            FORMATS.forEach { (choice, title, body) ->
                SelectableRow(
                    title = stringResource(title),
                    body = stringResource(body),
                    selected = format == choice,
                    onSelect = { format = choice }
                )
            }
        }
        SwitchRow(
            title = stringResource(R.string.pdf_tool_extract_text_separators),
            body = stringResource(if (structured) MARKERS_STRUCTURED else MARKERS_TEXT),
            checked = separators,
            onCheckedChange = { separators = it }
        )
        if (structured) {
            SwitchRow(
                title = stringResource(R.string.pdf_tool_pdf_to_markdown_images),
                body = stringResource(R.string.pdf_tool_pdf_to_markdown_images_body),
                checked = images,
                onCheckedChange = { images = it }
            )
            SwitchRow(
                title = stringResource(R.string.pdf_tool_pdf_to_markdown_edges),
                body = stringResource(R.string.pdf_tool_pdf_to_markdown_edges_body),
                checked = edgeText,
                onCheckedChange = { edgeText = it }
            )
        }
        PrimaryActionButton(
            text = stringResource(R.string.pdf_tool_extract_text_action),
            enabled = state.documents.isNotEmpty(),
            onClick = { onRun(ExtractTextOptions(format, separators, structured && images, structured && edgeText)) }
        )
    }

    override suspend fun run(input: ToolJobInput, options: Any): ToolResult {
        val chosen = options as ExtractTextOptions
        return job.extract(
            input.documents.first(),
            chosen.pageSeparators,
            input.run,
            format = chosen.format,
            images = chosen.images,
            removeEdgeText = chosen.removeEdgeText,
            onProgress = input.onProgress
        )
    }

    private companion object {
        val MARKERS_STRUCTURED = R.string.pdf_tool_pdf_to_markdown_markers_body
        val MARKERS_TEXT = R.string.pdf_tool_extract_text_separators_body
        val FORMATS = listOf(
            Triple(
                TextFormat.TEXT,
                R.string.pdf_tool_pdf_to_markdown_format_text,
                R.string.pdf_tool_pdf_to_markdown_format_text_body
            ),
            Triple(
                TextFormat.MARKDOWN,
                R.string.pdf_tool_pdf_to_markdown_format_markdown,
                R.string.pdf_tool_pdf_to_markdown_format_markdown_body
            ),
            Triple(
                TextFormat.HTML,
                R.string.pdf_tool_pdf_to_markdown_format_html,
                R.string.pdf_tool_pdf_to_markdown_format_html_body
            )
        )
    }
}

/** The whole row toggles, matching the shared selectable rows' card look. */
@Composable
private fun SwitchRow(title: String, body: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = ROW_SHAPE,
        color = colors.surfaceContainerLow,
        border = BorderStroke(ROW_BORDER, colors.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(ROW_SHAPE)
            .toggleable(value = checked, onValueChange = onCheckedChange, role = Role.Switch)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = ROW_PADDING_H, vertical = ROW_PADDING_V),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = ROW_PADDING_H)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(body, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Switch(checked = checked, onCheckedChange = null)
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
object ExtractTextToolModule {
    @Provides
    @IntoMap
    @PdfToolKey(PdfTool.EXTRACT_TEXT)
    fun extractText(job: ExtractTextJob): ToolSpec =
        ExtractTextToolSpec(job, PdfTool.EXTRACT_TEXT, TextFormat.TEXT)
}

private val ROW_SHAPE = RoundedCornerShape(16.dp)
private val ROW_BORDER = 1.dp
private val ROW_PADDING_H = 12.dp
private val ROW_PADDING_V = 12.dp
private val ROW_GAP = 8.dp
