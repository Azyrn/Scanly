package com.skeler.scanely.ui.components

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import com.skeler.scanely.R
import com.skeler.scanely.core.common.UriNames
import com.skeler.scanely.core.ocr.TextBlockData
import com.skeler.scanely.core.pdf.DocumentIntents
import com.skeler.scanely.core.pdf.ScanExporter
import com.skeler.scanely.core.pdf.TextExporter
import com.skeler.scanely.core.text.FilenameSuggester
import com.skeler.scanely.core.text.MdPictures
import com.skeler.scanely.core.text.TextTables
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class TextExportFormat(val mimeType: String, val extension: String, val label: String) {
    PDF(ScanExporter.PDF_MIME_TYPE, "pdf", "PDF"),
    WORD(ScanExporter.WORD_MIME_TYPE, "docx", "Word"),
    MARKDOWN(ScanExporter.MARKDOWN_MIME_TYPE, "md", "Markdown"),
    CSV(ScanExporter.CSV_MIME_TYPE, "csv", "CSV"),
    JSON(ScanExporter.JSON_MIME_TYPE, "json", "JSON")
}

/** Shared export input, kept in sync with the preview. */
data class ExportContent(
    val text: String,
    val isMarkdown: Boolean = false,
    val blocks: List<TextBlockData> = emptyList(),
    /** Markdown source used by CSV to preserve table structure. */
    val tableSource: String? = null,
    /** The pictures the Markdown shows, as far as they are at hand. */
    val pictures: MdPictures = emptyMap()
)

val TEXT_EXPORT_FORMATS = listOf(
    TextExportFormat.PDF,
    TextExportFormat.WORD,
    TextExportFormat.MARKDOWN,
    TextExportFormat.CSV
)

val PADDLE_EXPORT_FORMATS = TEXT_EXPORT_FORMATS + TextExportFormat.JSON

fun unavailableFormats(content: ExportContent): Set<TextExportFormat> =
    if (tableRows(content).isNotEmpty()) emptySet() else setOf(TextExportFormat.CSV)

/** Detects Markdown structure conservatively when restoring historical text. */
private val MARKDOWN_HEADING = Regex("^#{1,6}\\s+\\S")

internal fun rendersAsMarkdown(content: ExportContent): Boolean =
    content.isMarkdown || content.text.lineSequence().any { line ->
        val trimmed = line.trim()
        trimmed.startsWith("```") ||
            (trimmed.length > 2 && trimmed.startsWith("|") && trimmed.endsWith("|")) ||
            MARKDOWN_HEADING.containsMatchIn(trimmed)
    }

/**
 * The rows of the last content parsed: export availability parses them (off the main thread) and a CSV
 * export of the same content then reuses them instead of parsing again. Any change to the content —
 * text, Markdown flag, blocks or table source — is a different key, so it is parsed afresh.
 */
private object LastTableRows {
    @Volatile
    var entry: Pair<ExportContent, List<List<String>>>? = null
}

internal fun tableRows(content: ExportContent): List<List<String>> {
    LastTableRows.entry?.let { (key, rows) -> if (key == content) return rows }
    return parseTableRows(content).also { LastTableRows.entry = content to it }
}

private fun parseTableRows(content: ExportContent): List<List<String>> {
    val structured = content.tableSource
        ?.takeIf { !content.isMarkdown && it.isNotBlank() }
        ?.let { TextTables.rows(it, asMarkdown = true) }
    return if (!structured.isNullOrEmpty()) {
        structured
    } else {
        TextTables.rows(content.text, rendersAsMarkdown(content))
    }
}

private class PendingExport(
    val content: ExportContent,
    val format: TextExportFormat,
    val rows: List<List<String>>,
    val suggestedName: String
)

@Composable
fun rememberTextExporter(sourceUri: Uri? = null): (ExportContent, TextExportFormat) -> Unit {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val withStorageAccess = rememberStorageAccess()
    var pending by remember { mutableStateOf<PendingExport?>(null) }
    val originalName by produceState<String?>(initialValue = null, sourceUri) {
        value = withContext(Dispatchers.IO) {
            sourceUri?.let { resolveOriginalName(context, it) }
        }
    }

    pending?.let { export ->
        ExportNameDialog(
            suggestion = export.suggestedName,
            extension = export.format.extension,
            onDismiss = { pending = null },
            onConfirm = { name ->
                pending = null
                withStorageAccess { scope.launch { write(context, export, name) } }
            }
        )
    }

    return exporter@{ content: ExportContent, format: TextExportFormat ->
        val text = content.text
        if (text.isBlank()) {
            toast(context, resources.getString(R.string.cmp_export_nothing_to_export))
            return@exporter
        }
        if (format != TextExportFormat.CSV) {
            pending = PendingExport(content, format, emptyList(), originalName ?: FilenameSuggester.suggest(text))
            return@exporter
        }
        scope.launch {
            val rows = computeForDisplay { tableRows(content) }
            if (rows.isEmpty()) {
                toast(context, resources.getString(R.string.cmp_export_no_table_data))
            } else {
                pending = PendingExport(content, format, rows, originalName ?: FilenameSuggester.suggest(text))
            }
        }
    }
}

private fun resolveOriginalName(context: Context, uri: Uri): String? {
    val displayName = UriNames.displayName(context, uri)
        ?: uri.lastPathSegment?.substringAfterLast('/')

    return displayName
        ?.takeIf { it.isNotBlank() }
        ?.let(FilenameSuggester::fromDisplayName)
}

private suspend fun write(context: Context, export: PendingExport, name: String) {
    val content = export.content
    val text = content.text
    val format = export.format
    val asMarkdown = rendersAsMarkdown(content)

    runCatching {
        when (format) {
            TextExportFormat.PDF ->
                TextExporter.exportTextPdf(context, text, asMarkdown, name, content.pictures)
            TextExportFormat.WORD ->
                TextExporter.exportTextWord(context, text, asMarkdown, name, content.pictures)
            TextExportFormat.MARKDOWN ->
                TextExporter.exportTextMarkdown(context, text, name)
            TextExportFormat.CSV ->
                TextExporter.exportTextCsv(context, export.rows, name)
            TextExportFormat.JSON ->
                TextExporter.exportTextJson(context, text, content.blocks, name, asMarkdown)
        }
    }.fold(
        onSuccess = { uri ->
            toast(context, context.getString(R.string.pdf_tool_saved))
            DocumentIntents.shareDocument(context, uri, format.mimeType)
        },
        onFailure = {
            toast(context, context.getString(R.string.cmp_export_couldnt_save, format.name))
        }
    )
}

private fun toast(context: Context, message: String) =
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

/** Play-build alias: structured OCR output offers the same formats as the offline engine. */
val STRUCTURED_EXPORT_FORMATS = PADDLE_EXPORT_FORMATS
