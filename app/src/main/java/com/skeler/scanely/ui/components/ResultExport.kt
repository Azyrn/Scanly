package com.skeler.scanely.ui.components

/** What can be saved from a result, in which formats. */
data class ResultExport(
    val content: ExportContent?,
    val formats: List<TextExportFormat>,
    val disabledFormats: Set<TextExportFormat>,
    val onExport: (ExportContent, TextExportFormat) -> Unit
)
