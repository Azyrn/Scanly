package com.skeler.scanely.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle

// One-line blocks at the smallest text size still fill a screen in the first step.
private const val BLOCKS_PER_STEP = 32
private const val SCREENS_AHEAD = 2
private const val LINES_PER_BLOCK = 40

/**
 * [blocks] in a scrolling column, composed as the reader nears them: a 100-page scan laid out at once
 * froze the screen for one to two seconds. Not a LazyColumn, because the results screens scroll as one
 * column with other content, and a text selection must survive its first line leaving the screen.
 */
@Composable
internal fun <T> BlocksOnDemand(blocks: List<T>, block: @Composable (T) -> Unit) {
    var shown by remember(blocks) { mutableIntStateOf(BLOCKS_PER_STEP) }
    val windowHeight = LocalWindowInfo.current.containerSize.height
    for (index in 0 until minOf(shown, blocks.size)) block(blocks[index])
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
        BlocksOnDemand(blocks) { Text(text = it, style = style, color = color) }
    }
}
