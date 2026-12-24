/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.organize

import com.skeler.scanely.core.pdftools.ToolWorkspace

private const val TAG = "OrganizeJobs"

internal const val PDF_EXTENSION = ".pdf"

/** Space for an output and qpdf's own temporaries, which can briefly outgrow the output. */
internal const val SPACE_FACTOR = 1.2

/** The display name without its extension, sanitised before any suffix goes on so ".pdf" survives the cap. */
internal fun baseName(displayName: String): String =
    ToolWorkspace.safeFileName(displayName.substringBeforeLast('.').ifBlank { displayName })

/** "01", "02" … wide enough for [count], so the parts sort in order in any file manager. */
internal fun partNumber(index: Int, count: Int): String =
    (index + 1).toString().padStart(maxOf(MIN_PART_DIGITS, count.toString().length), '0')

private const val MIN_PART_DIGITS = 2
