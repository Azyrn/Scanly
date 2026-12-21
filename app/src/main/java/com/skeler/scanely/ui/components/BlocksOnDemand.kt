package com.skeler.scanely.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalWindowInfo

private const val BLOCKS_PER_STEP = 16
private const val SCREENS_AHEAD = 2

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
