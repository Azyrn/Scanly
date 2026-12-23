@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.skeler.scanely.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FindInPage
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.skeler.scanely.R
import com.skeler.scanely.navigation.EaseOutExpo
import com.skeler.scanely.navigation.LocalScreenArrived
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Everything about a result beyond copy, save and edit, under a button pinned across from the back
 * button. The panel belongs to the screen and is composed and measured before it is asked for: a
 * DropdownMenu opens a window and composes its rows after the tap, which is the wait this avoids.
 */
@Composable
fun BoxScope.ResultMenu(export: ResultExport, actions: ResultMenuActions) {
    val scope = rememberCoroutineScope()
    val panel = remember { PanelState(scope) }
    var previewOpen by remember { mutableStateOf(false) }
    val content = export.content

    if (previewOpen && content != null) {
        FilePreviewOverlay(
            content = content,
            formats = export.formats,
            disabledFormats = export.disabledFormats,
            onExport = { export.onExport(content, it) },
            onDismiss = { previewOpen = false }
        )
    }

    FilledTonalIconButton(
        onClick = panel::open,
        shape = RoundedCornerShape(16.dp),
        colors = neutralButtonColors(),
        modifier = Modifier
            .align(Alignment.TopEnd)
            .statusBarsPadding()
            .padding(end = 16.dp, top = 8.dp)
    ) {
        Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.scr_more))
    }

    BackHandler(enabled = panel.isOpen, onBack = panel::close)
    if (panel.isOpen) {
        Box(Modifier.fillMaxSize().pointerInput(panel) { detectTapGestures(onPress = { panel.close() }) })
    }
    if (rememberAfterArrival() || panel.isOpen) {
        MenuPanel(
            panel = panel,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 60.dp, bottom = 16.dp)
        ) {
            MenuItems(actions, onPreview = { previewOpen = true }, content = content, onPicked = panel::close)
        }
    }
}

@Composable
private fun MenuItems(
    actions: ResultMenuActions,
    onPreview: () -> Unit,
    content: ExportContent?,
    onPicked: () -> Unit
) {
    val item: @Composable (ImageVector, String, () -> Unit) -> Unit = { icon, label, onClick ->
        DropdownMenuItem(
            text = { Text(label) },
            leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
            onClick = {
                onPicked()
                onClick()
            }
        )
    }
    item(Icons.Rounded.Search, stringResource(R.string.cmp_find), actions.onFind)
    actions.onFixText?.let { item(Icons.Rounded.AutoFixHigh, stringResource(R.string.cmp_fix_text), it) }
    MenuDivider()
    TextSizeMenuItem()
    MenuDivider()
    item(Icons.Outlined.FindInPage, stringResource(R.string.cmp_show_preview), onPreview)
    actions.onPrint?.let { print ->
        item(Icons.Rounded.Print, stringResource(R.string.cmp_print)) { content?.let(print) }
    }
    actions.onRescan?.let { item(Icons.Rounded.Autorenew, stringResource(R.string.scr_results_rescan), it) }
    if (actions.quick.isNotEmpty()) {
        MenuDivider()
        actions.quick.forEach { action ->
            item(action.icon, stringResource(action.label)) { actions.onQuick(action) }
        }
    }
}

@Composable
private fun MenuDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant,
        modifier = Modifier.padding(vertical = 4.dp)
    )
}

@Stable
private class PanelState(private val scope: CoroutineScope) {
    var isOpen by mutableStateOf(false)
        private set

    /** 0 closed, 1 open. Read only where the panel is placed and drawn, so its rows never recompose. */
    val progress = Animatable(0f)

    val isShown by derivedStateOf { isOpen || progress.value > 0f }

    fun open() = move(true, OPEN_MS)

    fun close() = move(false, CLOSE_MS)

    private fun move(open: Boolean, durationMs: Int) {
        isOpen = open
        scope.launch { progress.animateTo(if (open) 1f else 0f, tween(durationMs, easing = EaseOutExpo)) }
    }
}

/** Grows out of its button's corner. While closed it is measured but not placed: not drawn, touched or read out. */
@Composable
private fun MenuPanel(panel: PanelState, modifier: Modifier, items: @Composable () -> Unit) {
    val title = stringResource(R.string.scr_more)
    val corner = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else 0f
    Column(
        modifier = modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) { if (panel.isShown) placeable.place(0, 0) }
            }
            .graphicsLayer {
                val progress = panel.progress.value
                alpha = (progress * FADE_RATE).coerceAtMost(1f)
                scaleX = CLOSED_SCALE + (1f - CLOSED_SCALE) * progress
                scaleY = scaleX
                transformOrigin = TransformOrigin(corner, 0f)
                shadowElevation = PANEL_ELEVATION.toPx()
                shape = PANEL_SHAPE
                clip = true
            }
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            // Between two rows is still the panel: a press there must not reach the text or close it.
            .pointerInput(Unit) { detectTapGestures { } }
            .semantics { paneTitle = title }
            .width(IntrinsicSize.Max)
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp)
    ) { items() }
}

/** True once the screen has slid in and drawn a frame, when composing something unseen costs nobody a frame. */
@Composable
private fun rememberAfterArrival(): Boolean {
    val arrived = LocalScreenArrived.current
    var after by remember { mutableStateOf(false) }
    LaunchedEffect(arrived) {
        snapshotFlow { arrived.value }.first { it }
        withFrameNanos { }
        after = true
    }
    return after
}

private val PANEL_SHAPE = RoundedCornerShape(20.dp)
private val PANEL_ELEVATION = 6.dp
private const val CLOSED_SCALE = 0.88f
private const val FADE_RATE = 2f
private const val OPEN_MS = 240
private const val CLOSE_MS = 120
