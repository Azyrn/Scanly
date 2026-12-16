/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.ui.pdftools.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.skeler.scanely.R
import com.skeler.scanely.core.pdftools.PdfTool
import com.skeler.scanely.core.pdftools.PdfToolKey
import com.skeler.scanely.core.pdftools.ToolInput
import com.skeler.scanely.core.pdftools.ToolJobInput
import com.skeler.scanely.core.pdftools.ToolResult
import com.skeler.scanely.core.pdftools.html2pdf.HtmlMargins
import com.skeler.scanely.core.pdftools.html2pdf.HtmlPaper
import com.skeler.scanely.core.pdftools.html2pdf.HtmlToPdfJob
import com.skeler.scanely.core.pdftools.html2pdf.HtmlToPdfOptions
import com.skeler.scanely.ui.pdftools.OPTIONS_SECTION_GAP
import com.skeler.scanely.ui.pdftools.OptionsBody
import com.skeler.scanely.ui.pdftools.PrimaryActionButton
import com.skeler.scanely.ui.pdftools.ToolOptionsState
import com.skeler.scanely.ui.pdftools.ToolSpec
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap
import javax.inject.Inject

/**
 * A page, a .zip of a page and its files, an .mhtml archive — or no file at all: closing the
 * picker leaves this screen open with a box to paste markup into ([minInputs] 0).
 */
class HtmlToPdfToolSpec @Inject constructor(private val job: HtmlToPdfJob) : ToolSpec {
    override val tool = PdfTool.HTML_TO_PDF
    override val input = ToolInput.HTML
    override val minInputs = 0

    /**
     * The pasted markup, kept here rather than in `remember` so a cancel or a failed run doesn't
     * lose it (this spec lives as long as the tool screen's ViewModel). Not saved across process
     * death: a long page would overflow the saved-state limit.
     */
    private var draft by mutableStateOf("")

    @Composable
    override fun Options(state: ToolOptionsState, onRun: (options: Any) -> Unit) {
        var paper by rememberSaveable { mutableStateOf(HtmlPaper.A4) }
        var landscape by rememberSaveable { mutableStateOf(false) }
        var margins by rememberSaveable { mutableStateOf(HtmlMargins.NORMAL) }
        var onePage by rememberSaveable { mutableStateOf(false) }
        var backgrounds by rememberSaveable { mutableStateOf(true) }
        val hasFile = state.files.isNotEmpty()

        Column(verticalArrangement = Arrangement.spacedBy(OPTIONS_SECTION_GAP)) {
            OptionsBody(stringResource(R.string.pdf_tool_html_to_pdf_body))
            if (hasFile) {
                TextButton(onClick = { state.onRemove(0) }) {
                    Text(stringResource(R.string.pdf_tool_html_to_pdf_paste_instead))
                }
            } else {
                OutlinedButton(onClick = state.onAddFiles, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.pdf_tool_html_to_pdf_choose))
                }
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text(stringResource(R.string.pdf_tool_html_to_pdf_paste_label)) },
                    minLines = PASTE_MIN_LINES,
                    maxLines = PASTE_MAX_LINES,
                    modifier = Modifier.fillMaxWidth().heightIn(min = PASTE_MIN_HEIGHT)
                )
            }
            ChipChoice(R.string.pdf_tool_html_to_pdf_page_size, PAPER_CHOICES, paper, { paper = it })
            ChipChoice(R.string.pdf_tool_html_to_pdf_orientation, ORIENTATION_CHOICES, landscape, { landscape = it })
            ChipChoice(R.string.pdf_tool_html_to_pdf_margins, MARGIN_CHOICES, margins, { margins = it })
            ChipChoice(R.string.pdf_tool_html_to_pdf_layout, LAYOUT_CHOICES, onePage, { onePage = it })
            ImageSwitchRow(
                title = stringResource(R.string.pdf_tool_html_to_pdf_backgrounds),
                body = stringResource(R.string.pdf_tool_html_to_pdf_backgrounds_body),
                checked = backgrounds,
                onCheckedChange = { backgrounds = it }
            )
            PrimaryActionButton(
                text = stringResource(R.string.pdf_tool_html_to_pdf_action),
                enabled = hasFile || draft.isNotBlank(),
                onClick = {
                    onRun(
                        HtmlToPdfOptions(
                            paper = paper,
                            landscape = landscape,
                            margins = margins,
                            onePage = onePage,
                            backgrounds = backgrounds,
                            pastedHtml = if (hasFile) null else draft
                        )
                    )
                }
            )
        }
    }

    override suspend fun run(input: ToolJobInput, options: Any): ToolResult =
        job.convert(input, options as HtmlToPdfOptions).result
}

@Module
@InstallIn(SingletonComponent::class)
abstract class HtmlToPdfToolModule {
    @Binds
    @IntoMap
    @PdfToolKey(PdfTool.HTML_TO_PDF)
    abstract fun bind(spec: HtmlToPdfToolSpec): ToolSpec
}

private val PAPER_CHOICES = listOf(
    HtmlPaper.A4 to R.string.pdf_tool_html_to_pdf_size_a4,
    HtmlPaper.LETTER to R.string.pdf_tool_html_to_pdf_size_letter,
    HtmlPaper.LEGAL to R.string.pdf_tool_html_to_pdf_size_legal
)
private val ORIENTATION_CHOICES = listOf(
    false to R.string.pdf_tool_html_to_pdf_portrait,
    true to R.string.pdf_tool_html_to_pdf_landscape
)
private val MARGIN_CHOICES = listOf(
    HtmlMargins.NONE to R.string.pdf_tool_html_to_pdf_margin_none,
    HtmlMargins.SMALL to R.string.pdf_tool_html_to_pdf_margin_small,
    HtmlMargins.NORMAL to R.string.pdf_tool_html_to_pdf_margin_normal
)
private val LAYOUT_CHOICES = listOf(
    false to R.string.pdf_tool_html_to_pdf_paged,
    true to R.string.pdf_tool_html_to_pdf_one_page
)
private const val PASTE_MIN_LINES = 4
private const val PASTE_MAX_LINES = 10
private val PASTE_MIN_HEIGHT = 120.dp
