package com.skeler.scanely.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Few enough for one frame, whatever is in them. A screen fills up in the first two or three.
private const val BLOCKS_PER_STEP = 8

// One-line blocks at the smallest text size still fill a screen.
private const val BLOCKS_IN_PLACE = 32

// A search waits for every block above its match, so it takes them in bigger steps than a reader does.
private const val REVEAL_STEP = 96
private const val SCREENS_AHEAD = 2
private const val LINES_PER_BLOCK = 40

/**
 * The place a text is read in. One that comes after another there, in a new view or after an edit, has to fill
 * the screen in its first frame, or the text would blink and the reader be thrown back to its top.
 */
internal class ReadingPlace {
    var hasText = false
}

internal val LocalReadingPlace = staticCompositionLocalOf<ReadingPlace?> { null }

/**
 * [blocks] in a scrolling column, composed as the reader nears them: a 100-page scan laid out at once
 * froze the screen for one to two seconds. Not a LazyColumn, because the results screens scroll as one
 * column with other content, and a text selection must survive its first line leaving the screen.
 *
 * [spacing] is the one the column around it has between its own children.
 * [reveal] names a block to compose up to, wherever the reader is: the one a search has to scroll to.
 */
@Composable
internal fun <T> BlocksOnDemand(
    blocks: List<T>,
    spacing: Dp = 0.dp,
    reveal: () -> Int = { -1 },
    block: @Composable (index: Int, T) -> Unit
) {
    // Kept when a correction replaces the blocks with as many others: starting over would shorten the
    // column under the reader and throw them back to its top.
    val place = LocalReadingPlace.current
    val first = remember(blocks.size) { if (place?.hasText == true) BLOCKS_IN_PLACE else BLOCKS_PER_STEP }
    var shown by remember(blocks.size) { mutableIntStateOf(first) }
    val windowHeight = LocalWindowInfo.current.containerSize.height
    LaunchedEffect(blocks.size, reveal) {
        snapshotFlow(reveal).collect { target ->
            // A step a frame, so a match at the end of a long scan does not freeze the screen.
            while (shown <= target && shown < blocks.size) {
                shown += REVEAL_STEP
                withFrameNanos { }
            }
        }
    }
    // Each step has a layer of its own, so a new one is drawn without drawing every earlier one again.
    for (from in 0 until minOf(shown, blocks.size) step BLOCKS_PER_STEP) {
        // What comes later has no place to fill: a table's rows come step by step there too.
        CompositionLocalProvider(LocalReadingPlace provides place.takeIf { from < first }) {
            Column(Modifier.graphicsLayer(), verticalArrangement = Arrangement.spacedBy(spacing)) {
                for (index in from until minOf(from + BLOCKS_PER_STEP, blocks.size)) block(index, blocks[index])
            }
        }
    }
    if (shown < blocks.size) {
        // Called on every scroll and layout, so each step runs until the end is far enough away again.
        Spacer(
            Modifier.fillMaxWidth().onGloballyPositioned { end ->
                if (end.positionInWindow().y < windowHeight * (1 + SCREENS_AHEAD)) shown += BLOCKS_PER_STEP
            }
        )
    }
}

internal fun lineBlocks(text: String): List<String> =
    text.lineSequence().chunked(LINES_PER_BLOCK) { it.joinToString("\n") }.toList()

/** One long [text] as [BlocksOnDemand], split only at its own line breaks so it looks the same. */
@Composable
internal fun TextOnDemand(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val blocks = rememberBackgroundValue(text, emptyList<String>()) { lineBlocks(text) }
    Column(modifier) {
        BlocksOnDemand(blocks) { _, lines -> Text(text = lines, style = style, color = color) }
    }
}
