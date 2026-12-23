package com.skeler.scanely.ui.components

import com.skeler.scanely.core.actions.ScanAction

/** What can be saved from a result, in which formats. */
data class ResultExport(
    val content: ExportContent?,
    val formats: List<TextExportFormat>,
    val disabledFormats: Set<TextExportFormat>,
    val onExport: (ExportContent, TextExportFormat) -> Unit
)

/** What the result menu offers; a null action is left out. */
class ResultMenuActions(
    val onFind: () -> Unit,
    val onFixText: (() -> Unit)? = null,
    val onPrint: ((ExportContent) -> Unit)? = null,
    val onRescan: (() -> Unit)? = null,
    val quick: List<ScanAction> = emptyList(),
    val onQuick: (ScanAction) -> Unit = {}
)
