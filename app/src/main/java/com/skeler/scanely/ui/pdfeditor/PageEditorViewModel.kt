/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.ui.pdfeditor

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.core.graphics.blue
import androidx.core.graphics.get
import androidx.core.graphics.green
import androidx.core.graphics.red
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.skeler.scanely.R
import com.skeler.scanely.core.pdfeditor.PdfEditorSession
import com.skeler.scanely.core.pdfeditor.PdfEntitlementGate
import com.skeler.scanely.core.pdfeditor.PdfFeature
import com.skeler.scanely.core.pdfeditor.engine.DetectedFont
import com.skeler.scanely.core.pdfeditor.engine.FontMatcher
import com.skeler.scanely.core.pdfeditor.engine.PageText
import com.skeler.scanely.core.pdfeditor.engine.PageTextSnapshot
import com.skeler.scanely.core.pdfeditor.engine.TextSelection
import com.skeler.scanely.core.pdfeditor.fillsOn
import com.skeler.scanely.core.pdfeditor.form.FormField
import com.skeler.scanely.core.pdfeditor.form.FormFieldType
import com.skeler.scanely.core.pdfeditor.form.FormFormat
import com.skeler.scanely.core.pdfeditor.form.FormInput
import com.skeler.scanely.core.pdfeditor.form.FormMark
import com.skeler.scanely.core.pdfeditor.form.FormTextStyle
import com.skeler.scanely.core.pdfeditor.form.FormWidget
import com.skeler.scanely.core.pdfeditor.form.PagePrint
import com.skeler.scanely.core.pdfeditor.form.PaperField
import com.skeler.scanely.core.pdfeditor.form.PaperForm
import com.skeler.scanely.core.pdfeditor.form.PaperSheet
import com.skeler.scanely.core.pdfeditor.form.PaperStyle
import com.skeler.scanely.core.pdfeditor.form.PdfForm
import com.skeler.scanely.core.pdfeditor.form.PrintFace
import com.skeler.scanely.core.pdfeditor.form.face
import com.skeler.scanely.core.pdfeditor.form.fieldAt
import com.skeler.scanely.core.pdfeditor.form.filledCount
import com.skeler.scanely.core.pdfeditor.form.freePlace
import com.skeler.scanely.core.pdfeditor.form.freeSquare
import com.skeler.scanely.core.pdfeditor.form.isBlank
import com.skeler.scanely.core.pdfeditor.form.isSwitch
import com.skeler.scanely.core.pdfeditor.form.marked
import com.skeler.scanely.core.pdfeditor.form.nearest
import com.skeler.scanely.core.pdfeditor.form.sheet
import com.skeler.scanely.core.pdfeditor.form.storedNumber
import com.skeler.scanely.core.pdfeditor.form.withTotals
import com.skeler.scanely.core.pdfeditor.form.written
import com.skeler.scanely.core.pdfeditor.model.InkStroke
import com.skeler.scanely.core.pdfeditor.model.LineStyle
import com.skeler.scanely.core.pdfeditor.model.OfficialFont
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import com.skeler.scanely.core.pdfeditor.model.ShapeKind
import com.skeler.scanely.core.pdfeditor.model.TextFit
import com.skeler.scanely.core.pdfeditor.model.TypedLook
import com.skeler.scanely.core.pdfeditor.model.eraseWith
import com.skeler.scanely.core.pdfeditor.model.fieldLooks
import com.skeler.scanely.core.pdfeditor.model.fieldValues
import com.skeler.scanely.core.pdfeditor.signature.SignatureExtractor
import com.skeler.scanely.core.pdfeditor.signature.SignatureStore
import com.skeler.scanely.core.pdfeditor.signature.StoredPicture
import com.skeler.scanely.core.pdftools.PdfTool
import com.skeler.scanely.core.text.readsRightToLeft
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class EditorTool(@param:StringRes val title: Int, val feature: PdfFeature) {
    INK(R.string.pe_tool_draw, PdfFeature.ANNOTATE),
    HIGHLIGHT(R.string.pe_tool_highlight, PdfFeature.HIGHLIGHT),
    UNDERLINE(R.string.pe_tool_underline, PdfFeature.UNDERLINE),
    TEXT(R.string.pe_tool_text, PdfFeature.ANNOTATE),
    FORM(R.string.pe_tool_fill, PdfFeature.FILL_FORMS),
    SIGNATURE(R.string.pe_tool_sign, PdfFeature.SIGNATURE),
    STAMP(R.string.pe_tool_stamp, PdfFeature.ANNOTATE),
    SHAPE(R.string.pe_tool_shapes, PdfFeature.ANNOTATE),
    RETYPE(R.string.pe_tool_retype, PdfFeature.EDIT_TEXT),
    INSERT(R.string.pe_tool_insert, PdfFeature.EDIT_TEXT),
    ERASER(R.string.pe_tool_erase, PdfFeature.ANNOTATE),
    WHITEOUT(R.string.pe_tool_whiteout, PdfFeature.ANNOTATE);

    /** Whether what this tool puts on a page can be taken hold of again: a signature is moved like any stamp. */
    val movesStamps: Boolean get() = this == STAMP || this == SIGNATURE

    companion object {
        /** The tool in hand when [tool] on the tools grid opens the editor. */
        fun startFor(tool: PdfTool): EditorTool? = when (tool) {
            PdfTool.SIGN -> SIGNATURE
            PdfTool.FILL_FORMS -> FORM
            else -> null
        }
    }
}

enum class TextEditKind {
    REPLACE,

    INSERT
}

/** A selected page region and its resolved text styling. */
data class TextEditTarget(
    val pageIndex: Int,
    val kind: TextEditKind,
    /** Region covered before replacement; null for inserts. */
    val cover: Rect?,
    val coverColor: Color,
    val box: Rect,
    val baselinePt: Float,
    val original: String,
    val font: OfficialFont,
    val sizePt: Float,
    /** False when the source run is too short for reliable font detection. */
    val fontDetected: Boolean
)

/** The form field being typed. Its [draft] is staged as one edit when the field is left. */
data class FormEntry(
    val field: FormField,
    val widget: FormWidget,
    val draft: String,
    /** What was chosen for how the text looks, and the size it has with that. */
    val look: TypedLook = TypedLook(),
    val sizePt: Float = 0f,
    /** The place it is typed into when the form is only paper, and the draft as it will be written there. */
    val paper: PaperField? = null,
    val written: PdfEdit.PaperAnswer? = null,
    /** The box together with the label printed beside it: what has to be in sight while it is typed into. */
    val view: Rect = widget.box,
    /** Which side of [view] matters most when all of it is too wide. Set when the field opens, so typing moves nothing. */
    val isRightToLeft: Boolean = false
)

/** A field's box on the page, tinted while a form is filled in; on a crooked scan it leans with the page. */
data class FieldBox(
    val box: Rect,
    val isActive: Boolean,
    val isMissing: Boolean,
    val cells: List<Rect> = listOf(box),
    val tiltDegrees: Float = 0f,
    /** See [FormEntry.view] and [FormEntry.isRightToLeft]; only of use while the field is typed into. */
    val view: Rect = box,
    val isRightToLeft: Boolean = false
)

data class PageEditorUiState(
    val pages: List<StudioPage> = emptyList(),
    val tool: EditorTool? = null,
    val color: Color = InkPalette.first(),
    val strokeWidthPt: Float = 2f,
    val eraserRadiusPt: Float = 10f,
    val whiteoutColor: Color = WhiteoutPalette.first(),
    val whiteoutWidthPt: Float = 18f,
    val shape: ShapeKind = ShapeKind.RECTANGLE,
    val lineStyle: LineStyle = LineStyle.SOLID,
    val font: OfficialFont = OfficialFont.SANS,
    val textSizePt: Float = 12f,
    /** What was last chosen for text typed into a form, kept for the next fields. */
    val typedLook: TypedLook = TypedLook(),
    /** For a tick or a cross where no square is printed. */
    val markSizePt: Float = 10f,
    val textColor: Color = Color.Black,
    val selectionPage: Int? = null,
    val selectionQuads: List<Rect> = emptyList(),
    val markings: Map<Int, List<PdfEdit.Marking>> = emptyMap(),
    val signatures: List<StoredPicture> = emptyList(),
    val activeSignatureId: String? = null,
    val form: PdfForm? = null,
    /** What the form's fields hold now, by name, where that differs from the file. */
    val fieldValues: Map<String, String> = emptyMap(),
    val fieldLooks: Map<String, TypedLook> = emptyMap(),
    val filledFields: Int = 0,
    val entry: FormEntry? = null,
    /** The places to fill in on each page of a form that is only paper, as far as they have been looked for. */
    val paper: Map<Int, PaperSheet> = emptyMap(),
    /** What a tap leaves on a form that is only paper; null for typed text. */
    val mark: FormMark? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isPro: Boolean = false,
    val message: String? = null
) {
    /** Fields the form insists on that hold nothing yet. */
    val missingFields: List<FormField>
        get() = form?.fillable.orEmpty().filter { field ->
            field.isRequired && field.isBlank(form?.value(field.name, fieldValues).orEmpty())
        }

    /** Nothing in the file says where its answers go. */
    val isPaper: Boolean get() = form?.fillable.isNullOrEmpty()

    /** Whether [page] is still being looked over for its places to fill in, or is about to be. */
    fun isSearching(page: Int): Boolean = tool == EditorTool.FORM && isPaper && page !in paper

    private fun answers(page: Int) = markings[page].orEmpty().filterIsInstance<PdfEdit.PaperAnswer>()

    fun answer(page: Int, field: PaperField): PdfEdit.PaperAnswer? = answers(page).firstOrNull { it.field == field }

    /** The places written in, or about to be, and the others that were found, in reading order. */
    fun paperFields(page: Int): List<PaperField> {
        val active = entry?.paper?.takeIf { entry.widget.page == page }
        val used = (answers(page).map { it.field } + listOfNotNull(active)).distinct()
        val sheet = paper[page] ?: PaperSheet()
        // Usually every place in use is one that was found, and those are in order already.
        if (sheet.fields.containsAll(used)) return sheet.fields
        return sheet.inReadingOrder(used + sheet.fields.filterNot { found -> used.any(found::isSameAs) })
    }

    /** What is drawn on [page], with the text being typed already in its place. */
    fun shownMarkings(page: Int): List<PdfEdit.Marking> {
        val placed = markings[page].orEmpty()
        val typed = entry?.takeIf { it.paper != null && it.widget.page == page } ?: return placed
        return placed.filterNot { it is PdfEdit.PaperAnswer && it.field == typed.paper } + listOfNotNull(typed.written)
    }

    fun boxesOn(page: Int): List<Rect> = if (isPaper) {
        paperFields(page).map { it.box }
    } else {
        form?.fillable.orEmpty().flatMap { field ->
            field.widgets.filter { it.page == page && !it.isHidden }.map { it.box }
        }
    }

    private fun paperBoxes(page: Int): List<FieldBox> {
        val active = entry?.paper?.takeIf { entry.widget.page == page }
        return paperFields(page).map { field ->
            FieldBox(
                box = field.box,
                isActive = field == active,
                isMissing = false,
                cells = field.cells.map { it.box },
                tiltDegrees = field.cells.first().tiltDegrees,
                view = entry?.view.takeIf { field == active } ?: field.box,
                isRightToLeft = field == active && entry?.isRightToLeft == true
            )
        }
    }

    fun fieldBoxes(page: Int): List<FieldBox> {
        if (tool != EditorTool.FORM) return emptyList()
        if (isPaper) return paperBoxes(page)
        val missing = missingFields.toSet()
        return form?.fillable.orEmpty().flatMap { field ->
            field.widgets.filter { it.page == page && !it.isHidden }
                .map {
                    val isActive = it == entry?.widget
                    FieldBox(
                        box = it.box,
                        isActive = isActive,
                        isMissing = field in missing,
                        view = entry?.view.takeIf { isActive } ?: it.box,
                        isRightToLeft = isActive && entry?.isRightToLeft == true
                    )
                }
        }
    }
}

// Kept whole on purpose: the page editor's state holder, one function per canvas intent the screen sends.
@Suppress("TooManyFunctions", "LargeClass")
@HiltViewModel
class PageEditorViewModel @Inject constructor(
    private val session: PdfEditorSession,
    private val gate: PdfEntitlementGate,
    private val signatureStore: SignatureStore,
    private val signatureExtractor: SignatureExtractor,
    private val fontMatcher: FontMatcher,
    private val pageText: PageText,
    @param:ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(PageEditorUiState())
    val uiState: StateFlow<PageEditorUiState> = _uiState.asStateFlow()

    private val _pages = MutableStateFlow<Map<Int, Bitmap>>(emptyMap())
    val pages: StateFlow<Map<Int, Bitmap>> = _pages.asStateFlow()

    private val _snapshots = MutableStateFlow<Map<Int, PageTextSnapshot?>>(emptyMap())

    private val pending = mutableSetOf<Int>()

    /** The field values each cached page was drawn with; a page is drawn again when they change. */
    private val drawnValues = mutableMapOf<Int, List<PdfEdit.FillField>>()

    /** Counts the times the pages were cleared, for the screen to ask for them again even when none was drawn yet. */
    val renderGeneration: StateFlow<Long> get() = _renderGeneration
    private val _renderGeneration = MutableStateFlow(0L)

    /** The pages looked over for places to fill in. */
    private val searched = mutableSetOf<Int>()

    /** How the page is printed around each place that was typed into. */
    private val prints = mutableMapOf<Pair<Int, Rect>, PagePrint>()
    private val reading = mutableSetOf<Job>()
    private val pageCache = PageRenderCache<Bitmap>(Runtime.getRuntime().maxMemory() / 8) {
        it.allocationByteCount.toLong()
    }
    private val memoryCallbacks = object : ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) = clearRenderedPages()

        // Deprecated but still abstract in ComponentCallbacks, and older Android versions still call it.
        @Deprecated("Deprecated in Java; onTrimMemory is the replacement")
        override fun onLowMemory() = clearRenderedPages()

        override fun onConfigurationChanged(newConfig: Configuration) = Unit
    }

    fun clearRenderedPages() {
        _renderGeneration.value++
        pageCache.clear()
        _pages.value = emptyMap()
        _snapshots.value = emptyMap()
        drawnValues.clear()
        pending.clear()
    }

    override fun onCleared() {
        context.unregisterComponentCallbacks(memoryCallbacks)
        clearRenderedPages()
    }

    init {
        context.registerComponentCallbacks(memoryCallbacks)
        viewModelScope.launch {
            combine(
                session.document,
                session.edits.stack,
                gate.isPro,
                signatureStore.pictures
            ) { document, stack, isPro, signatures ->
                val form = session.form
                val values = form?.withTotals(stack.applied.fieldValues()).orEmpty()
                _uiState.update { state ->
                    state.copy(
                        form = form,
                        fieldValues = values,
                        fieldLooks = stack.applied.fieldLooks(),
                        filledFields = form?.filledCount(values) ?: 0,
                        entry = state.entry?.takeIf { it.paper != null || form?.field(it.field.name) == it.field },
                        pages = deriveStudioPages(
                            document?.pageCount ?: 0,
                            stack.applied,
                            document?.geometries.orEmpty()
                        ),
                        markings = stack.applied
                            .filterIsInstance<PdfEdit.Marking>()
                            .groupBy { it.pageIndex },
                        canUndo = stack.canUndo,
                        canRedo = stack.canRedo,
                        isPro = isPro,
                        signatures = signatures
                    )
                }
                // A page stays on screen as it was until its new drawing is ready.
                _pages.value.keys.forEach(::requestPage)
            }.collect { }
        }
        viewModelScope.launch { signatureStore.load() }
        viewModelScope.launch {
            session.revision.collect {
                clearRenderedPages()
                searched.clear()
                prints.clear()
                _uiState.update { it.copy(paper = emptyMap()) }
            }
        }
    }

    fun geometryOf(originalIndex: Int): Pair<Float, Float> {
        val geometry = session.document.value?.geometries?.getOrNull(originalIndex)
        return (geometry?.widthPt ?: A4_WIDTH_PT) to (geometry?.heightPt ?: A4_HEIGHT_PT)
    }

    fun requestPage(originalIndex: Int) {
        val values = session.fillsOn(originalIndex)
        val isDrawn = pageCache.get(originalIndex) != null && drawnValues[originalIndex] == values
        if (isDrawn || !pending.add(originalIndex)) return
        val generation = renderGeneration.value
        viewModelScope.launch {
            try {
                val (width, height) = geometryOf(originalIndex)
                // Three pages fit the cache at 4 bytes a pixel: this one and both pager neighbours.
                val maxWidth = kotlin.math.sqrt(pageCache.maxBytes / 12.0 * width / height)
                    .toInt().coerceAtLeast(1)
                val bitmap = session.renderPage(originalIndex, min(PAGE_WIDTH_PX, maxWidth))
                if (generation != renderGeneration.value) return@launch
                if (bitmap != null) {
                    pageCache.put(originalIndex, bitmap)
                    drawnValues[originalIndex] = values
                    _pages.value = pageCache.snapshot()
                }
                readText(originalIndex, generation)
            } finally {
                if (generation == renderGeneration.value) {
                    pending.remove(originalIndex)
                    if (session.fillsOn(originalIndex) != values) requestPage(originalIndex)
                }
            }
        }
    }

    private suspend fun readText(originalIndex: Int, generation: Long) {
        // Typing into fields draws a page again and again, but its own text stays the same.
        if (originalIndex in _snapshots.value) return
        val snapshot = session.textSnapshot(originalIndex)
        if (generation != renderGeneration.value) return
        _snapshots.value = _snapshots.value.filterKeys { it in _pages.value } + (originalIndex to snapshot)
        // Next can open a field on a page that was not read yet.
        _uiState.update { state ->
            state.copy(entry = state.entry?.let { if (it.widget.page == originalIndex) it.withLabel(state) else it })
        }
    }

    fun stamp(id: String): Bitmap? = session.stamp(id)

    fun selectTool(tool: EditorTool) {
        if (tool.feature.requiresPro && !_uiState.value.isPro) return
        closeEntry()
        _uiState.update { it.copy(tool = if (it.tool == tool) null else tool) }
    }

    /**
     * Arms [tool] for a screen opened straight into it, such as Sign PDF on the tools grid. Unlike
     * [selectTool] it never toggles, so arriving twice cannot leave the tool off. The gate is read
     * directly because this can run before the first state emission has copied isPro across.
     */
    fun startWith(tool: EditorTool) {
        if (tool.feature.requiresPro && !gate.isPro.value) return
        _uiState.update { it.copy(tool = tool) }
    }

    /**
     * A tap on the page while a form is filled in: switches a box, opens a field for typing or signs.
     */
    fun tapField(pageIndex: Int, point: Offset) {
        closeEntry()
        val state = _uiState.value
        if (state.isPaper) {
            if (state.tool == EditorTool.FORM) tapPaper(pageIndex, point)
            return
        }
        val form = state.form
        val (field, widget) = form?.at(pageIndex, point) ?: return
        when {
            field.type.isSwitch -> fill(field, field.toggled(form.value(field.name, state.fieldValues), widget))
            field.type == FormFieldType.SIGNATURE -> sign(pageIndex, widget)
            else -> open(field, widget)
        }
    }

    private fun open(field: FormField, widget: FormWidget) = _uiState.update {
        val value = it.form?.value(field.name, it.fieldValues).orEmpty()
        // A number is typed the way the form writes it, with its own decimal sign.
        val draft = if (field.input == FormInput.NUMBER) value.replace('.', field.decimalSign) else value
        // An answer the file came with is only looked at, until it is typed anew.
        val look = it.fieldLooks[field.name] ?: if (value.isEmpty()) it.typedLook else TypedLook()
        it.copy(tool = EditorTool.FORM, entry = FormEntry(field, widget, draft, look).withLabel(it).withSize())
    }.also { readPrint(widget.page, widget.box) }

    /** Finds the label printed beside the field, and with it the side the page is read from. */
    private fun FormEntry.withLabel(state: PageEditorUiState): FormEntry {
        val box = widget.box
        val text = _snapshots.value[widget.page]?.takeUnless { it.isEmpty }
        val fromRight = readsFromRight(text, state.paper[widget.page])
        val reach = state.roomBeside(widget, fromRight)
        // Nothing can be read on a scan, so some room is kept where the label would be.
        val room = min(reach, SCAN_LABEL_PT)
        val label = when {
            text != null -> text.labelBeside(box, fromRight, reach) ?: box
            fromRight -> box.copy(right = box.right + room)
            else -> box.copy(left = box.left - room)
        }
        val pageWidth = max(geometryOf(widget.page).first, box.right)
        return copy(
            view = box.copy(
                left = min(box.left, label.left).coerceAtLeast(0f),
                right = max(box.right, label.right).coerceAtMost(pageWidth)
            ),
            isRightToLeft = fromRight
        )
    }

    private fun FormEntry.readsFromRight(text: PageTextSnapshot?, sheet: PaperSheet?): Boolean = when {
        text == null -> sheet?.isRightToLeft ?: readsRightToLeft(draft.ifBlank { field.label })
        else -> text.isRightToLeft || paper == null && readsRightToLeft(field.label)
    }

    /** How far beside [widget] its label may be: what is printed beyond another field in the row belongs to that one. */
    private fun PageEditorUiState.roomBeside(widget: FormWidget, fromRight: Boolean): Float {
        val box = widget.box
        return boxesOn(widget.page)
            .filter { it != box && box.center.y in it.top..it.bottom }
            .map { if (fromRight) it.left - box.right else box.left - it.right }
            .filter { it >= 0f }
            .fold(LABEL_REACH_PT, ::minOf)
    }

    fun setDraft(text: String) = _uiState.update { state ->
        val entry = state.entry ?: return@update state
        state.copy(entry = entry.copy(draft = text).rewritten(state))
    }

    /** Sets how the text being typed looks, and with it the text of the fields after it. */
    fun setLook(look: TypedLook) = _uiState.update { state ->
        state.copy(typedLook = look, entry = state.entry?.copy(look = look)?.rewritten(state))
    }

    /** The entry as its draft and look now have it written, on a form that is only paper. */
    private fun FormEntry.rewritten(state: PageEditorUiState): FormEntry = copy(
        written = paper?.written(widget.page, draft, paperStyle(widget.page, paper.box, draft, look, state), look)
    ).withSize()

    private fun FormEntry.withSize(): FormEntry {
        val usual = if (paper == null) field.style else PLAIN_TEXT
        val style = styleOf(widget.page, widget.box, draft, look, usual)
        val place = paper?.cells?.first()?.takeIf { look.sizePt == null }
        val size = place?.lineOf(style.sizePt)?.sizePt ?: style.sizePt
        return copy(sizePt = size.takeIf { it > 0f } ?: PLAIN_TEXT.sizePt)
    }

    private fun styleOf(
        page: Int,
        box: Rect,
        text: String,
        look: TypedLook,
        usual: FormTextStyle
    ): FormTextStyle {
        // Until the page around this place has been read, it is taken to be printed like the place before.
        val print = prints[page to box] ?: prints.entries.lastOrNull { it.key.first == page }?.value
        return look.over(print?.styleFor(box, text) ?: usual)
    }

    /** Reads how the page is printed around [box], which on a scan takes a moment, and then matches the text to it. */
    private fun readPrint(page: Int, box: Rect) {
        if (page to box in prints) return
        val revision = session.revision.value
        val job = viewModelScope.launch {
            val print = session.printNear(page, box)
            if (revision != session.revision.value) return@launch
            prints[page to box] = print
            _uiState.update { state ->
                val entry = state.entry?.takeIf { it.widget.page == page && it.widget.box == box }
                if (entry == null) state else state.copy(entry = entry.rewritten(state))
            }
            // Typed and left before the page was read.
            session.edits.amend { edits ->
                edits.map { edit ->
                    val answer = (edit as? PdfEdit.PaperAnswer)?.takeIf { it.pageIndex == page && it.field.box == box }
                    if (answer == null || answer.field.isSquare) edit else answer.restyled()
                }
            }
        }
        reading += job
        job.invokeOnCompletion { reading -= job }
    }

    /** Waits until everything typed looks like the print around it, before it is saved. */
    suspend fun matchPrint() = reading.toList().joinAll()

    private fun PdfEdit.PaperAnswer.restyled(): PdfEdit.PaperAnswer =
        field.written(pageIndex, value, paperStyle(pageIndex, field.box, value, look, _uiState.value), look) ?: this

    /** Stages what was typed and leaves the field. */
    fun closeEntry() {
        val entry = _uiState.value.entry ?: return
        _uiState.update { it.copy(entry = null) }
        if (entry.paper != null) {
            putOnPaper(entry.widget.page, entry.paper, entry.written)
            return
        }
        fill(entry.field, storedNumber(entry.draft.trimEnd(), entry.field.format), entry.look)
    }

    val hasNextField: Boolean get() = hasField(1)

    val hasPreviousField: Boolean get() = hasField(-1)

    fun openNextField() = goToField(1)

    fun openPreviousField() = goToField(-1)

    private fun hasField(step: Int): Boolean =
        if (_uiState.value.entry?.paper != null) placeBeside(step) != null else fieldBeside(step) != null

    /** The field after the one being typed, or before it for a [step] of -1, on a page that is still in the document. */
    private fun fieldBeside(step: Int): FormField? {
        val state = _uiState.value
        val kept = state.pages.map { it.originalIndex }.toSet()
        val next = { field: FormField ->
            if (step > 0) state.form?.after(field.name) else state.form?.before(field.name)
        }
        return generateSequence(state.entry?.field) { next(it) }
            .drop(1)
            .firstOrNull { field -> field.widgets.any { !it.isHidden && it.page in kept } }
    }

    /** The same for the places for text on paper, with the place's page. */
    private fun placeBeside(step: Int): Pair<Int, PaperField>? {
        val state = _uiState.value
        val entry = state.entry ?: return null
        val places = state.pages.map { it.originalIndex }
            .flatMap { page -> state.paperFields(page).filterNot { it.isSquare }.map { page to it } }
        val here = places.indexOf(entry.widget.page to entry.paper)
        return if (here < 0) null else places.getOrNull(here + step)
    }

    private fun goToField(step: Int) {
        placeBeside(step)?.let { (page, place) ->
            closeEntry()
            openPaper(page, place)
            return
        }
        val next = fieldBeside(step)
        closeEntry()
        if (next != null) open(next, next.widgets.first { !it.isHidden })
    }

    private fun fill(field: FormField, value: String, look: TypedLook = TypedLook()) {
        val state = _uiState.value
        val isNew = state.form?.value(field.name, state.fieldValues) != value
        // Text that was in the file keeps its look until it is typed anew or given another.
        val isRestyled = value.isNotEmpty() && look != (state.fieldLooks[field.name] ?: TypedLook())
        if (isNew || isRestyled) session.edits.push(PdfEdit.FillField(field.name, value, look))
    }

    private fun sign(pageIndex: Int, widget: FormWidget) {
        if (_uiState.value.activeSignatureId == null) {
            _uiState.update {
                it.copy(tool = EditorTool.SIGNATURE, message = context.getString(R.string.pdf_form_sign_hint))
            }
        } else {
            placeSignature(pageIndex, widget.box.center)
        }
    }

    fun setMark(mark: FormMark?) = _uiState.update { it.copy(mark = mark) }

    /** Looks page [pageIndex] over for the places to fill in, once it is drawn, if the file doesn't name them. */
    fun findPaperFields(pageIndex: Int) {
        val state = _uiState.value
        val page = _pages.value[pageIndex] ?: return
        if (state.tool != EditorTool.FORM || !state.isPaper || pageIndex in searched) return
        searched += pageIndex
        val generation = renderGeneration.value
        viewModelScope.launch {
            val width = geometryOf(pageIndex).first
            val isRightToLeft = session.textSnapshot(pageIndex)?.takeUnless { it.isEmpty }?.isRightToLeft
            val sheet = withContext(Dispatchers.Default) { PaperForm(page, width).sheet(isRightToLeft) }
            if (generation != renderGeneration.value) {
                searched -= pageIndex
                // The page may be drawn anew already, with nothing left to ask for this again.
                findPaperFields(pageIndex)
                return@launch
            }
            _uiState.update { it.copy(paper = it.paper + (pageIndex to sheet)) }
        }
    }

    private fun paperStyle(
        page: Int,
        box: Rect,
        text: String,
        look: TypedLook,
        state: PageEditorUiState
    ): PaperStyle {
        val print = styleOf(page, box, text, look, PLAIN_TEXT)
        return PaperStyle(print, state.paper[page]?.isRightToLeft == true, look.sizePt != null) { part, size ->
            pageText.widthOf(print.face, part, size)
        }
    }

    /**
     * A tap on a form that is only paper: the place found there, or whatever a closer look at the finger
     * finds, or else the bare point. A square is marked and anything else opens for typing.
     */
    private fun tapPaper(pageIndex: Int, point: Offset) {
        val state = _uiState.value
        val fields = state.paperFields(pageIndex)
        val field = fields.firstOrNull { it.contains(point) }
            ?: _pages.value[pageIndex]?.let { PaperForm(it, geometryOf(pageIndex).first).fieldAt(point) }
            ?: fields.nearest(point).takeIf { state.mark == null }
        when {
            // A square is there to be ticked, whichever of the marks was used last.
            field?.isSquare == true -> mark(pageIndex, field, state.mark ?: FormMark.TICK)
            state.mark != null -> mark(pageIndex, freeSquare(point, state.markSizePt), state.mark)
            else -> {
                val isRightToLeft = state.paper[pageIndex]?.isRightToLeft == true
                val free = freePlace(point, geometryOf(pageIndex).first, state.markSizePt, isRightToLeft)
                openPaper(pageIndex, field ?: free)
            }
        }
    }

    private fun mark(pageIndex: Int, field: PaperField, mark: FormMark) {
        val isOn = _uiState.value.answer(pageIndex, field)?.value == mark.name
        putOnPaper(pageIndex, field, field.marked(pageIndex, mark, _uiState.value.textColor).takeUnless { isOn })
    }

    private fun openPaper(pageIndex: Int, place: PaperField) = _uiState.update { state ->
        val answer = state.answer(pageIndex, place)
        val widget = FormWidget(page = pageIndex, index = 0, box = place.box)
        val field = FormField(
            name = "$pageIndex ${place.box}",
            type = FormFieldType.TEXT,
            label = context.getString(R.string.tx_fmt_text),
            value = "",
            widgets = listOf(widget),
            maxLength = if (place.isComb) place.cells.size else 0,
            isComb = place.isComb,
            input = if (place.isTall) FormInput.MULTILINE else FormInput.TEXT
        )
        val look = answer?.look ?: state.typedLook
        val entry = FormEntry(field, widget, answer?.value.orEmpty(), look, paper = place, written = answer)
        state.copy(entry = entry.withLabel(state).withSize())
    }.also { readPrint(pageIndex, place.box) }

    /** Puts [answer] in place of the one [field] had; null leaves it empty. */
    private fun putOnPaper(pageIndex: Int, field: PaperField, answer: PdfEdit.PaperAnswer?) {
        if (_uiState.value.answer(pageIndex, field) == answer) return
        session.edits.replaceAll { edits ->
            edits.filterNot { it is PdfEdit.PaperAnswer && it.pageIndex == pageIndex && it.field == field } +
                listOfNotNull(answer)
        }
    }

    fun setColor(color: Color) = _uiState.update { it.copy(color = color) }

    fun setStrokeWidth(width: Float) = _uiState.update { it.copy(strokeWidthPt = width) }

    fun setShape(shape: ShapeKind) = _uiState.update { it.copy(shape = shape) }

    fun setLineStyle(style: LineStyle) = _uiState.update { it.copy(lineStyle = style) }

    fun setFont(font: OfficialFont) = _uiState.update { it.copy(font = font) }

    fun setTextSize(size: Float) = _uiState.update {
        if (it.tool == EditorTool.FORM) it.copy(markSizePt = size) else it.copy(textSizePt = size)
    }

    fun setTextColor(color: Color) = _uiState.update { it.copy(textColor = color) }

    fun undo() = session.edits.undo()

    fun redo() = session.edits.redo()

    fun addInk(pageIndex: Int, points: List<Offset>) {
        if (points.size < 2) return
        val state = _uiState.value
        session.edits.push(
            PdfEdit.Ink(
                pageIndex = pageIndex,
                strokes = listOf(
                    InkStroke(points, state.color, state.strokeWidthPt, translucent = false)
                )
            )
        )
    }

    /** Snaps to the text layer when available; image-only pages use a free-form band. */
    fun markText(pageIndex: Int, from: Offset, to: Offset) {
        val tool = _uiState.value.tool ?: return
        val snapshot = _snapshots.value[pageIndex]
        val quads = snapshot
            ?.rangeBetween(from, to)
            ?.let { snapshot.quads(it) }
            ?.takeIf { it.isNotEmpty() }
            ?: listOf(freeFormBand(from, to))

        val state = _uiState.value
        session.edits.push(
            when (tool) {
                EditorTool.UNDERLINE -> PdfEdit.Underline(
                    pageIndex,
                    quads,
                    state.color,
                    state.lineStyle
                )
                else -> PdfEdit.Highlight(pageIndex, quads, state.color)
            }
        )
    }

    fun addTextBox(pageIndex: Int, box: Rect, text: String) {
        if (text.isBlank()) return
        val state = _uiState.value
        session.edits.push(
            PdfEdit.TextBox(pageIndex, box, text, state.font.face, state.textSizePt, state.textColor)
        )
    }

    fun addShape(pageIndex: Int, box: Rect) {
        val state = _uiState.value
        if (box.width < MIN_SHAPE_PT && box.height < MIN_SHAPE_PT) return
        session.edits.push(
            PdfEdit.Shape(
                pageIndex = pageIndex,
                kind = state.shape,
                box = box,
                strokeColor = state.color,
                fillColor = null,
                strokeWidthPt = state.strokeWidthPt
            )
        )
    }

    fun placeSignature(pageIndex: Int, at: Offset) {
        val state = _uiState.value
        val signature = state.signatures.firstOrNull { it.id == state.activeSignatureId }
        if (signature == null) {
            _uiState.update { it.copy(message = context.getString(R.string.pe_pick_signature_first)) }
            return
        }
        val ratio = signature.aspectRatio.coerceAtLeast(0.1f)
        val field = state.form?.at(pageIndex, at)?.takeIf { it.first.type == FormFieldType.SIGNATURE }?.second?.box
        val width = field?.let { min(it.width, it.height * ratio) } ?: SIGNATURE_WIDTH_PT
        val height = width / ratio
        val centre = field?.center ?: at
        session.edits.push(
            PdfEdit.Stamp(
                pageIndex = pageIndex,
                box = Rect(centre - Offset(width / 2f, height / 2f), Size(width, height)),
                imageId = signature.id
            )
        )
    }

    fun eraseAt(pageIndex: Int, point: Offset) {
        val radius = _uiState.value.eraserRadiusPt
        session.edits.replaceAll { edits ->
            var wiped = false
            val next = mutableListOf<PdfEdit>()
            edits.forEach { edit ->
                val marking = edit as? PdfEdit.Marking
                if (marking == null || marking.pageIndex != pageIndex) {
                    next += edit
                    return@forEach
                }
                val survivors = marking.eraseWith(point, radius)
                if (survivors == null) {
                    next += edit
                } else {
                    wiped = true
                    next += survivors
                }
            }
            if (wiped) next else edits
        }
    }

    fun beginErase() = session.edits.beginGesture()

    fun endErase() = session.edits.endGesture()

    /** Adds an opaque overlay; this hides content but does not redact the underlying PDF text. */
    fun addWhiteout(pageIndex: Int, points: List<Offset>) {
        if (points.isEmpty()) return
        val state = _uiState.value
        session.edits.push(
            PdfEdit.Ink(
                pageIndex = pageIndex,
                strokes = listOf(
                    InkStroke(
                        points = points,
                        color = state.whiteoutColor,
                        widthPt = state.whiteoutWidthPt
                    )
                )
            )
        )
    }

    fun setEraserRadius(radiusPt: Float) = _uiState.update { it.copy(eraserRadiusPt = radiusPt) }

    fun setWhiteoutColor(color: Color) = _uiState.update { it.copy(whiteoutColor = color) }

    fun setWhiteoutWidth(widthPt: Float) = _uiState.update { it.copy(whiteoutWidthPt = widthPt) }

    fun prepareRetype(pageIndex: Int, point: Offset): TextEditTarget? {
        val snapshot = _snapshots.value[pageIndex] ?: return null
        val selection = snapshot.lineSelectionAt(point, RETYPE_TOLERANCE_PT) ?: return null
        return replaceTarget(pageIndex, selection)
    }

    fun prepareRetypeRange(pageIndex: Int, from: Offset, to: Offset): TextEditTarget? {
        val snapshot = _snapshots.value[pageIndex] ?: return null
        val selection = snapshot.selectionBetween(from, to) ?: return null
        return replaceTarget(pageIndex, selection)
    }

    /** Adds text at the tapped baseline. PDF text does not reflow existing content. */
    fun prepareInsert(pageIndex: Int, point: Offset): TextEditTarget? {
        val snapshot = _snapshots.value[pageIndex] ?: return null
        val line = snapshot.lineSelectionAt(point, INSERT_TOLERANCE_PT) ?: return null
        val (pageWidth, _) = geometryOf(pageIndex)

        val detected = detect(line)
        return TextEditTarget(
            pageIndex = pageIndex,
            kind = TextEditKind.INSERT,
            cover = null,
            coverColor = Color.Transparent,
            box = TextFit.runToMargin(point.x, line.bounds.top, line.bounds.bottom, pageWidth),
            baselinePt = line.baselinePt,
            original = "",
            font = detected.font,
            sizePt = detected.sizePt,
            fontDetected = detected.isConfident
        )
    }

    private fun replaceTarget(pageIndex: Int, selection: TextSelection): TextEditTarget {
        val cover = selection.bounds.inflate(COVER_PADDING_PT)
        val (pageWidth, _) = geometryOf(pageIndex)
        val detected = detect(selection)
        return TextEditTarget(
            pageIndex = pageIndex,
            kind = TextEditKind.REPLACE,
            cover = cover,
            coverColor = paperColorAround(pageIndex, cover),
            // Allow replacements to extend to the margin without reflowing the next line.
            box = TextFit.runToMargin(cover.left, cover.top, cover.bottom, pageWidth),
            baselinePt = selection.baselinePt,
            original = selection.text,
            font = detected.font,
            sizePt = detected.sizePt,
            fontDetected = detected.isConfident
        )
    }

    private fun detect(selection: TextSelection): DetectedFont = fontMatcher.detect(
        text = selection.text,
        // Multi-line bounds describe the column, not the selected text width.
        measuredWidthPt = if (selection.quads.size == 1) selection.bounds.width else 0f,
        reportedSizePt = selection.fontSizePt
    )

    fun applyTextEdit(
        target: TextEditTarget,
        text: String,
        font: OfficialFont,
        sizePt: Float
    ) {
        if (text.isBlank()) return
        val color = _uiState.value.textColor
        session.edits.push(
            when (target.kind) {
                TextEditKind.REPLACE -> PdfEdit.ReplaceText(
                    pageIndex = target.pageIndex,
                    cover = target.cover ?: target.box,
                    coverColor = target.coverColor,
                    replacement = text,
                    font = font,
                    sizePt = sizePt,
                    color = color,
                    baselinePt = target.baselinePt,
                    textBox = target.box
                )
                TextEditKind.INSERT -> PdfEdit.TextBox(
                    pageIndex = target.pageIndex,
                    box = target.box,
                    text = text,
                    face = font.face,
                    sizePt = sizePt,
                    color = color,
                    baselinePt = target.baselinePt
                )
            }
        )
    }

    fun previewSelection(pageIndex: Int, from: Offset, to: Offset) {
        val quads = _snapshots.value[pageIndex]?.selectionBetween(from, to)?.quads.orEmpty()
        // Avoid recomposition when word snapping leaves the selection unchanged.
        val current = _uiState.value
        if (current.selectionPage == pageIndex && current.selectionQuads == quads) return
        _uiState.update { it.copy(selectionPage = pageIndex, selectionQuads = quads) }
    }

    fun clearSelectionPreview() =
        _uiState.update { it.copy(selectionPage = null, selectionQuads = emptyList()) }

    fun selectSignature(id: String?) {
        _uiState.update { it.copy(activeSignatureId = id) }
        if (id == null) return
        viewModelScope.launch {
            signatureStore.bitmapFor(id)?.let { session.registerStamp(id, it) }
        }
    }

    fun captureSignature(source: Bitmap, label: String) {
        viewModelScope.launch {
            val ink = signatureExtractor.extract(source)
            if (ink == null) {
                _uiState.update { it.copy(message = context.getString(R.string.pe_no_signature_on_page)) }
                return@launch
            }
            storeSignature(ink, label)
        }
    }

    /** A typed signature is already clean ink on transparency, so it skips the extractor. */
    fun saveTypedSignature(ink: Bitmap, label: String) {
        viewModelScope.launch { storeSignature(ink, label) }
    }

    private suspend fun storeSignature(ink: Bitmap, label: String) {
        val stored = signatureStore.save(ink, label)
        if (stored == null) {
            _uiState.update { it.copy(message = context.getString(R.string.pe_signature_save_failed)) }
        } else {
            session.registerStamp(stored.id, ink)
            _uiState.update { it.copy(activeSignatureId = stored.id) }
        }
    }

    fun deleteSignature(id: String) {
        viewModelScope.launch {
            signatureStore.delete(id)
            _uiState.update {
                it.copy(activeSignatureId = it.activeSignatureId.takeIf { active -> active != id })
            }
        }
    }

    fun consumeMessage() = _uiState.update { it.copy(message = null) }

    /** Samples the rendered page to match the replacement cover to its paper color. */
    private fun paperColorAround(pageIndex: Int, cover: Rect): Color {
        val bitmap = _pages.value[pageIndex] ?: return Color.White
        val (widthPt, _) = geometryOf(pageIndex)
        val scale = bitmap.width / widthPt.coerceAtLeast(1f)

        val left = (cover.left * scale).roundToInt().coerceIn(0, bitmap.width - 1)
        val right = (cover.right * scale).roundToInt().coerceIn(left + 1, bitmap.width)
        val bandHeight = max(1, (COVER_PADDING_PT * scale).roundToInt())
        val top = ((cover.top * scale).roundToInt() - bandHeight).coerceAtLeast(0)
        val bottom = (top + bandHeight).coerceAtMost(bitmap.height)
        if (bottom <= top) return Color.White

        var red = 0L
        var green = 0L
        var blue = 0L
        var count = 0L
        val step = max(1, (right - left) / SAMPLE_COLUMNS)
        var x = left
        while (x < right) {
            for (y in top until bottom) {
                val pixel = bitmap[x, y]
                red += pixel.red
                green += pixel.green
                blue += pixel.blue
                count++
            }
            x += step
        }
        if (count == 0L) return Color.White
        return Color(
            (red / count).toInt(),
            (green / count).toInt(),
            (blue / count).toInt()
        )
    }

    private fun freeFormBand(from: Offset, to: Offset): Rect {
        val halfHeight = max(abs(to.y - from.y) / 2f, MIN_BAND_HALF_HEIGHT_PT)
        val centre = (from.y + to.y) / 2f
        return Rect(
            min(from.x, to.x),
            centre - halfHeight,
            max(from.x, to.x),
            centre + halfHeight
        )
    }

    private companion object {
        const val PAGE_WIDTH_PX = 1200
        const val SIGNATURE_WIDTH_PT = 150f
        const val MIN_SHAPE_PT = 6f
        const val MIN_BAND_HALF_HEIGHT_PT = 6f
        const val RETYPE_TOLERANCE_PT = 14f
        const val INSERT_TOLERANCE_PT = 20f
        const val COVER_PADDING_PT = 1.5f
        const val SAMPLE_COLUMNS = 24
    }
}

private val FormField.decimalSign: Char
    get() = when (val format = format) {
        is FormFormat.Number -> format.separators.decimal
        is FormFormat.Percent -> format.separators.decimal
        else -> '.'
    }

val WhiteoutPalette: List<Color> = listOf(
    Color(0xFFFFFFFF),
    Color(0xFFFAF7F0),
    Color(0xFFF1F1F1),
    Color(0xFFE0E0E0),
    Color(0xFF212121)
)

val InkPalette: List<Color> = listOf(
    Color(0xFFE53935),
    Color(0xFFFB8C00),
    Color(0xFFFDD835),
    Color(0xFF43A047),
    Color(0xFF1E88E5),
    Color(0xFF8E24AA),
    Color(0xFF212121)
)

val TextPalette: List<Color> = listOf(
    Color(0xFF000000),
    Color(0xFF3A3A3A),
    Color(0xFF1A3E7A),
    Color(0xFFB00020),
    Color(0xFF1E88E5),
    Color(0xFF43A047)
)

/** For a page with nothing printed on it to go by: the size official forms set their own fields in. */
private val PLAIN_TEXT = FormTextStyle(PrintFace(), 10f, FormField.BLACK)

/** A4 in points, for a page whose geometry has not been read yet. */
private const val A4_WIDTH_PT = 595f
private const val A4_HEIGHT_PT = 842f

/** How far beside a field its label is looked for. */
private const val LABEL_REACH_PT = 160f

/** The room kept for a label on a scan, about two words of small print. */
private const val SCAN_LABEL_PT = 90f
