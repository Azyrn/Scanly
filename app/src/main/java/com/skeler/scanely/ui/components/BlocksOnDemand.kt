package com.skeler.scanely.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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

// One-line blocks at the smallest text size still fill a screen in the first step.
private const val BLOCKS_PER_STEP = 32

// A search waits for every block above its match, so it takes them in bigger steps than a reader does.
private const val REVEAL_STEP = 96
private const val SCREENS_AHEAD = 2
private const val LINES_PER_BLOCK = 40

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
    var shown by remember(blocks.size) { mutableIntStateOf(BLOCKS_PER_STEP) }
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
    for (first in 0 until minOf(shown, blocks.size) step BLOCKS_PER_STEP) {
        Column(Modifier.graphicsLayer(), verticalArrangement = Arrangement.spacedBy(spacing)) {
            for (index in first until minOf(first + BLOCKS_PER_STEP, blocks.size)) block(index, blocks[index])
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
