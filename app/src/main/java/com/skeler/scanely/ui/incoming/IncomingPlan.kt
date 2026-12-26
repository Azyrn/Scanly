package com.skeler.scanely.ui.incoming

import com.skeler.scanely.core.pdftools.MIME_DOCX
import com.skeler.scanely.core.pdftools.MIME_MARKDOWN
import com.skeler.scanely.core.pdftools.MIME_PDF
import com.skeler.scanely.core.pdftools.MIME_PPTX
import com.skeler.scanely.core.pdftools.MIME_TEXT
import com.skeler.scanely.core.pdftools.MIME_XLSX
import com.skeler.scanely.core.pdftools.PdfTool
import com.skeler.scanely.core.pdftools.ToolInput

/** The kinds of file Scanly takes from another app. */
internal enum class IncomingKind { PDF, IMAGE, WORD, POWERPOINT, EXCEL, TEXT }

/** Something the sheet offers to do with the files. */
internal sealed interface IncomingChoice {
    data class Tool(val tool: PdfTool) : IncomingChoice

    /** On-device text recognition, which is a scan of its own rather than one of the PDF tools. */
    data object ReadText : IncomingChoice
}

/** What to do with a set of incoming files. */
internal sealed interface IncomingPlan {
    /** Only one tool takes these files, so there is nothing to ask. */
    data class Run(val tool: PdfTool) : IncomingPlan

    /** [first] is what people mostly want; [more] is every other tool that takes these files. */
    data class Choose(
        val kind: IncomingKind,
        val first: List<IncomingChoice>,
        val more: List<IncomingChoice>
    ) : IncomingPlan

    /** Not files Scanly works with, or several kinds that no single tool takes together. */
    data object Unsupported : IncomingPlan
}

/**
 * What a file is, from what its provider says, then its name, then what the sender said of the whole
 * batch. Providers answer application/octet-stream for files they do not know, so a vague answer does not
 * end the search.
 */
internal fun incomingKind(providerType: String?, name: String?, sentType: String?): IncomingKind? =
    kindOfType(providerType)
        ?: kindOfExtension(name?.substringAfterLast('.', "").orEmpty())
        ?: kindOfType(sentType)

/** As the manifest lists them; the second is older than the registered name. */
private val TEXT_TYPES = setOf(MIME_MARKDOWN, "text/x-markdown", MIME_TEXT)

private fun kindOfType(mimeType: String?): IncomingKind? {
    val type = mimeType?.substringBefore(';')?.trim()?.lowercase()
    return when {
        type == null -> null
        type == MIME_PDF -> IncomingKind.PDF
        type == MIME_DOCX -> IncomingKind.WORD
        type == MIME_PPTX -> IncomingKind.POWERPOINT
        type == MIME_XLSX -> IncomingKind.EXCEL
        type in TEXT_TYPES -> IncomingKind.TEXT
        type.startsWith("image/") -> IncomingKind.IMAGE
        else -> null
    }
}

private fun kindOfExtension(extension: String): IncomingKind? = when (extension.lowercase()) {
    "pdf" -> IncomingKind.PDF
    "docx" -> IncomingKind.WORD
    "pptx" -> IncomingKind.POWERPOINT
    "xlsx" -> IncomingKind.EXCEL
    "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif" -> IncomingKind.IMAGE
    "md", "markdown", "txt" -> IncomingKind.TEXT
    else -> null
}

/** [tools] maps every tool that can be offered to what it picks; the editor's tools pick one PDF. */
internal fun planFor(kinds: List<IncomingKind?>, tools: Map<PdfTool, ToolInput>): IncomingPlan {
    val kind = kinds.distinct().singleOrNull() ?: return IncomingPlan.Unsupported
    val several = kinds.size > 1
    val fitting = tools.filterValues { it.takes(kind) && (it.multiple || !several) }.keys
    val choices = buildList {
        fitting.forEach { add(IncomingChoice.Tool(it)) }
        if (kind == IncomingKind.IMAGE) add(IncomingChoice.ReadText)
    }
    val only = choices.singleOrNull()
    if (only is IncomingChoice.Tool) return IncomingPlan.Run(only.tool)
    if (choices.isEmpty()) return IncomingPlan.Unsupported

    val first = wantedFirst(kind).filter { it in choices }
    return IncomingPlan.Choose(kind, first, choices - first.toSet())
}

private fun wantedFirst(kind: IncomingKind): List<IncomingChoice> = when (kind) {
    IncomingKind.PDF -> listOf(PdfTool.EDIT, PdfTool.SIGN, PdfTool.COMPRESS, PdfTool.PDF_TO_WORD)
        .map { IncomingChoice.Tool(it) }
    IncomingKind.IMAGE -> listOf(
        IncomingChoice.Tool(PdfTool.IMAGE_TO_PDF),
        IncomingChoice.ReadText,
        IncomingChoice.Tool(PdfTool.COMPRESS_IMAGE)
    )
    IncomingKind.WORD, IncomingKind.POWERPOINT, IncomingKind.EXCEL, IncomingKind.TEXT -> emptyList()
}

private fun ToolInput.takes(kind: IncomingKind): Boolean = when (kind) {
    IncomingKind.PDF -> isPdf
    IncomingKind.IMAGE -> this == ToolInput.IMAGES
    IncomingKind.WORD -> this == ToolInput.WORD
    IncomingKind.POWERPOINT -> this == ToolInput.POWERPOINT
    IncomingKind.EXCEL -> this == ToolInput.EXCEL
    IncomingKind.TEXT -> this == ToolInput.TEXT
}
