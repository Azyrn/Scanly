package com.skeler.scanely.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.skeler.scanely.R
import com.skeler.scanely.core.text.MarkdownParser
import com.skeler.scanely.core.text.TextFix
import com.skeler.scanely.navigation.EaseOutExpo
import com.skeler.scanely.ui.viewmodel.FixTextState

/**
 * "Fix broken text" as it runs and what it changed, above the actions: the text stays readable the
 * whole time, every change is listed, and one tap takes them all back. [onShow] gets a corrected word.
 */
@Composable
fun FixTextStrip(
    state: FixTextState,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    onShow: (String) -> Unit
) {
    // Kept while the strip leaves, so it does not empty before it is gone.
    val last = remember { arrayOf(state) }
    if (state != FixTextState.Idle) last[0] = state

    AnimatedVisibility(
        visible = state != FixTextState.Idle,
        enter = fadeIn(tween(ENTER_MS)) + expandVertically(tween(ENTER_MS, easing = EaseOutExpo)),
        exit = fadeOut(tween(EXIT_MS)) + shrinkVertically(tween(EXIT_MS, easing = EaseOutExpo))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            StripRow(last[0], onUndo, onDismiss)
            (last[0] as? FixTextState.Fixed)?.let { FixList(it.fixes, onShow) }
        }
    }
}

@Composable
private fun StripRow(state: FixTextState, onUndo: () -> Unit, onDismiss: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(start = 20.dp, end = 8.dp)
    ) {
        val colors = MaterialTheme.colorScheme
        when (state) {
            FixTextState.Running -> CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            FixTextState.NothingBroken -> StripIcon(Icons.Rounded.Check, colors.primary)
            is FixTextState.Failed -> StripIcon(Icons.Rounded.ErrorOutline, colors.error)
            else -> StripIcon(Icons.Rounded.AutoFixHigh, colors.primary)
        }
        Text(
            text = when (state) {
                FixTextState.Running -> stringResource(R.string.cmp_fix_running)
                FixTextState.NothingBroken -> stringResource(R.string.cmp_fix_none)
                is FixTextState.Failed -> state.message
                is FixTextState.Fixed ->
                    pluralStringResource(R.plurals.cmp_fix_done, state.fixes.size, state.fixes.size)
                FixTextState.Idle -> ""
            },
            style = MaterialTheme.typography.titleSmall,
            color = colors.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
        )
        if (state is FixTextState.Fixed) {
            TextButton(onClick = onUndo) { Text(stringResource(R.string.pe_undo)) }
        }
        IconButton(onClick = onDismiss) {
            val label = if (state == FixTextState.Running) R.string.chat_cancel else R.string.chat_attach_error_dismiss
            Icon(
                Icons.Rounded.Close,
                contentDescription = stringResource(label),
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun StripIcon(icon: ImageVector, tint: Color) {
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
}

@Composable
private fun FixList(fixes: List<TextFix>, onShow: (String) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(fixes) { fix ->
            val from = remember(fix) { MarkdownParser.plain(fix.from) }
            val to = remember(fix) { MarkdownParser.plain(fix.to) }
            Surface(
                onClick = { onShow(to) },
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                // Two texts and an icon rather than one string: an arrow between two Arabic words
                // inside a single text would be drawn as if the correction ran the other way.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = from,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textDecoration = TextDecoration.LineThrough,
                        maxLines = 1
                    )
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = to,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

private const val ENTER_MS = 220
private const val EXIT_MS = 140
