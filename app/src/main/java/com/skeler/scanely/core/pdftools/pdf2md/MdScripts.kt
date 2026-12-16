/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

import kotlin.math.abs

/**
 * Superscripts and subscripts drawn apart from their line ("m s⁻¹", "the 8ᵉ", a footnote mark):
 * Word draws them after the line, so they come out as lines of their own a little above or below
 * it. Each short, smaller line that sits on another line's span, within reach of its baseline, is
 * put back into that line at its place.
 */
internal object MdScripts {

    fun merge(lines: List<MdLine>): List<MdLine> {
        if (lines.size < 2) return lines
        val hosts = lines.toMutableList()
        val merged = HashSet<MdLine>()
        for (script in lines.filter(::isScript)) {
            val host = hosts.filter { it !== script && it !in merged && hosts(it, script) }
                .minByOrNull { abs(it.baseline - script.baseline) } ?: continue
            hosts[hosts.indexOf(host)] = insert(host, script)
            merged += script
        }
        return hosts.filter { it !in merged }
    }

    private fun isScript(line: MdLine): Boolean =
        !line.rotated && line.text.length <= MAX_CHARS && line.spans.size <= MAX_SPANS

    private fun hosts(host: MdLine, script: MdLine): Boolean =
        !host.rotated && host.rtl == script.rtl && script.sizePt <= host.sizePt * SMALLER &&
            abs(script.baseline - host.baseline) <= host.sizePt * REACH &&
            script.left >= host.left - host.sizePt && script.right <= host.right + host.sizePt * TRAIL

    /** [host] with [script]'s spans among its own by position, joined to the word before it. */
    private fun insert(host: MdLine, script: MdLine): MdLine {
        val added = script.spans.map { s ->
            MdSpan(s.text, s.bold, s.italic, s.mono, s.link, false, s.x0, s.x1, s.sizePt)
        }.toSet()
        val all = host.spans + added
        val spans = if (host.rtl) all.sortedByDescending { it.x1 } else all.sortedBy { it.x0 }
        // Words keep the spaces they had; a script keeps one only where the page leaves a gap before it.
        val fixed = spans.mapIndexed { i, s ->
            if (s !in added || i == 0) {
                s
            } else {
                val prev = spans[i - 1]
                val gap = if (host.rtl) prev.x0 - s.x1 else s.x0 - prev.x1
                MdSpan(s.text, s.bold, s.italic, s.mono, s.link, gap > host.sizePt * SPACE_GAP, s.x0, s.x1, s.sizePt)
            }
        }
        return MdLine(
            fixed, minOf(host.left, script.left), minOf(host.top, script.top), maxOf(host.right, script.right),
            maxOf(host.bottom, script.bottom), host.baseline, host.sizePt, host.rtl, false, host.mcid
        )
    }

    private const val MAX_CHARS = 4
    private const val MAX_SPANS = 2
    private const val SMALLER = 0.85f
    private const val REACH = 0.6f
    private const val TRAIL = 2f
    private const val SPACE_GAP = 0.2f
}
