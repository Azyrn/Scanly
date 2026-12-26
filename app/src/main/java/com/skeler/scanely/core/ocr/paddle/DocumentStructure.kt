package com.skeler.scanely.core.ocr.paddle

import com.skeler.scanely.core.text.Markdown

data class PositionedLine(val text: String, val quad: Quad, val confidence: Float)

/**
 * Assembles the layout regions, the recognized lines and any table grids into Markdown.
 *
 * This is the part of PP-StructureV3 we can run on a phone: headings, paragraphs and
 * tables. Formulas, charts and seals have no on-device model, so they degrade to the
 * plain text the OCR read out of them.
 */
object DocumentStructure {

    fun markdown(
        regions: List<LayoutRegion>,
        lines: List<PositionedLine>,
        tableOf: (LayoutRegion) -> TableStructure? = { null }
    ): String {
        // A line the layout model never covered becomes its own text region, so it is
        // placed by reading order like any other. Appending it at the end instead moved
        // a heading below the tables it introduced.
        val kept = regions.filterNot { region -> region.label in PICTURES && holdsText(region, regions, lines) }
        val all = kept + textRegions(lines.filter { line -> kept.none { it.contains(line.quad) } })

        val ordered = readingOrder(all.distinct())
        val owned = lines.groupBy { line ->
            // A picture's box often lies over the text beside it, which knows better what the line is.
            val over = ordered.filter { it.contains(line.quad) }
            over.find { it.label !in PICTURES } ?: over.first()
        }
        return ordered.mapNotNull { region ->
            val own = owned[region].orEmpty()
            if (region.label == LayoutLabel.HEADER && isTitle(
                    own,
                    lines
                )
            ) {
                paragraph(own)
            } else {
                render(region, own, tableOf)
            }
        }
            .filter { it.isNotBlank() }
            .joinToString("\n\n").trimEnd() + "\n"
    }

    /** A running head stands apart from the page; what is right on top of its text is the title of it. */
    private fun isTitle(header: List<PositionedLine>, lines: List<PositionedLine>): Boolean {
        val last = header.maxByOrNull { it.quad.maxY }?.quad ?: return false
        val below = lines.map { it.quad }.filter { it.minY >= last.maxY && it.minX < last.maxX && it.maxX > last.minX }
        val gap = (below.minOfOrNull { it.minY } ?: return false) - last.maxY
        return gap < TITLE_GAP * (last.maxY - last.minY) && header.any { line -> line.text.any(Char::isLetter) }
    }

    /**
     * True for a "picture" that is really a page: a photo of a screen, or a screenshot, whose box
     * goes around other regions. Its remaining lines are placed among those regions one by one.
     */
    private fun holdsText(picture: LayoutRegion, regions: List<LayoutRegion>, lines: List<PositionedLine>): Boolean =
        regions.any { region ->
            region.label !in PICTURES && lines.any { picture.contains(it.quad) && region.contains(it.quad) }
        }

    /** Uncovered lines, banded into regions so neighbouring lines stay one paragraph. */
    private fun textRegions(loose: List<PositionedLine>): List<LayoutRegion> =
        groupRows(loose).map { band ->
            LayoutRegion(
                label = LayoutLabel.TEXT,
                score = 0f,
                left = band.minOf { it.quad.minX },
                top = band.minOf { it.quad.minY },
                right = band.maxOf { it.quad.maxX },
                bottom = band.maxOf { it.quad.maxY }
            )
        }

    private fun render(
        region: LayoutRegion,
        lines: List<PositionedLine>,
        tableOf: (LayoutRegion) -> TableStructure?
    ): String? = when (region.label) {
        LayoutLabel.HEADER, LayoutLabel.FOOTER, LayoutLabel.ASIDE_TEXT,
        LayoutLabel.NUMBER, LayoutLabel.FORMULA_NUMBER, LayoutLabel.SEAL -> furniture(lines)

        // The label says what the box looks like, not that nothing in it was read: a photo of a
        // screen is one IMAGE, and leaving its lines out emptied the whole Markdown view.
        LayoutLabel.IMAGE, LayoutLabel.HEADER_IMAGE, LayoutLabel.FOOTER_IMAGE -> picture(lines)

        // No on-device chart model: degrade to whatever text the OCR read out of it.
        LayoutLabel.CHART -> chart(lines)

        LayoutLabel.DOC_TITLE -> heading(1, lines)
        LayoutLabel.PARAGRAPH_TITLE -> heading(2, lines)

        LayoutLabel.FIGURE_TITLE, LayoutLabel.TABLE_TITLE, LayoutLabel.CHART_TITLE -> caption(lines)

        LayoutLabel.TABLE -> table(region, lines, tableOf)

        else -> paragraph(lines)
    }

    /**
     * A running head, page number or stamp is noise, and PP-StructureV3 leaves it out of the
     * document body. But the layout model also labels the first heading on a page a HEADER,
     * and dropping that loses text the user scanned. Real furniture is a short label, so only
     * short text is suppressed — anything longer is content and is kept.
     */
    private fun furniture(lines: List<PositionedLine>): String? {
        val text = lines.joinToString(" ") { it.text.trim() }.trim()
        return if (text.length <= FURNITURE_MAX_CHARS) null else paragraph(lines)
    }

    /** SLANet's grid when it read one, else a grid from the line boxes, else plain text. */
    private fun table(
        region: LayoutRegion,
        lines: List<PositionedLine>,
        tableOf: (LayoutRegion) -> TableStructure?
    ): String? = tableOf(region)
        ?.let { table -> StructureTables.fromCells(table, lines) }
        ?: StructureTables.fromGeometry(lines)
        ?: paragraph(lines)

    /**
     * Recursive XY-cut: split on full-width horizontal gaps first (headers, footers,
     * stacked sections), then on vertical gaps (columns, read left-to-right), and
     * recurse inside each part. A column therefore stays contiguous even when it is
     * made of several stacked regions, which greedy row-banding got wrong.
     *
     * The slack absorbs the few px layout boxes routinely overlap a neighbour by,
     * so a centred title never sorts after the indented text below it. When neither
     * axis has a gap the boxes genuinely interleave and top-then-left is all that's left.
     */
    private fun readingOrder(regions: List<LayoutRegion>): List<LayoutRegion> {
        if (regions.size <= 1) return regions

        val bands = splitByGaps(regions, { it.top }, { it.bottom })
        if (bands.size > 1) return bands.flatMap { readingOrder(it) }

        val columns = splitByGaps(regions, { it.left }, { it.right })
        if (columns.size > 1) return columns.flatMap { readingOrder(it) }

        return regions.sortedWith(compareBy({ it.top }, { it.left }))
    }

    /** Groups regions between gaps along one axis; a gap must clear [OVERLAP_SLACK]. */
    private fun splitByGaps(
        regions: List<LayoutRegion>,
        min: (LayoutRegion) -> Float,
        max: (LayoutRegion) -> Float
    ): List<List<LayoutRegion>> {
        val sorted = regions.sortedBy(min)
        val groups = mutableListOf(mutableListOf(sorted.first()))
        var reach = max(sorted.first())

        for (region in sorted.drop(1)) {
            if (min(region) >= reach - OVERLAP_SLACK) groups.add(mutableListOf())
            groups.last().add(region)
            reach = maxOf(reach, max(region))
        }
        return groups
    }

    private val PICTURES = setOf(LayoutLabel.IMAGE, LayoutLabel.HEADER_IMAGE, LayoutLabel.FOOTER_IMAGE)
    private const val OVERLAP_SLACK = 8f
    private const val FURNITURE_MAX_CHARS = 24

    /** In heights of the header's own line: measured titles stand 0.7 to 0.95 above the text, running heads 1.55 up. */
    private const val TITLE_GAP = 1.25f
}

private fun caption(lines: List<PositionedLine>): String? =
    lines.joinToString(" ") { it.text.trim() }
        .takeIf { it.isNotBlank() }
        ?.let { "*${Markdown.escape(it)}*" }

private fun picture(lines: List<PositionedLine>): String = paragraph(lines) ?: "*(image)*"

private fun chart(lines: List<PositionedLine>): String = paragraph(lines) ?: "*(chart)*"

private fun heading(level: Int, lines: List<PositionedLine>): String? {
    val text = lines.joinToString(" ") { it.text.trim() }.trim()
    if (text.isBlank()) return null
    return "#".repeat(level) + " " + Markdown.escape(text)
}

private fun paragraph(lines: List<PositionedLine>): String? {
    if (lines.isEmpty()) return null
    // Trailing spaces keep the OCR's own line breaks once rendered.
    return lines.joinToString("  \n") { Markdown.escape(it.text.trim()) }
        .takeIf { it.isNotBlank() }
}
