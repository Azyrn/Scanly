package com.skeler.scanely.ui.components

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.skeler.scanely.core.text.MdBlock
import com.skeler.scanely.core.text.sectionNames
import com.skeler.scanely.core.text.unwrapped

/** The headings of the document on the screen, by the names GitHub gives them: `[Install](#install)` goes to one. */
@Stable
internal class SectionLinks(blocks: List<MdBlock>) {
    // Most documents have no such link, so the names are only made for the first one drawn.
    private val names by lazy { sectionNames(blocks) }

    /** The block to show, or -1. */
    var target by mutableIntStateOf(-1)
        private set

    fun leadsSomewhere(link: String): Boolean = link.startsWith("#") && blockOf(link) != null

    fun open(link: String) {
        target = blockOf(link) ?: return
    }

    /** The reader is there; the same link must work a second time. */
    fun arrived() {
        target = -1
    }

    private fun blockOf(link: String): Int? = names[Uri.decode(link.drop(1)).lowercase()]
}

internal val LocalSectionLinks = staticCompositionLocalOf<SectionLinks?> { null }

/** Draws a block; a heading scrolls to the top of the screen when a link asked for it. */
@Composable
internal fun SectionBlock(index: Int, block: MdBlock, sections: SectionLinks, content: @Composable () -> Unit) {
    if (block.unwrapped() !is MdBlock.Heading) {
        content()
        return
    }
    val requester = remember { BringIntoViewRequester() }
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val margin = with(LocalDensity.current) { SECTION_MARGIN.toPx() }
    val window = LocalWindowInfo.current.containerSize.height
    if (sections.target == index) {
        LaunchedEffect(sections) {
            // A box as tall as the screen comes to rest with its top at the top; from below, a small one does.
            val below = place[0]?.takeIf { it.isAttached }?.let { it.positionInWindow().y > margin } ?: true
            requester.bringIntoView(Rect(0f, -margin, 1f, if (below) window.toFloat() else 1f))
            sections.arrived()
        }
    }
    Box(Modifier.bringIntoViewRequester(requester).onPlaced { place[0] = it }) { content() }
}

/** Below the buttons that float over the top of a result. */
private val SECTION_MARGIN = 72.dp
