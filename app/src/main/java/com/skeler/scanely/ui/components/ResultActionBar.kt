@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.skeler.scanely.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FindInPage
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.skeler.scanely.R
import com.skeler.scanely.core.actions.ScanAction

/**
 * Copy, save and edit, under the text instead of over it. [text] is null while the view is being
 * prepared: the bar keeps its place and its buttons do nothing for those frames.
 */
@Composable
fun ResultActionBar(
    state: ExtractedTextState,
    text: String?,
    export: ResultExport,
    onCopy: (String) -> Unit,
    onSaveEdit: ((String) -> Unit)?
) {
    ResultBarFrame {
        if (state.editing) {
            BarIconButton(Icons.Rounded.Close, stringResource(R.string.chat_cancel)) {
                state.draft = text.orEmpty()
                state.editing = false
            }
            BarPrimaryButton(Icons.Rounded.Check, stringResource(R.string.chat_save)) {
                state.editing = false
                if (state.draft != text) onSaveEdit?.invoke(state.draft)
            }
        } else {
            BarPrimaryButton(CopyIcon, stringResource(R.string.act_copy)) { text?.let(onCopy) }
            ExportButton(export)
            if (onSaveEdit != null) {
                BarIconButton(Icons.Rounded.Edit, stringResource(R.string.cmp_edit_text)) {
                    if (text != null) {
                        state.draft = text
                        state.editing = true
                    }
                }
            }
        }
    }
}

/** The way forward after a failed scan, in the place the actions would have been. */
@Composable
fun ResultRetryBar(onRescan: () -> Unit) {
    ResultBarFrame {
        BarPrimaryButton(Icons.Rounded.Autorenew, stringResource(R.string.scr_results_rescan), onRescan)
    }
}

@Composable
private fun ResultBarFrame(buttons: @Composable RowScope.() -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = buttons
        )
    }
}

@Composable
private fun RowScope.BarPrimaryButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .weight(1f)
            .height(48.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun BarIconButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp),
        shape = RoundedCornerShape(16.dp),
        colors = neutralButtonColors()
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun neutralButtonColors() = IconButtonDefaults.filledTonalIconButtonColors(
    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    contentColor = MaterialTheme.colorScheme.onSurface
)

@Composable
private fun ExportButton(export: ResultExport) {
    var open by remember { mutableStateOf(false) }
    Box {
        BarIconButton(SaveIcon, stringResource(R.string.cmp_export)) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            export.formats.forEach { format ->
                ExportMenuItem(
                    format = format,
                    enabled = export.content != null && format !in export.disabledFormats,
                    onClick = {
                        open = false
                        export.content?.let { export.onExport(it, format) }
                    }
                )
            }
        }
    }
}

/** Everything about a result that is used now and then: reading size, preview, print, rescan, [actions]. */
@Composable
fun ResultMenu(
    export: ResultExport,
    modifier: Modifier = Modifier,
    onPrint: ((ExportContent) -> Unit)? = null,
    onRescan: (() -> Unit)? = null,
    actions: List<ScanAction> = emptyList(),
    onAction: (ScanAction) -> Unit = {}
) {
    var open by remember { mutableStateOf(false) }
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

    Box(modifier = modifier) {
        FilledTonalIconButton(
            onClick = { open = true },
            shape = RoundedCornerShape(16.dp),
            colors = neutralButtonColors()
        ) {
            Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.scr_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val item: @Composable (ImageVector, String, () -> Unit) -> Unit = { icon, label, onClick ->
                DropdownMenuItem(
                    text = { Text(label) },
                    leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
                    onClick = {
                        open = false
                        onClick()
                    }
                )
            }
            TextSizeMenuItem()
            MenuDivider()
            item(Icons.Outlined.FindInPage, stringResource(R.string.cmp_show_preview)) { previewOpen = true }
            if (onPrint != null) {
                item(Icons.Rounded.Print, stringResource(R.string.cmp_print)) { content?.let(onPrint) }
            }
            if (onRescan != null) {
                item(Icons.Rounded.Autorenew, stringResource(R.string.scr_results_rescan), onRescan)
            }
            if (actions.isNotEmpty()) {
                MenuDivider()
                actions.forEach { action ->
                    item(action.icon, stringResource(action.label)) { onAction(action) }
                }
            }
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
