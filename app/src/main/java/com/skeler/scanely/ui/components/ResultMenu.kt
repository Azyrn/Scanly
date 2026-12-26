@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.skeler.scanely.ui.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FindInPage
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.skeler.scanely.R

/** Everything about a result beyond copy, save and edit, under a button pinned across from the back button. */
@Composable
fun BoxScope.ResultMenu(export: ResultExport, actions: ResultMenuActions) {
    val panel = rememberPanelState()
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

    ResultPanel(panel, Alignment.TopEnd, title = stringResource(R.string.scr_more), clearOfButton = 60.dp) {
        MenuItems(actions, onPreview = { previewOpen = true }, content = content, onPicked = panel::close)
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
        PanelItem(icon, label) {
            onPicked()
            onClick()
        }
    }
    item(Icons.Rounded.Search, stringResource(R.string.cmp_find), actions.onFind)
    actions.onFixText?.let { item(Icons.Rounded.AutoFixHigh, stringResource(R.string.cmp_fix_text), it) }
    MenuDivider()
    TextSizeMenuItem()
    MenuDivider()
    item(Icons.Outlined.FindInPage, stringResource(R.string.cmp_show_preview), onPreview)
    item(Icons.Rounded.Print, stringResource(R.string.cmp_print)) { content?.let(actions.onPrint) }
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
