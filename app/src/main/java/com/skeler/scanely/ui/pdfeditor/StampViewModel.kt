/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.ui.pdfeditor

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.skeler.scanely.R
import com.skeler.scanely.core.image.decodeUpright
import com.skeler.scanely.core.image.fitWithin
import com.skeler.scanely.core.pdfeditor.PdfEditorSession
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import com.skeler.scanely.core.pdfeditor.signature.StampStore
import com.skeler.scanely.core.pdfeditor.stamp.StampArt
import com.skeler.scanely.core.pdfeditor.stamp.StampGrip
import com.skeler.scanely.core.pdfeditor.stamp.StampPicture
import com.skeler.scanely.core.pdfeditor.stamp.StampPress
import com.skeler.scanely.core.pdfeditor.stamp.contains
import com.skeler.scanely.core.pdfeditor.stamp.dragged
import com.skeler.scanely.core.pdfeditor.stamp.gripUnder
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** A stamp the user brought along, as it is shown among the others. */
data class SavedStamp(val id: String, val label: String, val picture: Bitmap)

/** A picture picked as a stamp, before it is one: as it is, and without its white paper where it has any. */
data class StampImport(val picture: Bitmap, val withoutPaper: Bitmap?, val isOnPaper: Boolean)

data class StampUiState(
    val saved: List<SavedStamp> = emptyList(),
    /** The saved stamp that was used last, and can be deleted. */
    val activeId: String? = null,
    /** The [PdfEdit.Stamp.key] of the one on the page that shows its corners. */
    val selected: String? = null,
    val import: StampImport? = null,
    val message: String? = null
)

/** Where on which page a finger is, and how far from a corner of a stamp it still holds it. */
data class StampTouch(val page: Int, val point: Offset, val outPt: Float, val reachPt: Float)

/** Stamps of the page editor: the ones to choose from, and those on the pages, signatures included. */
@HiltViewModel
class StampViewModel @Inject constructor(
    private val session: PdfEditorSession,
    private val store: StampStore,
    private val press: StampPress,
    @param:ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(StampUiState())
    val uiState: StateFlow<StampUiState> = _uiState.asStateFlow()

    /** The stamp being dragged, as it was when the finger took hold of it. */
    private var held: Held? = null

    private class Held(
        val stamp: PdfEdit.Stamp,
        val grip: StampGrip,
        val slopPt: Float,
        val page: Size,
        var from: Offset
    ) {
        var isMoving = false
    }

    init {
        viewModelScope.launch { store.load() }
        viewModelScope.launch {
            store.pictures.collect { pictures ->
                val known = _uiState.value.saved.associateBy { it.id }
                val saved = pictures.mapNotNull { stored ->
                    known[stored.id] ?: store.bitmapFor(stored.id)?.let {
                        val picture = withContext(Dispatchers.Default) { it.fitWithin(THUMB_EDGE) }
                        SavedStamp(stored.id, stored.label, picture)
                    }
                }
                _uiState.update { it.copy(saved = saved) }
            }
        }
    }

    /** Reads the picture at [uri] and offers it as a stamp. */
    fun import(uri: Uri) {
        viewModelScope.launch {
            val import = withContext(Dispatchers.Default) {
                context.contentResolver.decodeUpright(uri, StampPicture.MAX_EDGE)?.let { picture ->
                    StampPicture(picture).let { StampImport(it.asIs(), it.withoutPaper(), it.isOnPaper) }
                }
            }
            _uiState.update {
                it.copy(
                    import = import,
                    message = if (import == null) context.getString(R.string.pe_stamp_unreadable) else it.message
                )
            }
        }
    }

    fun cancelImport() = _uiState.update { it.copy(import = null) }

    /** Keeps the offered picture for later and puts it on [page]. */
    fun finishImport(isPaperRemoved: Boolean, page: StudioPage, centre: Offset) {
        val import = _uiState.value.import ?: return
        val picture = import.withoutPaper.takeIf { isPaperRemoved } ?: import.picture
        cancelImport()
        viewModelScope.launch {
            val stored = store.save(picture, label = "")
            if (stored == null) {
                _uiState.update { it.copy(message = context.getString(R.string.pe_stamp_save_failed)) }
            } else {
                session.registerStamp(stored.id, picture)
                place(stored.id, stored.aspectRatio, page, centre)
            }
        }
    }

    /** Puts the stamp called [id], a [StampArt] or a saved one, on [page], ready to be moved. */
    fun place(id: String, page: StudioPage, centre: Offset) {
        val art = StampArt.of(id)
        if (art != null) {
            place(id, press.aspectRatio(art), page, centre)
            return
        }
        viewModelScope.launch {
            val picture = session.stamp(id) ?: store.bitmapFor(id) ?: return@launch
            session.registerStamp(id, picture)
            place(id, picture.width.toFloat() / picture.height, page, centre)
        }
    }

    private fun place(id: String, ratio: Float, page: StudioPage, centre: Offset) {
        // As wide as such a stamp is on paper, or for a round or a tall one, as high.
        val width = if (ratio >= WIDE) STAMP_WIDTH_PT else STAMP_HEIGHT_PT * ratio
        val size = Size(width, width / ratio)
        val stamp = PdfEdit.Stamp(
            pageIndex = page.originalIndex,
            box = Rect(centre - Offset(size.width / 2, size.height / 2), size),
            imageId = id,
            // Upright for whoever looks at a page that was turned.
            rotationDegrees = -page.rotation.toFloat()
        )
        session.edits.push(stamp)
        _uiState.update { it.copy(selected = stamp.key, activeId = id) }
    }

    /** Takes a stamp of the user's own out of the ones to choose from. Where it is on a page already, it stays. */
    fun delete(id: String) {
        viewModelScope.launch {
            store.delete(id)
            _uiState.update { it.copy(activeId = it.activeId.takeIf { active -> active != id }) }
        }
    }

    /** Whether a drag from here moves a stamp or one of its corners, rather than the page. */
    fun holds(touch: StampTouch): Boolean = gripAt(touch).let { it != null && it.second != StampGrip.DELETE }

    fun startDrag(touch: StampTouch) {
        val (stamp, grip) = gripAt(touch) ?: return
        val page = session.document.value?.geometries?.getOrNull(touch.page) ?: return
        held = Held(stamp, grip, touch.reachPt * SLOP_SHARE, Size(page.widthPt, page.heightPt), touch.point)
        _uiState.update { it.copy(selected = stamp.key) }
        session.edits.beginGesture()
    }

    fun drag(point: Offset) {
        val held = held ?: return
        if (!held.isMoving) {
            // A tap is never quite still, and would nudge the stamp.
            if ((point - held.from).getDistance() < held.slopPt) return
            held.isMoving = true
            held.from = point
        }
        val moved = held.stamp.dragged(held.grip, held.from, point, held.page)
        session.edits.replaceAll { edits -> edits.map { if (it.isStamp(moved.key)) moved else it } }
    }

    fun endDrag() {
        held = null
        session.edits.endGesture()
    }

    /** Shows the corners of the stamp here, or deletes it; false when there is nothing here to tap. */
    fun tap(touch: StampTouch): Boolean {
        val (stamp, grip) = gripAt(touch) ?: run {
            deselect()
            return false
        }
        if (grip == StampGrip.DELETE) {
            session.edits.replaceAll { edits -> edits.filterNot { it.isStamp(stamp.key) } }
            deselect()
        } else {
            _uiState.update { it.copy(selected = stamp.key) }
        }
        return true
    }

    fun deselect() = _uiState.update { it.copy(selected = null) }

    fun consumeMessage() = _uiState.update { it.copy(message = null) }

    private fun gripAt(touch: StampTouch): Pair<PdfEdit.Stamp, StampGrip>? {
        val stamps = session.edits.stack.value.applied
            .filterIsInstance<PdfEdit.Stamp>().filter { it.pageIndex == touch.page }
        val selected = stamps.firstOrNull { it.key == _uiState.value.selected }
        selected?.gripUnder(touch.point, touch.outPt, touch.reachPt)?.let { return selected to it }
        // The one on top.
        return stamps.lastOrNull { it.contains(touch.point) }?.let { it to StampGrip.MOVE }
    }

    private companion object {
        const val STAMP_WIDTH_PT = 150f
        const val STAMP_HEIGHT_PT = 100f
        const val WIDE = STAMP_WIDTH_PT / STAMP_HEIGHT_PT
        const val THUMB_EDGE = 220
        const val SLOP_SHARE = 0.25f
    }
}

private fun PdfEdit.isStamp(key: String) = this is PdfEdit.Stamp && this.key == key
