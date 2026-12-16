/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.html2pdf

import java.io.File
import java.util.Locale

enum class HtmlInputKind { HTML, ZIP, MHTML, PASTED }

/** A document ready to load: where its files are served from, and what kind of input it was. */
data class PreparedHtml(val site: HtmlSite, val kind: HtmlInputKind)

/**
 * Turns what the user gave — a page, a zip of a page and its files, an MHTML archive, or pasted
 * markup — into an [HtmlSite] inside [workDir], which the caller owns and deletes. The kind is
 * read from the bytes, not trusted from the name: a provider may call a zip "page.html".
 */
object HtmlInputs {
    fun prepare(
        file: File?,
        displayName: String,
        pasted: String?,
        workDir: File,
        limits: ArchiveLimits = ArchiveLimits(),
        onStep: () -> Unit = {}
    ): PreparedHtml {
        val siteDir = File(workDir, "site").apply { mkdirs() }
        if (pasted != null) {
            File(siteDir, PASTED_NAME).writeText(pasted, Charsets.UTF_8)
            return PreparedHtml(DirectorySite(siteDir, PASTED_NAME), HtmlInputKind.PASTED)
        }
        requireNotNull(file) { "no input" }
        return when (kindOf(displayName, file)) {
            HtmlInputKind.ZIP -> {
                val paths = SafeUnzip.extract(file, siteDir, limits, onStep)
                val entry = SafeUnzip.chooseEntry(paths) ?: throw HtmlInputException("no page in the zip")
                PreparedHtml(DirectorySite(siteDir, entry), HtmlInputKind.ZIP)
            }
            HtmlInputKind.MHTML -> {
                val archive = MhtmlReader.read(file, File(workDir, "parts"), limits, onStep)
                if (archive.mainPart() == null) throw HtmlInputException("no page in the archive")
                PreparedHtml(MhtmlSite(archive), HtmlInputKind.MHTML)
            }
            else -> {
                val name = pageName(displayName)
                file.copyTo(File(siteDir, name), overwrite = true)
                PreparedHtml(DirectorySite(siteDir, name), HtmlInputKind.HTML)
            }
        }
    }

    fun kindOf(displayName: String, file: File): HtmlInputKind {
        val head = file.inputStream().use { input ->
            val buffer = ByteArray(SNIFF_BYTES)
            val read = input.read(buffer).coerceAtLeast(0)
            buffer.copyOf(read)
        }
        if (head.size >= ZIP_MAGIC.size && ZIP_MAGIC.indices.all { head[it] == ZIP_MAGIC[it] }) return HtmlInputKind.ZIP
        val text = String(head, Charsets.ISO_8859_1).lowercase(Locale.ROOT)
        val extension = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val looksMime = MIME_HEADER.containsMatchIn(text) && "multipart/related" in text
        val mhtml = looksMime || (extension in MHTML_EXTENSIONS && "multipart/" in text)
        return if (mhtml) HtmlInputKind.MHTML else HtmlInputKind.HTML
    }

    /** A served name for a single picked page: the user's name, kept a page name so it is parsed as HTML. */
    internal fun pageName(displayName: String): String {
        val base = displayName.substringAfterLast('/').replace(Regex("[\\\\:*?\"<>|\\u0000-\\u001f%#]"), "_")
            .ifBlank { "page.html" }
        val extension = base.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return if (extension in PAGE_EXTENSIONS) base else "$base.html"
    }

    private const val PASTED_NAME = "pasted.html"
    private const val SNIFF_BYTES = 4096
    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val MIME_HEADER = Regex("(^|\\n)mime-version\\s*:")
    private val MHTML_EXTENSIONS = setOf("mht", "mhtml")
    private val PAGE_EXTENSIONS = setOf("html", "htm", "xhtml", "xht", "shtml")
}
