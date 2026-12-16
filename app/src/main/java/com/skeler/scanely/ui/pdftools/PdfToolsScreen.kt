/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
@file:OptIn(ExperimentalMaterial3Api::class)

package com.skeler.scanely.ui.pdftools

import android.content.res.Resources
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.skeler.scanely.R
import com.skeler.scanely.core.common.LocalDarkMode
import com.skeler.scanely.core.pdftools.PdfTool
import com.skeler.scanely.navigation.Destination
import com.skeler.scanely.navigation.LocalNavigator
import com.skeler.scanely.ui.components.PaywallSheet
import com.skeler.scanely.ui.components.pressScale
import com.skeler.scanely.ui.pdfeditor.EditorTool
import com.skeler.scanely.ui.pdfeditor.rememberPdfEditorStarter
import com.skeler.scanely.ui.viewmodel.PaywallViewModel
import java.util.concurrent.ConcurrentHashMap

/**
 * The grid behind the home screen's Edit PDF card: one tile per tool, grouped by section.
 *
 * A locked tool is badged and opens the paywall instead of a file picker, because asking for a
 * file and only then saying no wastes the pick. Tools that are really modes of the editor hand
 * the file to it; everything else runs its own flow screen.
 */
@Composable
fun PdfToolsScreen() {
    val activity = LocalActivity.current as ComponentActivity
    val navigator = LocalNavigator.current
    val vm: PdfToolsViewModel = hiltViewModel()
    val isPro by vm.isPro.collectAsStateWithLifecycle()
    val startEditor = rememberPdfEditorStarter()

    val paywallViewModel: PaywallViewModel = hiltViewModel(activity)
    val paywallState by paywallViewModel.state.collectAsStateWithLifecycle()
    var showPaywall by remember { mutableStateOf(false) }

    val onTool: (PdfTool) -> Unit = { tool ->
        when {
            tool.requiresPro && !isPro -> showPaywall = true
            tool.opensEditor -> startEditor(if (tool == PdfTool.SIGN) EditorTool.SIGNATURE else null)
            else -> navigator.go(Destination.PdfTool(tool.name))
        }
    }

    // Same frame as the Results screen: the title scrolls away with the tools while the back
    // button stays pinned over them.
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        ToolGrid(
            tools = vm.tools,
            isPro = isPro,
            onTool = onTool,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        )
        FilledTonalIconButton(
            onClick = navigator::back,
            shape = BACK_SHAPE,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = BACK_INSET_START, top = BACK_INSET_TOP)
        ) {
            Icon(
                Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.pdf_tools_back)
            )
        }
    }

    if (showPaywall) {
        PaywallSheet(
            state = paywallState,
            onDismiss = {
                showPaywall = false
                paywallViewModel.consumeMessage()
            },
            onRedeem = { key -> paywallViewModel.redeem(key) },
            onRestore = { paywallViewModel.restorePurchase() },
            onConfirmEmail = { paywallViewModel.confirmEmail() },
            onRetry = { paywallViewModel.refresh() },
            reason = stringResource(R.string.pdf_tools_paywall_reason),
            isFeatureLock = true
        )
    }
}

/**
 * One labelled group per [GridSection], each a single raised container holding its tiles. The
 * tiles themselves carry no box, so the screen reads as four groups rather than 25 cards.
 */
@Composable
private fun ToolGrid(
    tools: List<PdfTool>,
    isPro: Boolean,
    onTool: (PdfTool) -> Unit,
    modifier: Modifier = Modifier
) {
    val sections = remember(tools) {
        GridSection.entries.mapNotNull { section ->
            tools.filter { it.gridSection == section }.takeIf { it.isNotEmpty() }?.let { section to it }
        }
    }

    BoxWithConstraints(modifier) {
        val columns = if (maxWidth >= WIDE_LAYOUT_MIN) COLUMNS_WIDE else COLUMNS
        LazyColumn(
            contentPadding = PaddingValues(
                start = SCREEN_PADDING,
                end = SCREEN_PADDING,
                bottom = SCREEN_PADDING +
                    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            ),
            verticalArrangement = Arrangement.spacedBy(SECTION_SPACING)
        ) {
            item(key = TITLE_KEY) {
                Text(
                    text = stringResource(R.string.pdf_tools_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = TITLE_PADDING_V)
                        .semantics { heading() }
                )
            }
            items(sections, key = { (section, _) -> section.name }) { (section, sectionTools) ->
                ToolSectionBlock(
                    title = stringResource(section.titleRes),
                    tools = sectionTools,
                    columns = columnsFor(sectionTools.size, columns),
                    isPro = isPro,
                    onTool = onTool
                )
            }
        }
    }
}

/** A group that would leave one tile alone on a phone's last row of three goes four across. */
private fun columnsFor(count: Int, columns: Int): Int =
    if (columns == COLUMNS && count % COLUMNS == 1 && count % COLUMNS_SHORT_GROUP == 0) {
        COLUMNS_SHORT_GROUP
    } else {
        columns
    }

@Composable
private fun ToolSectionBlock(
    title: String,
    tools: List<PdfTool>,
    columns: Int,
    isPro: Boolean,
    onTool: (PdfTool) -> Unit
) {
    // White on the off-white page in light; one step up from the page in dark, where the lowest
    // container would sit below it.
    val container = if (LocalDarkMode.current) {
        MaterialTheme.colorScheme.surfaceContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }

    Column(verticalArrangement = Arrangement.spacedBy(HEADER_GAP)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(start = HEADER_INSET)
                .semantics { heading() }
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .background(container)
                .padding(CONTAINER_PADDING)
        ) {
            tools.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { tool ->
                        ToolTile(
                            tool = tool,
                            locked = tool.requiresPro && !isPro,
                            container = container,
                            onClick = { onTool(tool) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    // Short last rows keep the columns of the rows above.
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * A tinted icon well over the tool's name. The whole tile is the target: it shrinks a little on press
 * like the home cards, and its ripple stays inside the tile's rounded shape. TalkBack reads the name
 * once, then Pro or Beta, as "Compress PDF, Pro, Button".
 */
@Composable
private fun ToolTile(
    tool: PdfTool,
    locked: Boolean,
    container: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val label = stringResource(tool.labelRes)
    val pro = stringResource(R.string.pdf_tools_pro_badge)
    val beta = stringResource(R.string.pdf_tools_beta_badge)
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .pressScale(interactionSource)
            .clip(TILE_SHAPE)
            .clickable(interactionSource = interactionSource, indication = ripple(), onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = listOfNotNull(label, pro.takeIf { locked }, beta.takeIf { tool.isBeta })
                    .joinToString()
            }
            .padding(horizontal = TILE_PADDING_H, vertical = TILE_PADDING_V)
    ) {
        Box {
            ToolIcon(tool, container)
            // One badge at most: a locked tool says Pro, which matters more before the tap than Beta;
            // the tool's own screen still says Beta.
            val badge = if (locked) pro else beta.takeIf { tool.isBeta }
            if (badge != null) {
                TileBadge(badge, prominent = locked, container = container, modifier = Modifier.align(Alignment.TopEnd))
            }
        }
        Spacer(Modifier.height(ICON_LABEL_GAP))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.sp,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clearAndSetSemantics { }
        )
    }
}

private val GridSection.titleRes: Int
    get() = when (this) {
        GridSection.ORGANIZE -> R.string.pdf_tools_section_organize
        GridSection.FROM_PDF -> R.string.pdf_tools_section_from_pdf
        GridSection.TO_PDF -> R.string.pdf_tools_section_to_pdf
        GridSection.EDIT -> R.string.pdf_tools_section_edit
        GridSection.IMAGE -> R.string.pdf_tools_section_image
    }

/**
 * The tool's glyph in its colour (a conversion's format, else the app's primary) on a light tint of
 * that colour, so every well has the same weight and only the hue changes.
 */
@Composable
private fun ToolIcon(tool: PdfTool, container: Color) {
    val accent = tool.format?.accent() ?: MaterialTheme.colorScheme.primary
    val well = lerp(container, accent, if (LocalDarkMode.current) WELL_TINT_DARK else WELL_TINT_LIGHT)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .padding(start = BADGE_OVERHANG, top = BADGE_OVERHANG, end = BADGE_OVERHANG)
            .size(WELL_SIZE)
            .background(well, WELL_SHAPE)
    ) {
        Icon(
            imageVector = ToolIconVectors.get(LocalResources.current, tool.iconRes),
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(GLYPH_SIZE)
        )
    }
}

/**
 * The tool icons, parsed once per process. ImageVector.vectorResource keeps its result only while the
 * screen stays composed, and painterResource's cache holds vectors weakly and is cleared when the app is
 * backgrounded, so either way most visits to this screen parsed them again inside its first frame
 * (~15 ms). The drawables reference no theme attributes, so one copy serves every theme.
 */
private object ToolIconVectors {
    private val cache = ConcurrentHashMap<Int, ImageVector>()

    fun get(resources: Resources, @DrawableRes id: Int): ImageVector =
        cache.getOrPut(id) { ImageVector.vectorResource(theme = null, res = resources, resId = id) }
}

/**
 * Pro or Beta on the icon well's corner. A ring in the section's colour cuts it out of the well, as a
 * Material badge sits on its anchor. Pro sells, so it is solid primary; Beta only informs, so it is quiet.
 */
@Composable
private fun TileBadge(text: String, prominent: Boolean, container: Color, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Medium,
        color = if (prominent) scheme.onPrimary else scheme.onSurfaceVariant,
        modifier = modifier
            .clearAndSetSemantics { }
            .border(BADGE_RING, container, CircleShape)
            .padding(BADGE_RING)
            .background(if (prominent) scheme.primary else scheme.surfaceContainerHighest, CircleShape)
            .padding(horizontal = BADGE_PADDING_H, vertical = BADGE_PADDING_V)
    )
}

/** Quieter than the Pro badge: it informs, it doesn't sell. Shared with the tool screen's title. */
@Composable
internal fun BetaBadge(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.pdf_tools_beta_badge),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = modifier
            .background(MaterialTheme.colorScheme.tertiaryContainer, CircleShape)
            .padding(horizontal = BADGE_PADDING_H, vertical = BADGE_PADDING_V)
    )
}

/** The line under a Beta conversion's options and result. */
@Composable
internal fun BetaNote(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.pdf_tools_beta_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = modifier
    )
}

private const val COLUMNS = 3
private const val TITLE_KEY = "title"
private val BACK_SHAPE = RoundedCornerShape(16.dp)
private val BACK_INSET_START = 12.dp
private val BACK_INSET_TOP = 8.dp
private val TITLE_PADDING_V = 14.dp
private const val COLUMNS_WIDE = 6
private const val COLUMNS_SHORT_GROUP = 4
private val WIDE_LAYOUT_MIN = 600.dp
private val SCREEN_PADDING = 16.dp
private val SECTION_SPACING = 24.dp
private val HEADER_GAP = 10.dp
private val HEADER_INSET = 4.dp
private val CONTAINER_PADDING = 6.dp
private val TILE_PADDING_H = 4.dp
private val TILE_PADDING_V = 10.dp
private val ICON_LABEL_GAP = 6.dp
private val TILE_SHAPE = RoundedCornerShape(20.dp)
private val WELL_SIZE = 56.dp
private val WELL_SHAPE = RoundedCornerShape(18.dp)
private val GLYPH_SIZE = 26.dp
private const val WELL_TINT_LIGHT = 0.12f
private const val WELL_TINT_DARK = 0.2f

/** Room at the well's top-end corner for the badge to hang over it without being clipped. */
private val BADGE_OVERHANG = 8.dp
private val BADGE_RING = 2.dp
private val BADGE_PADDING_H = 6.dp
private val BADGE_PADDING_V = 1.dp
