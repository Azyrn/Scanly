/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.ui.pdfeditor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.skeler.scanely.R
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import com.skeler.scanely.core.pdfeditor.stamp.StampArt
import com.skeler.scanely.core.pdfeditor.stamp.StampGrip
import com.skeler.scanely.core.pdfeditor.stamp.StampPress
import com.skeler.scanely.core.pdfeditor.stamp.corners
import com.skeler.scanely.core.pdfeditor.stamp.gripAt

@Composable
fun rememberStampPress(): StampPress {
    val context = LocalContext.current.applicationContext
    return remember(context) { StampPress(context) }
}

/** The stamps to choose from: a new one, the app's own, and those the user brought along before. */
@Composable
fun StampRow(state: StampUiState, onImport: () -> Unit, onPlace: (String) -> Unit, onDelete: (String) -> Unit) {
    val press = rememberStampPress()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(TILE)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .clickable(role = Role.Button, onClick = onImport),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.pe_stamp_import))
        }
        // What was brought along is what this user stamps with, so it comes before the app's own.
        state.saved.forEach { stamp ->
            StampTile(stamp.label, stamp.id == state.activeId, { onPlace(stamp.id) }, { onDelete(stamp.id) }) {
                Image(
                    bitmap = remember(stamp.picture) { stamp.picture.asImageBitmap() },
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.width(64.dp).height(36.dp)
                )
            }
        }
        StampArt.entries.forEach { art ->
            StampTile(art.word, isActive = false, { onPlace(art.id) }, onDelete = null) {
                Canvas(Modifier.width(64.dp).height(36.dp)) {
                    val ratio = press.aspectRatio(art)
                    val fit = if (size.width / size.height > ratio) {
                        Size(size.height * ratio, size.height)
                    } else {
                        Size(size.width, size.width / ratio)
                    }
                    val corner = Offset((size.width - fit.width) / 2, (size.height - fit.height) / 2)
                    drawIntoCanvas { press.draw(it.nativeCanvas, art, Rect(corner, fit)) }
                }
            }
        }
    }
}

/** White in a dark theme too, as the page is that the stamp will be on. */
@Composable
private fun StampTile(
    label: String,
    isActive: Boolean,
    onClick: () -> Unit,
    onDelete: (() -> Unit)?,
    content: @Composable () -> Unit
) = Box(
    modifier = Modifier
        .width(76.dp)
        .height(44.dp)
        .clip(TILE)
        .background(Color.White)
        .border(
            width = if (isActive) 2.dp else 1.dp,
            color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
            shape = TILE
        )
        .clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label },
    contentAlignment = Alignment.Center
) {
    content()
    if (isActive && onDelete != null) {
        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = stringResource(R.string.pe_stamp_delete),
            tint = MaterialTheme.colorScheme.onError,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .clickable(role = Role.Button, onClick = onDelete)
                .padding(4.dp)
                .background(MaterialTheme.colorScheme.error, RoundedCornerShape(50))
                .size(16.dp)
                .padding(2.dp)
        )
    }
}

/** Shows a picked picture as the stamp it will be, on squares where the page will show through. */
@Composable
fun StampImportDialog(import: StampImport, onAdd: (isPaperRemoved: Boolean) -> Unit, onDismiss: () -> Unit) {
    var isPaperRemoved by remember(import) { mutableStateOf(import.isOnPaper && import.withoutPaper != null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pe_tool_stamp)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                val shown = import.withoutPaper.takeIf { isPaperRemoved } ?: import.picture
                Image(
                    bitmap = remember(shown) { shown.asImageBitmap() },
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .clip(TILE)
                        .drawBehind { drawSquares() }
                        .padding(12.dp)
                )
                if (import.withoutPaper != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(isPaperRemoved, role = Role.Switch) { isPaperRemoved = it }
                    ) {
                        Text(stringResource(R.string.pe_stamp_remove_white), modifier = Modifier.weight(1f))
                        Switch(checked = isPaperRemoved, onCheckedChange = null)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onAdd(isPaperRemoved) }) { Text(stringResource(R.string.pe_add)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.chat_cancel)) } }
    )
}

private fun DrawScope.drawSquares() {
    drawRect(Color.White)
    val side = SQUARE.toPx()
    for (row in 0..(size.height / side).toInt()) for (column in 0..(size.width / side).toInt()) {
        if ((row + column) % 2 == 1) drawRect(SQUARE_GREY, Offset(column * side, row * side), Size(side, side))
    }
}

/** What the corners of the selected stamp are drawn with. */
class StampHandles(
    private val icons: Map<StampGrip, VectorPainter>,
    private val tint: Color,
    private val onTint: Color,
    private val deleteTint: Color
) {
    /** Over the page and not on it, so that the corners have the same size whatever the zoom. */
    fun DrawScope.draw(stamp: PdfEdit.Stamp, projection: PageProjection) {
        val corners = stamp.corners().map(projection::toCanvas)
        val frame = Path().apply {
            moveTo(corners[0].x, corners[0].y)
            corners.drop(1).forEach { lineTo(it.x, it.y) }
            close()
        }
        drawPath(frame, tint, style = Stroke(FRAME.toPx()))
        icons.forEach { (grip, icon) ->
            val at = projection.toCanvas(stamp.gripAt(grip, HANDLE_OUT.toPx() / projection.scale))
            drawCircle(if (grip == StampGrip.DELETE) deleteTint else tint, HANDLE_RADIUS.toPx(), at)
            val side = HANDLE_ICON.toPx()
            translate(at.x - side / 2, at.y - side / 2) {
                with(icon) { draw(Size(side, side), colorFilter = ColorFilter.tint(onTint)) }
            }
        }
    }
}

@Composable
fun rememberStampHandles(): StampHandles {
    val icons = mapOf(
        StampGrip.DELETE to rememberVectorPainter(Icons.Rounded.Close),
        StampGrip.ROTATE to rememberVectorPainter(Icons.AutoMirrored.Rounded.RotateRight),
        StampGrip.RESIZE to rememberVectorPainter(Icons.Rounded.OpenInFull)
    )
    val colors = MaterialTheme.colorScheme
    return remember(colors) { StampHandles(icons, colors.primary, colors.onPrimary, colors.error) }
}

/** How far a handle stands off its corner each way, and how far beside it a finger still finds it. */
val HANDLE_OUT = 14.dp
val HANDLE_REACH = 24.dp
private val HANDLE_RADIUS = 12.dp
private val HANDLE_ICON = 14.dp
private val FRAME = 1.5.dp
private val TILE = RoundedCornerShape(12.dp)
private val SQUARE = 8.dp
private val SQUARE_GREY = Color(0xFFE3E3E3)
