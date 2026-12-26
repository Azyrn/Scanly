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
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.skeler.scanely.navigation.EaseOutExpo
import com.skeler.scanely.navigation.LocalScreenArrived
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
fun rememberPanelState(): PanelState {
    val scope = rememberCoroutineScope()
    return remember { PanelState(scope) }
}

@Stable
class PanelState internal constructor(private val scope: CoroutineScope) {
    var isOpen by mutableStateOf(false)
        private set

    /** 0 closed, 1 open. Read only where the panel is placed and drawn, so its rows never recompose. */
    internal val progress = Animatable(0f)

    internal val isShown by derivedStateOf { isOpen || progress.value > 0f }

    fun open() = move(true, OPEN_MS)

    fun close() = move(false, CLOSE_MS)

    private fun move(open: Boolean, durationMs: Int) {
        isOpen = open
        scope.launch { progress.animateTo(if (open) 1f else 0f, tween(durationMs, easing = EaseOutExpo)) }
    }
}

/** Grows out of its button's [corner]. While closed it is measured but not placed: not drawn, touched or read out. */
@Composable
private fun PanelSurface(
    panel: PanelState,
    corner: TransformOrigin,
    title: String,
    modifier: Modifier,
    items: @Composable () -> Unit
) {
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
                transformOrigin = corner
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

/**
 * A result's menu, opened by the button it lies against at the [at] corner of the screen and kept
 * [clearOfButton] from that edge. The panel belongs to the screen and is composed and measured before
 * it is asked for: a DropdownMenu opens a window and composes its rows after the tap, which is the
 * wait this avoids.
 */
@Composable
internal fun BoxScope.ResultPanel(
    panel: PanelState,
    at: Alignment,
    title: String,
    clearOfButton: Dp,
    items: @Composable () -> Unit
) {
    BackHandler(enabled = panel.isOpen, onBack = panel::close)
    if (panel.isOpen) {
        Box(Modifier.fillMaxSize().pointerInput(panel) { detectTapGestures(onPress = { panel.close() }) })
    }
    if (!rememberAfterArrival() && !panel.isOpen) return
    val atTop = at == Alignment.TopEnd
    val end = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else 0f
    PanelSurface(
        panel = panel,
        corner = TransformOrigin(end, if (atTop) 0f else 1f),
        title = title,
        modifier = Modifier
            .align(at)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = if (atTop) clearOfButton else 16.dp,
                bottom = if (atTop) 16.dp else clearOfButton
            ),
        items = items
    )
}

/** [note] says why a row is off. */
@Composable
internal fun PanelItem(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    note: String? = null,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = { Text(label) },
        enabled = enabled,
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
        trailingIcon = note?.let {
            {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        onClick = onClick
    )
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
