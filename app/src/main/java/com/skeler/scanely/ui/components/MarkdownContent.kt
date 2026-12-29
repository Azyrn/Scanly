package com.skeler.scanely.ui.components

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skeler.scanely.R
import com.skeler.scanely.core.common.LocalReadingTextScale
import com.skeler.scanely.core.text.MarkdownParser
import com.skeler.scanely.core.text.MathText
import com.skeler.scanely.core.text.MdBlock
import com.skeler.scanely.core.text.isRightToLeft
import com.skeler.scanely.core.text.unwrapped

@Composable
fun MarkdownContent(
    text: String,
    modifier: Modifier = Modifier,
    images: Map<String, String> = emptyMap()
) {
    val context = LocalContext.current
    val blocks = rememberBackgroundValue(text, emptyList()) {
        MarkdownParser.parse(text).also { prepareEquations(it, context) }
    }
    MarkdownContent(blocks, modifier, images)
}

@Composable
internal fun MarkdownContent(
    blocks: List<MdBlock>,
    modifier: Modifier = Modifier,
    images: Map<String, String> = emptyMap()
) {
    val selectionColors = TextSelectionColors(
        handleColor = MaterialTheme.colorScheme.primary,
        backgroundColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
    )

    val sections = remember(blocks) { SectionLinks(blocks) }

    CompositionLocalProvider(
        LocalTextSelectionColors provides selectionColors,
        LocalSectionLinks provides sections
    ) {
        SelectionContainer {
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(BLOCK_GAP)
            ) {
                val find = LocalTextFind.current
                val reveal = { maxOf(find?.current?.block ?: -1, sections.target) }
                BlocksOnDemand(blocks, spacing = BLOCK_GAP, reveal = reveal) { index, block ->
                    FindBlock(index) { SectionBlock(index, block, sections) { MarkdownBlock(block, images) } }
                }
            }
        }
    }
}

@Composable
private fun MarkdownBlock(
    block: MdBlock,
    images: Map<String, String>
) {
    when (block) {
        is MdBlock.Heading -> {
            val style = when (block.level) {
                1 -> MaterialTheme.typography.headlineSmall
                2 -> MaterialTheme.typography.titleLarge
                3 -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.titleSmall
            }
            FindableText(
                text = inline(block.text),
                style = style.atReadingSize().copy(textDirection = TextDirection.Content),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
            )
        }

        is MdBlock.Paragraph -> FindableText(
            text = inline(block.text),
            style = bodyStyle(),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth()
        )

        is MdBlock.Bullet -> InReadingDirection(block) {
            val marker = when (block.checked) {
                true -> "☑"
                false -> "☐"
                null -> "•"
            }
            ListItem(marker, block.text, block.indent)
        }

        is MdBlock.Numbered -> InReadingDirection(block) { ListItem(block.marker, block.text, block.indent) }

        is MdBlock.Quote -> InReadingDirection(block) {
            FindableText(
                text = inline(block.text),
                style = bodyStyle(),
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .quoteBar(MaterialTheme.colorScheme.primary, if (block.goesOn) BLOCK_GAP else 0.dp)
            )
        }

        is MdBlock.Quoted -> InReadingDirection(block) {
            val gap = if (block.goesOn) BLOCK_GAP else 0.dp
            Box(Modifier.fillMaxWidth().quoteBar(MaterialTheme.colorScheme.primary, gap)) {
                MarkdownBlock(block.block, images)
            }
        }

        is MdBlock.InItem -> InReadingDirection(block) {
            Box(Modifier.padding(start = itemIndent(block.indent) + MARKER_WIDTH)) {
                MarkdownBlock(block.block, images)
            }
        }

        is MdBlock.Code -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .horizontalScroll(rememberScrollState())
                .padding(12.dp)
        ) {
            FindableText(
                text = codeText(block.text, block.language, MaterialTheme.colorScheme.surfaceContainerHigh),
                style = bodyStyle().copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        is MdBlock.Table -> MarkdownTable(block)

        is MdBlock.Equation -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            contentAlignment = androidx.compose.ui.Alignment.Center
        ) {
            val context = LocalContext.current
            FindableText(
                text = remember(block.latex, context) { displayEquation(block.latex, context) },
                style = bodyStyle().copy(fontSize = EQUATION_SIZE * LocalReadingTextScale.current.value),
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        is MdBlock.Image -> {
            val picture = LocalPictures.current[block.url]
            if (picture != null) {
                BlockPicture(block, picture)
            } else {
                MarkdownImage(block, images[block.url] ?: images[block.alt])
            }
        }

        MdBlock.Divider -> HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant,
            modifier = Modifier.padding(vertical = 4.dp)
        )
    }
}

@Composable
private fun ListItem(marker: String, text: String, indent: Int) {
    Row(modifier = Modifier.fillMaxWidth().padding(start = itemIndent(indent))) {
        Text(
            text = marker,
            style = bodyStyle(),
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.alignByBaseline().widthIn(min = MARKER_WIDTH).padding(end = 6.dp)
        )
        FindableText(
            text = inline(text),
            style = bodyStyle(),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.alignByBaseline().weight(1f)
        )
    }
}

/** An Arabic list has its bullets, and an Arabic quote its bar, on the right, whatever language the app is in. */
@Composable
private fun InReadingDirection(block: MdBlock, content: @Composable () -> Unit) {
    val rtl = remember(block) { block.isRightToLeft() }
    CompositionLocalProvider(
        LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
        content = content
    )
}

private fun itemIndent(indent: Int) = (indent * INDENT_DP).coerceAtMost(MAX_ITEM_INDENT).dp

private const val INDENT_DP = 6
private val BLOCK_GAP = 8.dp
private const val MAX_ITEM_INDENT = 96
private val MARKER_WIDTH = 20.dp

@Composable
private fun MarkdownImage(block: MdBlock.Image, base64: String?) {
    val screenWidth = LocalWindowInfo.current.containerSize.width
    val bitmap = rememberBackgroundValue<ImageBitmap?>(base64, null) {
        base64?.let { data ->
            runCatching {
                // Mistral may return a full data URL; keep only its payload.
                val payload = data.substringAfter("base64,", data)
                val bytes = Base64.decode(payload, Base64.DEFAULT)
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                // Never below the width it is drawn at; a page-sized figure is several times wider.
                var sample = 1
                while (screenWidth > 0 && options.outWidth / (sample * 2) >= screenWidth) sample *= 2
                options.inSampleSize = sample
                options.inJustDecodeBounds = false
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
            }.getOrNull()
        }
    }

    if (bitmap != null) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Image(
                bitmap = bitmap,
                contentDescription = block.alt.ifBlank { stringResource(R.string.cmp_embedded_image) },
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            )
            if (block.alt.isNotBlank() && block.alt != block.url) {
                Text(
                    text = block.alt,
                    style = MaterialTheme.typography.labelMedium.atReadingSize(),
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, start = 2.dp)
                )
            }
        }
    } else {
        MissingPicture(block.alt, bodyStyle())
    }
}

@Composable
private fun MarkdownTable(table: MdBlock.Table) {
    val outline = MaterialTheme.colorScheme.outlineVariant
    // Columns are measured in letters, so they grow with the text size like the letters do.
    val letters = with(LocalDensity.current) { bodyStyle().fontSize.toDp() } / BODY_SIZE
    val pictures = LocalPictures.current
    val widths = remember(table, letters, pictures) {
        table.header.indices.map { column ->
            val longest = longestCell(table, column)
            val text = ((longest * 9 + 24).coerceIn(64, WIDEST_CELL) * letters).dp
            if (pictures.isEmpty()) return@map text
            val drawn = widestPicture((listOf(table.header) + table.rows).mapNotNull { it.getOrNull(column) }, pictures)
            maxOf(text, minOf(drawn + CELL_MARGINS, WIDEST_CELL.dp))
        }
    }

    val lineWidth = widths.fold(0.dp) { sum, width -> sum + width } + 1.dp * (widths.size - 1)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
    ) {
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, outline, RoundedCornerShape(12.dp))
        ) {
            TableRow(
                cells = table.header,
                table = table,
                widths = widths,
                outline = outline,
                background = MaterialTheme.colorScheme.surfaceContainerHigh,
                bold = true,
                firstLeaf = 0
            )
            val find = LocalBlockFind.current
            // The header is the first row a search counts, so the rows after it are one behind.
            BlocksOnDemand(
                table.rows,
                reveal = { find?.current?.let { it.leaf / table.header.size - 1 } ?: -1 }
            ) { index, row ->
                // In a sideways scroll there is no width to fill, and without its own the line is not drawn.
                HorizontalDivider(Modifier.width(lineWidth), thickness = 1.dp, color = outline)
                TableRow(
                    cells = row,
                    table = table,
                    widths = widths,
                    outline = outline,
                    background = if (index % 2 == 0) {
                        Color.Transparent
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    bold = false,
                    firstLeaf = (index + 1) * table.header.size
                )
            }
        }
    }
}

private val CELL_MARGINS = 20.dp

/** The size of the letters the column widths are counted in. */
private val BODY_SIZE = 14.dp

/** The most a column takes, in dp. */
private const val WIDEST_CELL = 220

/** Letters after which a column grows no wider and wraps its text. */
private const val WIDEST_COLUMN = 22

/** Letters on the longest line of [column]. All rows are measured before the first is drawn, so most only by length. */
private fun longestCell(table: MdBlock.Table, column: Int): Int {
    var longest = shownLength(table.header[column])
    for (row in table.rows) {
        val cell = row.getOrElse(column) { "" }
        if (cell.length > longest) longest = maxOf(longest, shownLength(cell))
        if (longest >= WIDEST_COLUMN) break
    }
    return longest
}

/** Without the marks: a linked name is as wide as the name, not its address. */
private fun shownLength(cell: String): Int = MarkdownParser.plain(cell).lineSequence().maxOf { it.length }

@Composable
private fun TableRow(
    cells: List<String>,
    table: MdBlock.Table,
    widths: List<Dp>,
    outline: Color,
    background: Color,
    bold: Boolean,
    firstLeaf: Int
) {
    Row(
        modifier = Modifier
            .background(background)
            .height(IntrinsicSize.Min)
    ) {
        widths.forEachIndexed { column, width ->
            if (column > 0) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(1.dp)
                        .background(outline)
                )
            }
            FindableText(
                text = inline(cells.getOrElse(column) { "" }, width - CELL_MARGINS),
                leaf = firstLeaf + column,
                style = bodyStyle().copy(textAlign = table.align(column).textAlign()),
                fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .width(width)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            )
        }
    }
}

@Composable
private fun bodyStyle() = MaterialTheme.typography.bodyLarge.copy(
    fontSize = 14.sp,
    lineHeight = 20.sp,
    letterSpacing = 0.01.sp,
    textDirection = TextDirection.Content
).atReadingSize()

@Composable
private fun inline(text: String, width: Dp = textWidth()): StyledText {
    val colors = rememberMarkdownColors()
    val context = LocalContext.current
    val widest = emsIn(width, bodyStyle())
    val em = with(LocalDensity.current) { bodyStyle().fontSize.toDp().value }
    val pictures = picturesOf(text, em)
    val style = { styledMarkdown(text, colors, DrawingWriter(context, widest, pictures)) }
    // An ordinary paragraph takes microseconds; parsed later it would first be laid out empty, then jump.
    if (text.length <= INLINE_AT_ONCE_CHARS) {
        return remember(text, colors, widest, pictures) { style() }
    }
    return rememberBackgroundValue(listOf(text, colors, widest, pictures), StyledText(AnnotatedString("")), style)
}

/** The room a line of text surely has, whatever it is quoted or listed in. */
@Composable
private fun textWidth(): Dp = with(LocalDensity.current) {
    LocalWindowInfo.current.containerSize.width.toDp() - TEXT_MARGINS
}

private val TEXT_MARGINS = 96.dp
private val EQUATION_SIZE = 17.sp

private const val INLINE_AT_ONCE_CHARS = 2_000

/** The texts [MarkdownBlock] draws for each block, in order, as [FindableText] numbers them. */
internal fun findableTexts(blocks: List<MdBlock>): List<List<String>> = blocks.map { outer ->
    val block = outer.unwrapped()
    if (block is MdBlock.Table) cellTexts(block) else listOfNotNull(blockText(block))
}

private fun cellTexts(table: MdBlock.Table): List<String> = (listOf(table.header) + table.rows).flatMap { row ->
    table.header.indices.map { MarkdownParser.plain(row.getOrElse(it) { "" }) }
}

private fun blockText(block: MdBlock): String? = when (block) {
    is MdBlock.Heading -> MarkdownParser.plain(block.text)
    is MdBlock.Paragraph -> MarkdownParser.plain(block.text)
    is MdBlock.Bullet -> MarkdownParser.plain(block.text)
    is MdBlock.Numbered -> MarkdownParser.plain(block.text)
    is MdBlock.Quote -> MarkdownParser.plain(block.text)
    is MdBlock.Code -> block.text
    is MdBlock.Equation -> MathText.prettify(block.latex).replace('\n', ' ')
    else -> null
}
