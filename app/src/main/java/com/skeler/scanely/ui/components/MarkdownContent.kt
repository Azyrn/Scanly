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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skeler.scanely.R
import com.skeler.scanely.core.text.MarkdownParser
import com.skeler.scanely.core.text.MathText
import com.skeler.scanely.core.text.MdBlock

@Composable
fun MarkdownContent(
    text: String,
    modifier: Modifier = Modifier,
    images: Map<String, String> = emptyMap()
) {
    MarkdownContent(rememberBackgroundValue(text, emptyList()) { MarkdownParser.parse(text) }, modifier, images)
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

    CompositionLocalProvider(LocalTextSelectionColors provides selectionColors) {
        SelectionContainer {
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val find = LocalTextFind.current
                BlocksOnDemand(blocks, spacing = 8.dp, reveal = { find?.current?.block ?: -1 }) { index, block ->
                    FindBlock(index) { MarkdownBlock(block, images) }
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
                style = style.copy(textDirection = TextDirection.Content),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 6.dp)
            )
        }

        is MdBlock.Paragraph -> FindableText(
            text = inline(block.lines.joinToString("\n")),
            style = bodyStyle(),
            color = MaterialTheme.colorScheme.onSurface
        )

        is MdBlock.Bullet -> Row(
            modifier = Modifier.padding(start = (block.indent * 6).dp),
            verticalAlignment = androidx.compose.ui.Alignment.Top
        ) {
            val marker = when (block.checked) {
                true -> "☑"
                false -> "☐"
                null -> "•"
            }
            Text(
                text = marker,
                style = bodyStyle(),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.width(20.dp)
            )
            FindableText(
                text = inline(block.text),
                style = bodyStyle(),
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        is MdBlock.Numbered -> Row(
            modifier = Modifier.padding(start = (block.indent * 6).dp),
            verticalAlignment = androidx.compose.ui.Alignment.Top
        ) {
            Text(
                text = block.marker,
                style = bodyStyle(),
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.width(26.dp)
            )
            FindableText(
                text = inline(block.text),
                style = bodyStyle(),
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        is MdBlock.Quote -> Row(modifier = Modifier.height(IntrinsicSize.Min)) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.primary)
            )
            Spacer(modifier = Modifier.size(10.dp))
            FindableText(
                text = inline(block.lines.joinToString("\n")),
                style = bodyStyle(),
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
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
                text = remember(block) { AnnotatedString(block.text) },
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
            val pretty = remember(block.latex) { AnnotatedString(MathText.prettify(block.latex)) }
            FindableText(
                text = pretty,
                style = bodyStyle().copy(
                    fontFamily = FontFamily.Serif,
                    fontSize = 15.sp,
                    lineHeight = 22.sp
                ),
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        is MdBlock.Image -> MarkdownImage(block, images[block.url] ?: images[block.alt])

        MdBlock.Divider -> HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant,
            modifier = Modifier.padding(vertical = 4.dp)
        )
    }
}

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
                    style = MaterialTheme.typography.labelMedium,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, start = 2.dp)
                )
            }
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.size(10.dp))
            Text(
                text = block.alt.ifBlank { stringResource(R.string.cmp_embedded_image) },
                style = bodyStyle(),
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MarkdownTable(table: MdBlock.Table) {
    val outline = MaterialTheme.colorScheme.outlineVariant
    val widths = remember(table) {
        table.header.indices.map { column ->
            val longest = (listOf(table.header) + table.rows)
                .maxOf { row -> row.getOrElse(column) { "" }.length }
            (longest * 9 + 24).coerceIn(64, 220).dp
        }
    }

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
                HorizontalDivider(thickness = 1.dp, color = outline)
                TableRow(
                    cells = row,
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

@Composable
private fun TableRow(
    cells: List<String>,
    widths: List<androidx.compose.ui.unit.Dp>,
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
                text = inline(cells.getOrElse(column) { "" }),
                leaf = firstLeaf + column,
                style = bodyStyle(),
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
)

@Composable
private fun inline(text: String): AnnotatedString {
    val codeBackground = MaterialTheme.colorScheme.surfaceContainerHigh
    val linkColor = MaterialTheme.colorScheme.primary
    // An ordinary paragraph takes microseconds; parsed later it would first be laid out empty, then jump.
    if (text.length <= INLINE_AT_ONCE_CHARS) {
        return remember(text, codeBackground, linkColor) { styled(text, codeBackground, linkColor) }
    }
    return rememberBackgroundValue(Triple(text, codeBackground, linkColor), AnnotatedString("")) {
        styled(text, codeBackground, linkColor)
    }
}

private const val INLINE_AT_ONCE_CHARS = 2_000

private fun styled(text: String, codeBackground: Color, linkColor: Color): AnnotatedString = buildAnnotatedString {
    MarkdownParser.parseInline(text).forEach { span ->
        val decorations = listOfNotNull(
            TextDecoration.Underline.takeIf { span.underline || span.link != null },
            TextDecoration.LineThrough.takeIf { span.strike }
        )
        withStyle(
            SpanStyle(
                fontWeight = if (span.bold) FontWeight.Bold else null,
                fontStyle = if (span.italic) FontStyle.Italic else null,
                fontFamily = if (span.code) FontFamily.Monospace else null,
                background = if (span.code) codeBackground else Color.Unspecified,
                color = if (span.link != null) linkColor else Color.Unspecified,
                textDecoration = decorations.takeIf { it.isNotEmpty() }
                    ?.let { TextDecoration.combine(it) }
            )
        ) {
            append(span.text)
        }
    }
}

/** The texts [MarkdownBlock] draws for each block, in order, as [FindableText] numbers them. */
internal fun findableTexts(blocks: List<MdBlock>): List<List<String>> = blocks.map { block ->
    if (block is MdBlock.Table) cellTexts(block) else listOfNotNull(blockText(block))
}

private fun cellTexts(table: MdBlock.Table): List<String> = (listOf(table.header) + table.rows).flatMap { row ->
    table.header.indices.map { MarkdownParser.plain(row.getOrElse(it) { "" }) }
}

private fun blockText(block: MdBlock): String? = when (block) {
    is MdBlock.Heading -> MarkdownParser.plain(block.text)
    is MdBlock.Paragraph -> MarkdownParser.plain(block.lines.joinToString("\n"))
    is MdBlock.Bullet -> MarkdownParser.plain(block.text)
    is MdBlock.Numbered -> MarkdownParser.plain(block.text)
    is MdBlock.Quote -> MarkdownParser.plain(block.lines.joinToString("\n"))
    is MdBlock.Code -> block.text
    is MdBlock.Equation -> MathText.prettify(block.latex)
    else -> null
}
