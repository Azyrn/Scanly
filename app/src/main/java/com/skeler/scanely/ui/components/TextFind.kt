package com.skeler.scanely.ui.components

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.skeler.scanely.core.text.FoldedText
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/** One match: characters [range] of the [leaf]th text drawn in the [block]th block of the result. */
data class FindMatch(val block: Int, val leaf: Int, val range: IntRange)

private class FindMatches(val all: List<FindMatch>) {
    private val byText = all.groupBy({ it.block to it.leaf }, { it.range })
    fun of(block: Int, leaf: Int): List<IntRange> = byText[block to leaf].orEmpty()
}

/** Search inside one result. Matches are drawn behind the text, which is never laid out again for them. */
@Stable
class TextFindState internal constructor(open: Boolean = false, query: String = "") {
    var isOpen by mutableStateOf(open)
        private set
    val query = TextFieldState(query)

    /** False when search was opened on a word already chosen, which needs no keyboard over the text. */
    internal var wantsKeyboard = true
        private set

    private var matches by mutableStateOf<FindMatches?>(null)

    /** Which match is shown, from 0. */
    var position by mutableIntStateOf(0)
        private set

    /** Null until the first search has run. */
    val count: Int? get() = matches?.all?.size

    internal val current: FindMatch? by derivedStateOf { matches?.all?.getOrNull(position) }

    fun open(phrase: String = "") {
        query.setTextAndPlaceCursorAtEnd(phrase)
        wantsKeyboard = phrase.isEmpty()
        isOpen = true
    }

    fun close() {
        isOpen = false
        matches = null
    }

    fun next() = step(1)

    fun previous() = step(-1)

    /** Past the last match comes the first again. */
    private fun step(by: Int) {
        val total = count ?: 0
        if (total > 0) position = (position + by).mod(total)
    }

    internal fun matchesIn(block: Int, leaf: Int): List<IntRange> = matches?.of(block, leaf).orEmpty()

    /** Searches [texts] (each block's texts, in the order they are drawn) as the query changes. */
    internal suspend fun search(texts: () -> List<List<String>>) {
        val folded = computeForDisplay { texts().map { block -> block.map(::FoldedText) } }
        snapshotFlow { query.text.toString() }.collectLatest { typed ->
            val found = computeForDisplay { FindMatches(findAll(folded, typed)) }
            position = 0
            matches = found
        }
    }
}

private fun findAll(blocks: List<List<FoldedText>>, typed: String): List<FindMatch> {
    val query = FoldedText(typed)
    return blocks.flatMapIndexed { block, leaves ->
        leaves.flatMapIndexed { leaf, text -> text.find(query).map { FindMatch(block, leaf, it) } }
    }
}

private val FindSaver = listSaver<TextFindState, Any>(
    save = { listOf(it.isOpen, it.query.text.toString()) },
    restore = { (open, query) -> TextFindState(open as Boolean, query as String) }
)

@Composable
fun rememberTextFindState(): TextFindState = rememberSaveable(saver = FindSaver) { TextFindState() }

/** The search running over the result being drawn, if the screen offers one. */
internal val LocalTextFind = staticCompositionLocalOf<TextFindState?> { null }

@Stable
internal class BlockFind(private val find: TextFindState, private val block: Int) {
    fun matches(leaf: Int): List<IntRange> = find.matchesIn(block, leaf)

    /** The match being shown, when it is in this block. */
    val current: FindMatch? get() = find.current?.takeIf { it.block == block }
}

internal val LocalBlockFind = staticCompositionLocalOf<BlockFind?> { null }

/** Names the block that [content] draws, so its texts can find their own matches. */
@Composable
internal fun FindBlock(index: Int, content: @Composable () -> Unit) {
    val find = LocalTextFind.current
    if (find == null) {
        content()
    } else {
        CompositionLocalProvider(LocalBlockFind provides remember(find, index) { BlockFind(find, index) }, content)
    }
}

/**
 * A result's text, with the matches of a running search marked behind it. [leaf] is its place among
 * the texts of its block, counted as the search counts them.
 */
@Composable
internal fun FindableText(
    text: StyledText,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    leaf: Int = 0,
    fontWeight: FontWeight? = null,
    fontStyle: FontStyle? = null
) {
    val fitted = fitted(text, style, color)
    FindableText(fitted.text, fitted.style, color, modifier, leaf, fontWeight, fontStyle, fitted.equations)
}

@Composable
internal fun FindableText(
    text: AnnotatedString,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    leaf: Int = 0,
    fontWeight: FontWeight? = null,
    fontStyle: FontStyle? = null,
    equations: EquationLayer? = null
) {
    val find = LocalBlockFind.current
    val found by remember(find, leaf) { derivedStateOf { find?.matches(leaf).orEmpty() } }
    val layout = remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = text,
        style = style,
        color = color,
        fontWeight = fontWeight,
        fontStyle = fontStyle,
        inlineContent = equations?.content.orEmpty(),
        onTextLayout = { layout.value = it },
        // Only a text with a match pays for marking it: a long scan is composed whole to reach its last match.
        modifier = if (found.isEmpty()) {
            modifier
        } else {
            modifier.marked(found, layout, equations) { find?.current?.takeIf { it.leaf == leaf }?.range }
        }.equations(equations, layout)
    )
}

/** Marks [found] behind the text and scrolls to the one [shown], when it is in this text. */
@Composable
private fun Modifier.marked(
    found: List<IntRange>,
    layout: State<TextLayoutResult?>,
    equations: EquationLayer?,
    shown: () -> IntRange?
): Modifier {
    val requester = remember { BringIntoViewRequester() }
    val shownRange by remember(shown) { derivedStateOf(shown) }
    val margin = with(LocalDensity.current) { SHOWN_MARGIN.toPx() }
    LaunchedEffect(shownRange) {
        val range = shownRange ?: return@LaunchedEffect
        val lines = snapshotFlow { layout.value }.filterNotNull().first { range.last < it.layoutInput.text.length }
        requester.bringIntoView(lines.boxAround(equations?.whole(range) ?: range, margin))
    }

    val surface = MaterialTheme.colorScheme.surface
    val match = MaterialTheme.colorScheme.primary.copy(alpha = MATCH_ALPHA).compositeOver(surface)
    val shownMatch = MaterialTheme.colorScheme.primary.copy(alpha = SHOWN_ALPHA).compositeOver(surface)
    return bringIntoViewRequester(requester).drawWithCache {
        val lines = layout.value
        val marks = found
            .filter { lines != null && it.last < lines.layoutInput.text.length }
            .associateWith { range ->
                val whole = equations?.whole(range) ?: range
                lines!!.getPathForRange(whole.first, whole.last + 1)
            }
        onDrawBehind {
            marks.values.forEach { drawMark(it, match) }
            shownRange?.let { marks[it] }?.let { drawMark(it, shownMatch) }
        }
    }
}

/** The round-joined outline pads the mark and softens its corners; both colours are opaque, so it does not show. */
private fun DrawScope.drawMark(path: Path, color: Color) {
    drawPath(path, color)
    drawPath(path, color, style = Stroke(width = 3.dp.toPx(), join = StrokeJoin.Round))
}

private fun TextLayoutResult.boxAround(range: IntRange, margin: Float): Rect {
    val first = getBoundingBox(range.first)
    val last = getBoundingBox(range.last)
    return Rect(
        left = minOf(first.left, last.left),
        top = minOf(first.top, last.top) - margin,
        right = maxOf(first.right, last.right),
        bottom = maxOf(first.bottom, last.bottom) + margin
    )
}

/** Kept clear above and below a match, so it is read in its context and not at the screen's edge. */
private val SHOWN_MARGIN = 72.dp
private const val MATCH_ALPHA = 0.16f
private const val SHOWN_ALPHA = 0.42f
