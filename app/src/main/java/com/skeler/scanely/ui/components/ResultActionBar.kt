@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.skeler.scanely.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.skeler.scanely.R

/**
 * Copy, save and edit, under the text instead of over it. [text] is null while the view is being
 * prepared: the bar keeps its place and its buttons do nothing for those frames.
 */
@Composable
fun ResultActionBar(
    state: ExtractedTextState,
    text: String?,
    onExport: () -> Unit,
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
            BarIconButton(SaveIcon, stringResource(R.string.cmp_export), onClick = onExport)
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
internal fun ResultBarFrame(buttons: @Composable RowScope.() -> Unit) {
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
internal fun BarIconButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp),
        shape = RoundedCornerShape(16.dp),
        colors = neutralButtonColors()
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(22.dp))
    }
}

@Composable
internal fun neutralButtonColors() = IconButtonDefaults.filledTonalIconButtonColors(
    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    contentColor = MaterialTheme.colorScheme.onSurface
)

/** The formats a result can be saved in, over the bar's save button; the same panel as [ResultMenu]'s. */
@Composable
fun BoxScope.ExportPanel(panel: PanelState, export: ResultExport) {
    val title = stringResource(R.string.cmp_export)
    ResultPanel(panel, Alignment.BottomEnd, title, clearOfButton = BAR_HEIGHT + 8.dp) {
        export.formats.forEach { format ->
            val hasTable = format !in export.disabledFormats
            PanelItem(
                icon = format.icon,
                label = format.label,
                enabled = export.content != null && hasTable,
                note = if (hasTable) null else stringResource(R.string.cmp_no_table)
            ) {
                panel.close()
                export.content?.let { export.onExport(it, format) }
            }
        }
    }
}

private val TextExportFormat.icon: ImageVector
    get() = when (this) {
        TextExportFormat.PDF -> Icons.Rounded.PictureAsPdf
        TextExportFormat.WORD -> Icons.Rounded.Description
        TextExportFormat.MARKDOWN -> Icons.AutoMirrored.Rounded.Article
        TextExportFormat.CSV -> Icons.Rounded.TableChart
        TextExportFormat.JSON -> Icons.Rounded.DataObject
    }

/** [ResultBarFrame]: its line, its buttons, and the space above and below them. */
private val BAR_HEIGHT = 73.dp
