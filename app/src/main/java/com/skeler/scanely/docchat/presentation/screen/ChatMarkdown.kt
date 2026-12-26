package com.skeler.scanely.docchat.presentation.screen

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.skeler.scanely.core.text.MarkdownParser
import com.skeler.scanely.core.text.MdBlock
import com.skeler.scanely.docchat.data.AiTextBody
import com.skeler.scanely.docchat.data.ChatMessage
import com.skeler.scanely.ui.components.EquationText
import com.skeler.scanely.ui.components.EquationWriter
import com.skeler.scanely.ui.components.StyledText
import com.skeler.scanely.ui.components.codeText
import com.skeler.scanely.ui.components.displayEquation
import com.skeler.scanely.ui.components.emsIn
import com.skeler.scanely.ui.components.prepareEquations
import com.skeler.scanely.ui.components.quoteBar
import com.skeler.scanely.ui.components.rememberMarkdownColors
import com.skeler.scanely.ui.components.styledMarkdown
import com.skeler.scanely.ui.components.textAlign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * An answer written in Markdown, drawn as such: the app's own parser (the one PDF and HTML export
 * use) splits it into blocks and spans, and each becomes plain Compose text. Text with no Markdown
 * in it comes out as one plain paragraph.
 */
@Composable
internal fun MarkdownText(text: String, modifier: Modifier = Modifier) {
    // Measured on the test phone (debug build): 2,000 chars take ~3 ms to parse, 10,000 ~10 ms. Only a
    // short answer is parsed here; a longer one is parsed off the main thread, holding its place with
    // invisible, line-bounded text for the frame or two that takes, so no raw Markdown flashes.
    val blocks = if (text.length <= SYNC_PARSE_CHARS) {
        remember(text) { MarkdownParser.parse(text) }
    } else {
        produceState<List<MdBlock>?>(null, text) {
            value = withContext(Dispatchers.Default) { MarkdownParser.parse(text) }
        }.value
    }
    if (blocks == null) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            maxLines = PLACEHOLDER_LINES,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier.alpha(0f)
        )
    } else {
        MarkdownBlocks(blocks, modifier)
    }
}

@Composable
internal fun MarkdownBlocks(blocks: List<MdBlock>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(BLOCK_GAP)) {
        blocks.forEach { block -> Block(block) }
    }
}

/** A reply's text with its Markdown blocks, parsed off the main thread by [rememberParsedReplies]. */
@Immutable
internal class ParsedReply(val text: String, val blocks: List<MdBlock>)

/**
 * The parsed Markdown of every text reply in [messages], by message id. Parsing runs on
 * Dispatchers.Default whenever a reply is new or its text changed; until then a reply has no entry.
 */
@Composable
internal fun rememberParsedReplies(messages: List<ChatMessage>): Map<String, ParsedReply> {
    val context = LocalContext.current
    val parsed = remember { mutableStateMapOf<String, ParsedReply>() }
    LaunchedEffect(messages) {
        val texts = messages.mapNotNull { m -> (m.body as? AiTextBody)?.let { m.id to it.text } }.toMap()
        parsed.keys.retainAll(texts.keys)
        val todo = texts.filter { (id, text) -> parsed[id]?.text != text }
        if (todo.isEmpty()) return@LaunchedEffect
        val done = withContext(Dispatchers.Default) {
            todo.mapValues { (_, text) ->
                ParsedReply(text, MarkdownParser.parse(text).also { prepareEquations(it, context) })
            }
        }
        parsed.putAll(done)
    }
    return parsed
}

@Composable
internal fun MarkdownBlock(block: MdBlock, modifier: Modifier = Modifier) {
    Box(modifier) { Block(block) }
}

@Composable
private fun Block(block: MdBlock) {
    val body = MaterialTheme.typography.bodyLarge.copy(
        color = MaterialTheme.colorScheme.onSurface,
        textDirection = TextDirection.Content
    )
    when (block) {
        is MdBlock.Heading -> EquationText(
            inline(block.text),
            style = (
                if (block.level <= 2) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall
                ).copy(fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        )
        is MdBlock.Paragraph -> EquationText(inline(block.text), style = body)
        is MdBlock.Bullet -> ListItem(
            marker = when (block.checked) {
                true -> "☑"
                false -> "☐"
                null -> "•"
            },
            text = block.text,
            level = block.indent / INDENT_SPACES,
            style = body
        )
        is MdBlock.Numbered -> ListItem(block.marker, block.text, block.indent / INDENT_SPACES, body)
        is MdBlock.Quote -> Quote(block.text, body)
        is MdBlock.Code -> CodeBlock(block)
        is MdBlock.Table -> TableBlock(block, body)
        is MdBlock.Equation -> EquationBlock(block.latex, body)
        is MdBlock.Image -> Text(block.label, style = body.copy(fontStyle = FontStyle.Italic))
        MdBlock.Divider -> HorizontalDivider(Modifier.padding(vertical = 4.dp))
        is MdBlock.Quoted -> Box(
            Modifier.quoteBar(MaterialTheme.colorScheme.outlineVariant, if (block.goesOn) BLOCK_GAP else 0.dp)
        ) { Block(block.block) }
        is MdBlock.InItem -> Box(
            Modifier.padding(start = LIST_INDENT * (block.indent / INDENT_SPACES).coerceIn(0, MAX_LEVEL) + MARKER_WIDTH)
        ) { Block(block.block) }
    }
}

@Composable
private fun ListItem(marker: String, text: String, level: Int, style: TextStyle) {
    Row(Modifier.padding(start = LIST_INDENT * level.coerceIn(0, MAX_LEVEL))) {
        Text(
            marker,
            style = style,
            modifier = Modifier.alignByBaseline().widthIn(min = MARKER_WIDTH).padding(end = 6.dp)
        )
        EquationText(inline(text), style = style, modifier = Modifier.alignByBaseline())
    }
}

@Composable
private fun Quote(text: String, style: TextStyle) {
    Row(Modifier.height(IntrinsicSize.Min)) {
        Surface(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.width(3.dp).fillMaxHeight()) {}
        EquationText(
            inline(text),
            style = style.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.padding(start = 10.dp)
        )
    }
}

@Composable
private fun CodeBlock(code: MdBlock.Code) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(Modifier.horizontalScroll(rememberScrollState()).padding(12.dp)) {
            Text(
                codeText(code.text.trimEnd(), code.language, MaterialTheme.colorScheme.surfaceContainerHigh),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                softWrap = false
            )
        }
    }
}

/** In the middle; one wider than the chat scrolls sideways. */
@Composable
private fun EquationBlock(latex: String, style: TextStyle) {
    val context = LocalContext.current
    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Alignment.Center) {
        EquationText(remember(latex, context) { displayEquation(latex, context) }, style)
    }
}

/** Columns as wide as their cells (within limits); a wide table scrolls sideways, the chat does not. */
@Composable
private fun TableBlock(table: MdBlock.Table, style: TextStyle) {
    val cell = style.merge(MaterialTheme.typography.bodyMedium)
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
            TableRow(table, table.header, cell.copy(fontWeight = FontWeight.SemiBold))
            HorizontalDivider()
            table.rows.forEach { row -> TableRow(table, row, cell) }
        }
    }
}

@Composable
private fun TableRow(table: MdBlock.Table, cells: List<String>, style: TextStyle) {
    Row {
        cells.forEachIndexed { column, text ->
            EquationText(
                inline(text, CELL_WIDTH - CELL_MARGINS),
                style = style.copy(textAlign = table.align(column).textAlign()),
                modifier = Modifier.width(CELL_WIDTH).padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }
}

/** One line's bold, italic, struck, underlined, code and linked parts. */
@Composable
private fun inline(source: String, width: Dp = NARROWEST_TEXT): StyledText {
    val colors = rememberMarkdownColors()
    val context = LocalContext.current
    val widest = emsIn(width, MaterialTheme.typography.bodyLarge)
    return remember(source, colors, widest) { styledMarkdown(source, colors, EquationWriter(context, widest)) }
}

private const val INDENT_SPACES = 2
private const val SYNC_PARSE_CHARS = 500
private const val PLACEHOLDER_LINES = 12
internal val BLOCK_GAP = 8.dp
private const val MAX_LEVEL = 3
private val LIST_INDENT = 16.dp
private val MARKER_WIDTH = 18.dp
private val CELL_WIDTH = 120.dp
private val CELL_MARGINS = 20.dp

/** What a line of text surely has on the narrowest phone, whatever it is quoted or listed in. */
private val NARROWEST_TEXT = 220.dp
