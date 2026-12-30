/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
@file:OptIn(ExperimentalMaterial3Api::class)

package com.skeler.scanely.ui.pdfeditor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Approval
import androidx.compose.material.icons.rounded.AutoFixNormal
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FormatColorReset
import androidx.compose.material.icons.rounded.FormatUnderlined
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.Highlight
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PostAdd
import androidx.compose.material.icons.rounded.Rectangle
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.skeler.scanely.R
import com.skeler.scanely.core.pdfeditor.form.FormMark
import com.skeler.scanely.core.pdfeditor.model.InkStroke
import com.skeler.scanely.core.pdfeditor.model.LineStyle
import com.skeler.scanely.core.pdfeditor.model.OfficialFont
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import com.skeler.scanely.core.pdfeditor.model.ShapeKind
import com.skeler.scanely.core.pdfeditor.signature.SignatureExtractor
import com.skeler.scanely.navigation.Destination
import com.skeler.scanely.navigation.LocalNavigator
import com.skeler.scanely.ui.components.PaywallSheet
import com.skeler.scanely.ui.components.rememberGalleryPicker
import com.skeler.scanely.ui.components.rememberStorageAccess
import com.skeler.scanely.ui.scan.Handoff
import com.skeler.scanely.ui.scan.ScanHandBackViewModel
import com.skeler.scanely.ui.theme.GestureDefaults
import com.skeler.scanely.ui.viewmodel.PaywallViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The page canvas.
 *
 * The tool stays armed after it is chosen: arming the highlighter once and dragging across twenty
 * lines is the whole point, and every editor that disarms after each mark turns that into forty
 * taps. Colour and width live in a strip above the rail rather than behind a dialog for the same
 * reason.
 */
@Composable
fun PageEditorScreen(startIndex: Int) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val activity = LocalActivity.current as ComponentActivity
    val navigator = LocalNavigator.current
    val vm: PageEditorViewModel = hiltViewModel(activity)
    DisposableEffect(vm) {
        onDispose {
            vm.closeEntry()
            vm.clearRenderedPages()
        }
    }
    val studioVm: PdfStudioViewModel = hiltViewModel(activity)
    val stampVm: StampViewModel = hiltViewModel(activity)
    val stamps by stampVm.uiState.collectAsState()
    val withStorageAccess = rememberStorageAccess()
    val state by vm.uiState.collectAsState()
    val bitmaps by vm.pages.collectAsState()
    val generation by vm.renderGeneration.collectAsState()
    val scope = rememberCoroutineScope()

    val snackbarHostState = remember { SnackbarHostState() }
    var pendingText by remember { mutableStateOf<Offset?>(null) }
    var askHowToSave by remember { mutableStateOf(false) }
    var showPaywall by remember { mutableStateOf(false) }
    var showTypedSignature by remember { mutableStateOf(false) }
    var pendingTextEdit by remember { mutableStateOf<TextEditTarget?>(null) }

    fun noTextHere() {
        scope.launch {
            snackbarHostState.showSnackbar(resources.getString(R.string.pe_no_selectable_text))
        }
    }

    val pageCount = state.pages.size
    val pagerState = rememberPagerState(
        initialPage = startIndex.coerceIn(0, max(0, pageCount - 1)),
        pageCount = { pageCount }
    )

    // The pages arrive a frame after the pager is created, so the start page is applied once
    // they do rather than being coerced to zero against an empty pager.
    LaunchedEffect(pageCount) {
        if (pageCount > 0 && pagerState.currentPage != startIndex) {
            pagerState.scrollToPage(startIndex.coerceIn(0, pageCount - 1))
        }
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.showSnackbar(it)
            vm.consumeMessage()
        }
    }

    LaunchedEffect(stamps.message) {
        stamps.message?.let {
            snackbarHostState.showSnackbar(it)
            stampVm.consumeMessage()
        }
    }
    LaunchedEffect(state.tool) { stampVm.deselect() }
    val pickStamp = rememberGalleryPicker { uri -> uri?.let(stampVm::import) }
    // The middle of what is in sight of each page, where a new stamp goes.
    val middles = remember { mutableMapOf<Int, () -> Offset>() }
    fun onShownPage(put: (StudioPage, Offset) -> Unit) {
        val page = state.pages.getOrNull(pagerState.currentPage) ?: return
        put(page, middles[page.originalIndex]?.invoke() ?: Offset(page.widthPt / 2, page.heightPt / 2))
    }

    // Next can lead to a field on another page.
    val entry = state.entry
    LaunchedEffect(entry?.widget) {
        val page = state.pages.indexOfFirst { it.originalIndex == entry?.widget?.page }
        if (page >= 0 && page != pagerState.currentPage) pagerState.animateScrollToPage(page)
    }
    val closeUp = remember { FormCloseUp() }
    LaunchedEffect(entry) { if (entry != null) closeUp.isKept = true }
    fun finishTyping() {
        vm.closeEntry()
        closeUp.isKept = false
    }
    BackHandler(enabled = entry != null, onBack = ::finishTyping)
    val isLow = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < LOW_SCREEN
    // The bar above the page makes room for it while the keyboard takes most of a low screen.
    val isRaised = isLow && entry != null
    if (isRaised) StatusBarHidden(activity)
    var barHeight by remember { mutableIntStateOf(0) }
    var toolsHeight by remember { mutableIntStateOf(0) }

    // The signature comes back from Scanly's own scanner as one cropped page.
    val handBack: ScanHandBackViewModel = hiltViewModel(activity)
    LaunchedEffect(handBack) {
        handBack.pending.collect {
            val page = handBack.take(Handoff.SIGNATURE)?.firstOrNull() ?: return@collect
            decodeBitmap(context, page)?.let { vm.captureSignature(it, resources.getString(R.string.pe_signature)) }
        }
    }

    fun captureSignature() {
        navigator.go(Destination.ScanCamera(handoff = Handoff.SIGNATURE, maxPages = 1))
    }

    fun saveForm(lock: Boolean) = withStorageAccess {
        scope.launch {
            vm.matchPrint()
            navigator.back()
            studioVm.saveForm(lock)
        }
    }

    Scaffold(
        topBar = {
            if (!isRaised) {
                TopAppBar(
                    modifier = Modifier.onSizeChanged { barHeight = it.height },
                    title = {
                        Text(
                            text = stringResource(
                                R.string.pdf_stamp_numbers_format_page_of,
                                pagerState.currentPage + 1,
                                pageCount.coerceAtLeast(1)
                            ),
                            style = MaterialTheme.typography.titleMedium
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { navigator.back() }) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.pdf_tools_back)
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = vm::undo, enabled = state.canUndo) {
                            Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = stringResource(R.string.pe_undo))
                        }
                        IconButton(onClick = vm::redo, enabled = state.canRedo) {
                            Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = stringResource(R.string.pe_redo))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            }
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.onSizeChanged { toolsHeight = it.height }
            ) {
                Column {
                    ToolOptionStrip(
                        state = state,
                        isSearching = state.pages.getOrNull(pagerState.currentPage)
                            ?.let { state.isSearching(it.originalIndex) } == true,
                        onColor = vm::setColor,
                        onWidth = vm::setStrokeWidth,
                        onEraserRadius = vm::setEraserRadius,
                        onWhiteoutColor = vm::setWhiteoutColor,
                        onWhiteoutWidth = vm::setWhiteoutWidth,
                        onShape = vm::setShape,
                        onLineStyle = vm::setLineStyle,
                        onFont = vm::setFont,
                        onTextSize = vm::setTextSize,
                        onTextColor = vm::setTextColor,
                        onSignature = vm::selectSignature,
                        onCaptureSignature = ::captureSignature,
                        onTypeSignature = { showTypedSignature = true },
                        onDeleteSignature = vm::deleteSignature,
                        stamps = stamps,
                        onImportStamp = pickStamp,
                        onStamp = { id -> onShownPage { page, middle -> stampVm.place(id, page, middle) } },
                        onDeleteStamp = stampVm::delete,
                        onMark = vm::setMark,
                        // Paper has no fields that could stay editable, so there is nothing to ask.
                        onSaveForm = { if (state.isPaper) saveForm(lock = false) else askHowToSave = true },
                        canGoBack = pagerState.currentPage > 0,
                        canGoForward = pagerState.currentPage < pageCount - 1,
                        onPrevious = {
                            scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                        },
                        onNext = {
                            scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                        }
                    )
                    ToolRail(
                        armed = state.tool,
                        isPro = state.isPro,
                        onSelect = vm::selectTool,
                        onLocked = { showPaywall = true }
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        if (pageCount == 0) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        val topPadding = with(LocalDensity.current) { padding.calculateTopPadding().toPx() }
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            // A drag tool owns single-finger drags, so paging moves to the arrows in the strip
            // above the rail rather than fighting the stroke for the same gesture.
            userScrollEnabled = state.tool?.isDragTool != true,
            pageSpacing = 8.dp
        ) { position ->
            val page = state.pages.getOrNull(position) ?: return@HorizontalPager
            LaunchedEffect(page.originalIndex, bitmaps[page.originalIndex], generation) {
                vm.requestPage(page.originalIndex)
            }
            LaunchedEffect(page.originalIndex, bitmaps[page.originalIndex], state.tool) {
                vm.findPaperFields(page.originalIndex)
            }

            PageSurface(
                page = page,
                bitmap = bitmaps[page.originalIndex],
                markings = state.shownMarkings(page.originalIndex),
                selectionQuads = if (state.selectionPage == page.originalIndex) {
                    state.selectionQuads
                } else {
                    emptyList()
                },
                fields = state.fieldBoxes(page.originalIndex),
                isSearching = state.isSearching(page.originalIndex),
                closeUp = closeUp,
                raise = if (isRaised) barHeight - topPadding else 0f,
                isShown = { pagerState.currentPage == position },
                tool = state.tool,
                color = state.color,
                strokeWidthPt = state.strokeWidthPt,
                eraserRadiusPt = state.eraserRadiusPt,
                whiteoutColor = state.whiteoutColor,
                whiteoutWidthPt = state.whiteoutWidthPt,
                shape = state.shape,
                pictureOf = vm::stamp,
                selectedStamp = stamps.selected?.takeIf { state.tool?.movesStamps == true }?.let { key ->
                    state.markings[page.originalIndex].orEmpty()
                        .firstNotNullOfOrNull { marking -> (marking as? PdfEdit.Stamp)?.takeIf { it.key == key } }
                },
                stampDrag = StampDrag(
                    holds = stampVm::holds,
                    onStart = stampVm::startDrag,
                    onMove = stampVm::drag,
                    onEnd = stampVm::endDrag
                ),
                onMiddle = { middles[page.originalIndex] = it },
                onInk = { points -> vm.addInk(page.originalIndex, points) },
                onTextMark = { from, to -> vm.markText(page.originalIndex, from, to) },
                onShape = { box -> vm.addShape(page.originalIndex, box) },
                onWhiteout = { points -> vm.addWhiteout(page.originalIndex, points) },
                onEraseStart = vm::beginErase,
                onErase = { point -> vm.eraseAt(page.originalIndex, point) },
                onEraseEnd = vm::endErase,
                onSelectionDrag = { from, to ->
                    vm.previewSelection(page.originalIndex, from, to)
                },
                onSelectionEnd = { from, to ->
                    vm.clearSelectionPreview()
                    val target = vm.prepareRetypeRange(page.originalIndex, from, to)
                    if (target == null) noTextHere() else pendingTextEdit = target
                },
                onTap = { point, touch ->
                    when (state.tool) {
                        EditorTool.TEXT -> pendingText = point
                        EditorTool.FORM -> vm.tapField(page.originalIndex, point)
                        EditorTool.ERASER -> vm.eraseAt(page.originalIndex, point)
                        EditorTool.WHITEOUT -> vm.addWhiteout(page.originalIndex, listOf(point))
                        EditorTool.SIGNATURE ->
                            if (!stampVm.tap(touch)) vm.placeSignature(page.originalIndex, point)
                        EditorTool.STAMP -> stampVm.tap(touch)
                        EditorTool.RETYPE -> {
                            val target = vm.prepareRetype(page.originalIndex, point)
                            if (target == null) noTextHere() else pendingTextEdit = target
                        }
                        EditorTool.INSERT -> {
                            val target = vm.prepareInsert(page.originalIndex, point)
                            if (target == null) noTextHere() else pendingTextEdit = target
                        }
                        null -> vm.tapField(page.originalIndex, point)
                        else -> Unit
                    }
                }
            )
        }
    }

    // Over the tools and not in their place: the page would be laid out anew with every step of the keyboard.
    if (entry != null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier
                    .heightIn(min = with(LocalDensity.current) { toolsHeight.toDp() })
                    .onSizeChanged { closeUp.onCover(it.height - toolsHeight) }
            ) {
                FormEntryPanel(
                    entry = entry,
                    hasPrevious = vm.hasPreviousField,
                    hasNext = vm.hasNextField,
                    isLow = isLow,
                    onDraft = vm::setDraft,
                    onLook = vm::setLook,
                    onPrevious = vm::openPreviousField,
                    onNext = vm::openNextField,
                    onDone = ::finishTyping
                )
            }
        }
    }

    stamps.import?.let { import ->
        StampImportDialog(
            import = import,
            onAdd = { isPaperRemoved ->
                onShownPage { page, middle -> stampVm.finishImport(isPaperRemoved, page, middle) }
            },
            onDismiss = stampVm::cancelImport
        )
    }

    if (askHowToSave) {
        SaveFormDialog(
            missing = state.missingFields.size,
            canStayEditable = state.canUndo,
            onSave = { lock ->
                askHowToSave = false
                saveForm(lock)
            },
            onDismiss = { askHowToSave = false }
        )
    }

    pendingText?.let { at ->
        val page = state.pages.getOrNull(pagerState.currentPage)
        TextEntryDialog(
            title = stringResource(R.string.pe_add_text),
            initial = "",
            confirmLabel = stringResource(R.string.pe_add),
            onConfirm = { text ->
                pendingText = null
                if (page != null) {
                    vm.addTextBox(
                        page.originalIndex,
                        Rect(
                            at.x,
                            at.y,
                            min(at.x + TEXT_BOX_WIDTH_PT, page.widthPt),
                            at.y + state.textSizePt * TEXT_BOX_LINES
                        ),
                        text
                    )
                }
            },
            onDismiss = { pendingText = null }
        )
    }

    if (showTypedSignature) {
        TypedSignatureDialog(
            onDismiss = { showTypedSignature = false },
            onSave = { bitmap, label ->
                showTypedSignature = false
                vm.saveTypedSignature(bitmap, label)
            }
        )
    }

    if (showPaywall) {
        val paywallViewModel: PaywallViewModel = hiltViewModel(activity)
        PaywallSheet(
            viewModel = paywallViewModel,
            onDismiss = { showPaywall = false },
            reason = stringResource(R.string.pe_paywall_reason_text),
            isFeatureLock = true
        )
    }

    pendingTextEdit?.let { target ->
        TextStyleDialog(
            target = target,
            onConfirm = { text, font, sizePt ->
                pendingTextEdit = null
                vm.applyTextEdit(target, text, font, sizePt)
            },
            onDismiss = { pendingTextEdit = null }
        )
    }
}

/**
 * Types the replacement or the insertion, with the style Scanly worked out already filled in.
 *
 * The font and size are editable rather than fixed because the detection is an inference from
 * glyph widths, not a font name read out of the file — right nearly always, and when it isn't, the
 * person looking at the page can see that faster than any heuristic can.
 */
@Composable
private fun TextStyleDialog(
    target: TextEditTarget,
    onConfirm: (String, OfficialFont, Float) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember { mutableStateOf(target.original) }
    var font by remember { mutableStateOf(target.font) }
    var sizePt by remember { mutableFloatStateOf(target.sizePt) }

    val isReplace = target.kind == TextEditKind.REPLACE

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (isReplace) stringResource(R.string.pe_replace_text) else stringResource(R.string.pe_insert_text))
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = if (target.fontDetected) {
                        stringResource(R.string.pe_matched_font, font.displayName, sizePt.roundToInt())
                    } else {
                        stringResource(R.string.pe_font_match_few_chars)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = {
                        Text(
                            if (isReplace) {
                                stringResource(R.string.pe_replacement)
                            } else {
                                stringResource(R.string.pe_text_to_add)
                            }
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 6
                )

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OfficialFont.entries.forEach { candidate ->
                        FilterChip(
                            selected = candidate == font,
                            onClick = { font = candidate },
                            label = { Text(candidate.displayName) }
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))
                SizeStepper(sizePt) { sizePt = it }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (isReplace) {
                        stringResource(R.string.pe_replace_explainer)
                    } else {
                        stringResource(R.string.pe_insert_explainer)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text, font, sizePt) },
                enabled = text.isNotBlank()
            ) {
                Text(if (isReplace) stringResource(R.string.pe_replace) else stringResource(R.string.pe_insert))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.chat_cancel)) } }
    )
}

/** The clock and the battery would stand on the page once the bar under them is gone. */
@Composable
private fun StatusBarHidden(activity: ComponentActivity) = DisposableEffect(activity) {
    val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
    bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    bars.hide(WindowInsetsCompat.Type.statusBars())
    onDispose { bars.show(WindowInsetsCompat.Type.statusBars()) }
}

private val EditorTool.isDragTool: Boolean
    get() = this == EditorTool.INK ||
        this == EditorTool.HIGHLIGHT ||
        this == EditorTool.UNDERLINE ||
        this == EditorTool.SHAPE ||
        this == EditorTool.ERASER ||
        this == EditorTool.WHITEOUT ||
        this == EditorTool.RETYPE

@Composable
private fun PageSurface(
    page: StudioPage,
    bitmap: Bitmap?,
    markings: List<PdfEdit.Marking>,
    selectionQuads: List<Rect>,
    fields: List<FieldBox>,
    isSearching: Boolean,
    closeUp: FormCloseUp,
    raise: Float,
    isShown: () -> Boolean,
    tool: EditorTool?,
    color: Color,
    strokeWidthPt: Float,
    eraserRadiusPt: Float,
    whiteoutColor: Color,
    whiteoutWidthPt: Float,
    shape: ShapeKind,
    pictureOf: (String) -> Bitmap?,
    selectedStamp: PdfEdit.Stamp?,
    stampDrag: StampDrag,
    onMiddle: (() -> Offset) -> Unit,
    onInk: (List<Offset>) -> Unit,
    onTextMark: (Offset, Offset) -> Unit,
    onShape: (Rect) -> Unit,
    onWhiteout: (List<Offset>) -> Unit,
    onEraseStart: () -> Unit,
    onErase: (Offset) -> Unit,
    onEraseEnd: () -> Unit,
    onSelectionDrag: (Offset, Offset) -> Unit,
    onSelectionEnd: (Offset, Offset) -> Unit,
    onTap: (Offset, StampTouch) -> Unit
) {
    val scope = rememberCoroutineScope()
    val decay = rememberSplineBasedDecay<Float>()
    val viewport = remember(page.originalIndex) { PageViewport(scope, decay, MAX_ZOOM) }
    val context = LocalContext.current
    val live = remember(page.originalIndex) { mutableStateListOf<Offset>() }

    val painter = rememberPagePainter(pictureOf)
    val handles = rememberStampHandles()
    val density = LocalDensity.current

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
    ) {
        // Zoom and pan stay out of this: they are read where the page is drawn and touched, so a
        // pinch frame redraws without recomposing.
        val base = PageProjection(
            containerSize = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()),
            pageWidthPt = page.widthPt,
            pageHeightPt = page.heightPt,
            rotation = page.rotation,
            raise = raise
        )
        val active = fields.firstOrNull { it.isActive }
        val currentBase by rememberUpdatedState(base)
        val currentActive by rememberUpdatedState(active)
        fun held() = currentBase.copy(
            covered = if (currentActive == null) 0f else closeUp.coverOf(currentBase.containerSize.height)
        )
        fun current() = viewport.projection(currentBase)
        fun touch(at: Offset) = with(density) {
            val shown = current()
            StampTouch(
                page = page.originalIndex,
                point = shown.toPage(at),
                outPt = HANDLE_OUT.toPx() / shown.scale,
                reachPt = HANDLE_REACH.toPx() / shown.scale
            )
        }
        SideEffect { onMiddle { current().run { clamped(containerSize.center) } } }

        if (bitmap == null) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
            return@BoxWithConstraints
        }

        val isOnScreen by rememberUpdatedState(isShown)
        LaunchedEffect(viewport) {
            var isClose = false
            var isNew = true
            snapshotFlow { Triple(held(), currentActive, closeUp.isKept) }.collect { (held, field, isKept) ->
                // A page that Next leads to arrives already zoomed.
                val isAnimated = !isNew && isOnScreen()
                isNew = false
                val target = when {
                    field != null -> {
                        val largest = min(MAX_ZOOM, with(density) { READING_SCALE.toPx() } / held.fitScale)
                        viewport.goal(held).closeUpOn(field.view, field.isRightToLeft, largest)
                    }
                    !isClose -> return@collect
                    isKept -> viewport.goal(held).settled()
                    else -> held
                }
                isClose = field != null || isKept
                viewport.goTo(target, isAnimated)
            }
        }
        val fieldTint = MaterialTheme.colorScheme.primary
        val missingTint = MaterialTheme.colorScheme.error

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(page.originalIndex, tool) {
                    pageGestures(
                        isDrawing = {
                            tool?.isDragTool == true || tool?.movesStamps == true && stampDrag.holds(touch(it))
                        },
                        onStrokeStart = onStrokeStart@{
                            if (tool?.movesStamps == true) {
                                stampDrag.onStart(touch(it))
                                return@onStrokeStart
                            }
                            live.clear()
                            val point = current().clamped(it)
                            live += point
                            if (tool == EditorTool.ERASER) {
                                onEraseStart()
                                onErase(point)
                            }
                        },
                        onStrokeMove = onStrokeMove@{
                            if (tool?.movesStamps == true) {
                                stampDrag.onMove(current().toPage(it))
                                return@onStrokeMove
                            }
                            val point = current().clamped(it)
                            live += point
                            if (tool == EditorTool.ERASER) onErase(point)
                            if (tool == EditorTool.RETYPE && live.size >= 2) {
                                onSelectionDrag(live.first(), point)
                            }
                        },
                        onStrokeEnd = {
                            when (tool) {
                                EditorTool.INK -> onInk(live.toList())
                                EditorTool.HIGHLIGHT, EditorTool.UNDERLINE ->
                                    if (live.size >= 2) onTextMark(live.first(), live.last())
                                EditorTool.SHAPE ->
                                    if (live.size >= 2) {
                                        onShape(boxOf(live.first(), live.last()))
                                    }
                                EditorTool.WHITEOUT -> onWhiteout(live.toList())
                                EditorTool.ERASER -> onEraseEnd()
                                EditorTool.RETYPE ->
                                    if (live.size >= 2) onSelectionEnd(live.first(), live.last())
                                EditorTool.STAMP, EditorTool.SIGNATURE -> stampDrag.onEnd()
                                else -> Unit
                            }
                            live.clear()
                        },
                        // Clamped like a stroke: a tap in the grey beside the page would otherwise
                        // place text at negative coordinates, off the page and out of sight.
                        onTap = { onTap(current().clamped(it), touch(it)) },
                        transform = PageTransform(
                            canDrag = {
                                (tool == EditorTool.FORM || tool?.movesStamps == true) && viewport.canDrag(held(), it)
                            },
                            onStart = { viewport.start(held()) },
                            onTransform = { centroid, panChange, zoomChange, time ->
                                viewport.transform(held(), centroid, panChange, zoomChange, time)
                            },
                            onEnd = { viewport.release(held(), GestureDefaults.reducedMotion(context)) }
                        )
                    )
                }
        ) {
            val shown = viewport.projection(base)
            withPage(shown) {
                drawPagePicture(bitmap, page.widthPt, page.heightPt)
                fields.forEach { drawFieldBox(it, fieldTint, missingTint) }
                markings.forEach { drawMarking(it, painter, shown.scale) }
                selectionQuads.forEach {
                    drawRect(SELECTION_TINT, it.topLeft, it.size)
                }
                if (live.isNotEmpty()) {
                    drawLivePreview(
                        points = live.toList(),
                        tool = tool,
                        color = color,
                        strokeWidthPt = strokeWidthPt,
                        eraserRadiusPt = eraserRadiusPt,
                        whiteoutColor = whiteoutColor,
                        whiteoutWidthPt = whiteoutWidthPt,
                        shape = shape
                    )
                }
            }
            if (selectedStamp != null) with(handles) { draw(selectedStamp, shown) }
        }
        // While something is typed the panel is what matters, and it would cover the line anyway.
        FieldSearchMotion(isSearching && active == null) {
            current().toCanvas(Rect(0f, 0f, page.widthPt, page.heightPt))
        }
    }
}

/** A drag that moves a stamp instead of drawing or turning the page. */
private class StampDrag(
    val holds: (StampTouch) -> Boolean,
    val onStart: (StampTouch) -> Unit,
    val onMove: (Offset) -> Unit,
    val onEnd: () -> Unit
)

private fun DrawScope.drawFieldBox(field: FieldBox, tint: Color, missingTint: Color) {
    val frame = if (field.isActive) tint else missingTint.takeIf { field.isMissing }
    field.cells.forEach { cell ->
        rotate(field.tiltDegrees, pivot = cell.bottomLeft) {
            drawRect(tint.copy(alpha = FIELD_TINT_ALPHA), cell.topLeft, cell.size)
            if (frame != null) drawRect(frame, cell.topLeft, cell.size, style = Stroke(FIELD_FRAME_PT))
        }
    }
}

private fun DrawScope.drawLivePreview(
    points: List<Offset>,
    tool: EditorTool?,
    color: Color,
    strokeWidthPt: Float,
    eraserRadiusPt: Float,
    whiteoutColor: Color,
    whiteoutWidthPt: Float,
    shape: ShapeKind
) {
    // The eraser is the one tool that shows something on first touch: without a ring under the
    // finger there is no way to judge what the next centimetre of the drag will take with it.
    if (tool == EditorTool.ERASER) {
        drawCircle(
            color = ERASER_RING,
            radius = eraserRadiusPt,
            center = points.last(),
            style = Stroke(ERASER_RING_WIDTH_PT)
        )
        return
    }
    if (points.size < 2) return

    when (tool) {
        EditorTool.INK -> drawInkStroke(InkStroke(points, color, strokeWidthPt))
        EditorTool.WHITEOUT ->
            drawInkStroke(InkStroke(points, whiteoutColor, whiteoutWidthPt))
        EditorTool.HIGHLIGHT -> drawHighlightPreview(points, color)
        EditorTool.UNDERLINE -> drawLine(
            color = color,
            start = points.first(),
            end = Offset(points.last().x, points.first().y),
            strokeWidth = 1.4f
        )
        EditorTool.SHAPE -> drawShapePreview(points, color, strokeWidthPt, shape)
        else -> Unit
    }
}

private fun DrawScope.drawHighlightPreview(points: List<Offset>, color: Color) {
    val box = boxOf(points.first(), points.last())
    drawRect(
        color = color.copy(alpha = 0.3f),
        topLeft = Offset(box.left, box.top - LIVE_BAND_PT),
        size = Size(box.width, box.height + LIVE_BAND_PT * 2)
    )
}

private fun DrawScope.drawShapePreview(points: List<Offset>, color: Color, strokeWidthPt: Float, shape: ShapeKind) {
    val box = boxOf(points.first(), points.last())
    when (shape) {
        ShapeKind.ELLIPSE -> drawOval(
            color,
            box.topLeft,
            box.size,
            style = Stroke(strokeWidthPt)
        )
        ShapeKind.RECTANGLE -> drawRect(
            color,
            box.topLeft,
            box.size,
            style = Stroke(strokeWidthPt)
        )
        else -> drawLine(color, points.first(), points.last(), strokeWidth = strokeWidthPt)
    }
}

/**
 * One finger draws when a tool is armed, two fingers always zoom and pan, and a finger that
 * lands and lifts without travelling is a tap. Splitting on pointer count is what lets the
 * highlighter stay armed while the page can still be zoomed into. Where [isDrawing] finds nothing to
 * draw, as while a form is filled in, one finger moves the page too.
 */
private suspend fun PointerInputScope.pageGestures(
    isDrawing: (Offset) -> Boolean,
    onStrokeStart: (Offset) -> Unit,
    onStrokeMove: (Offset) -> Unit,
    onStrokeEnd: () -> Unit,
    onTap: (Offset) -> Unit,
    transform: PageTransform
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    val slop = viewConfiguration.touchSlop
    val drawing = isDrawing(down.position)
    val gesture = PageGesture(drawing, down.position, slop, onStrokeStart, onStrokeMove, onStrokeEnd, onTap, transform)
    do {
        val fingersDown = gesture.onEvent(awaitPointerEvent())
    } while (fingersDown)
    gesture.finish()
}

/** One gesture from first touch to last lift; see [pageGestures]. */
private class PageGesture(
    private val drawing: Boolean,
    private val downPosition: Offset,
    private val dragSlop: Float,
    private val onStrokeStart: (Offset) -> Unit,
    private val onStrokeMove: (Offset) -> Unit,
    private val onStrokeEnd: () -> Unit,
    private val onTap: (Offset) -> Unit,
    private val transform: PageTransform
) {
    private var stroking = false
    private var transforming = false

    /** Whether one finger moves the page; null until it has gone far enough to tell. */
    private var dragging: Boolean? = null
    private var travelled = 0f

    /** Handles one pointer event; false once every finger has lifted. */
    fun onEvent(event: PointerEvent): Boolean {
        val pressed = event.changes.count { it.pressed }
        when {
            pressed == 0 -> return false
            pressed >= 2 -> pinch(event)
            !transforming -> follow(event)
        }
        return true
    }

    private fun pinch(event: PointerEvent) {
        if (stroking) {
            onStrokeEnd()
            stroking = false
        }
        if (!transforming) transform.onStart()
        transforming = true
        move(event)
    }

    private fun move(event: PointerEvent) {
        val time = event.changes.firstOrNull()?.uptimeMillis ?: 0L
        transform.onTransform(event.calculateCentroid(), event.calculatePan(), event.calculateZoom(), time)
        event.changes.forEach { it.consume() }
    }

    private fun follow(event: PointerEvent) {
        val change = event.changes.firstOrNull { it.pressed } ?: return
        if (!change.positionChanged()) return
        travelled += (change.position - change.previousPosition).getDistance()
        if (!drawing) {
            drag(event, change.position - downPosition)
            return
        }

        if (!stroking) {
            stroking = true
            onStrokeStart(downPosition)
        }
        onStrokeMove(change.position)
        change.consume()
    }

    private fun drag(event: PointerEvent, distance: Offset) {
        if (dragging == null && travelled >= dragSlop) {
            dragging = transform.canDrag(distance)
            if (dragging == true) transform.onStart()
        }
        if (dragging == true) move(event)
    }

    fun finish() {
        when {
            stroking -> onStrokeEnd()
            transforming || dragging == true -> transform.onEnd()
            travelled < TAP_SLOP_PX -> onTap(downPosition)
        }
    }
}

/** The half of [pageGestures] that moves the page: start, each event, and release of a pinch or a one-finger drag. */
private class PageTransform(
    val canDrag: (Offset) -> Boolean,
    val onStart: () -> Unit,
    val onTransform: (centroid: Offset, pan: Offset, zoom: Float, timeMillis: Long) -> Unit,
    val onEnd: () -> Unit
)

private fun PageProjection.clamped(offset: Offset): Offset = clampToPage(toPage(offset))

private fun boxOf(a: Offset, b: Offset) =
    Rect(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))

@Composable
private fun ToolRail(
    armed: EditorTool?,
    isPro: Boolean,
    onSelect: (EditorTool) -> Unit,
    onLocked: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        EditorTool.entries.forEach { tool ->
            val isLocked = tool.feature.requiresPro && !isPro
            ToolButton(
                tool = tool,
                isArmed = tool == armed,
                isLocked = isLocked,
                onClick = { if (isLocked) onLocked() else onSelect(tool) }
            )
        }
    }
}

@Composable
private fun ToolButton(
    tool: EditorTool,
    isArmed: Boolean,
    isLocked: Boolean,
    onClick: () -> Unit
) {
    val background = if (isArmed) {
        MaterialTheme.colorScheme.primary
    } else {
        Color.Transparent
    }
    val tint = when {
        isArmed -> MaterialTheme.colorScheme.onPrimary
        isLocked -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .background(background, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = tool.icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
            if (isLocked) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = stringResource(R.string.pdf_tools_pro_badge),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(11.dp)
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = stringResource(tool.title),
            style = MaterialTheme.typography.labelSmall,
            // The tint is for the icon on its filled circle; the name stands on the bar itself.
            color = if (isArmed) MaterialTheme.colorScheme.primary else tint
        )
    }
}

private val EditorTool.icon: ImageVector
    get() = when (this) {
        EditorTool.INK -> Icons.Rounded.Draw
        EditorTool.HIGHLIGHT -> Icons.Rounded.Highlight
        EditorTool.UNDERLINE -> Icons.Rounded.FormatUnderlined
        EditorTool.TEXT -> Icons.Rounded.TextFields
        EditorTool.FORM -> Icons.Rounded.EditNote
        EditorTool.SIGNATURE -> Icons.Rounded.Gesture
        EditorTool.STAMP -> Icons.Rounded.Approval
        EditorTool.SHAPE -> Icons.Rounded.Rectangle
        EditorTool.RETYPE -> Icons.Rounded.Title
        EditorTool.INSERT -> Icons.Rounded.PostAdd
        EditorTool.ERASER -> Icons.Rounded.AutoFixNormal
        EditorTool.WHITEOUT -> Icons.Rounded.FormatColorReset
    }

@Composable
private fun ToolOptionStrip(
    state: PageEditorUiState,
    isSearching: Boolean,
    onColor: (Color) -> Unit,
    onWidth: (Float) -> Unit,
    onEraserRadius: (Float) -> Unit,
    onWhiteoutColor: (Color) -> Unit,
    onWhiteoutWidth: (Float) -> Unit,
    onShape: (ShapeKind) -> Unit,
    onLineStyle: (LineStyle) -> Unit,
    onFont: (OfficialFont) -> Unit,
    onTextSize: (Float) -> Unit,
    onTextColor: (Color) -> Unit,
    onSignature: (String?) -> Unit,
    onCaptureSignature: () -> Unit,
    onTypeSignature: () -> Unit,
    onDeleteSignature: (String) -> Unit,
    stamps: StampUiState,
    onImportStamp: () -> Unit,
    onStamp: (String) -> Unit,
    onDeleteStamp: (String) -> Unit,
    onMark: (FormMark?) -> Unit,
    onSaveForm: () -> Unit,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 4.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.weight(1f)) {
            if (state.tool == EditorTool.FORM && state.form?.isXfaOnly == true) {
                // Outside the scrolling row, where a sentence would run off the screen instead of wrapping.
                Hint(stringResource(R.string.pdf_form_adobe_only))
                return@Box
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (state.tool) {
                    EditorTool.INK, EditorTool.SHAPE -> {
                        ColorRow(state.color, onColor)
                        if (state.tool == EditorTool.SHAPE) ShapeRow(state.shape, onShape)
                        WidthSlider(state.strokeWidthPt, onWidth)
                    }
                    EditorTool.HIGHLIGHT -> ColorRow(state.color, onColor)
                    EditorTool.UNDERLINE -> {
                        ColorRow(state.color, onColor)
                        LineStyleRow(state.lineStyle, onLineStyle)
                    }
                    EditorTool.TEXT -> {
                        ColorRow(state.textColor, onTextColor, TextPalette)
                        FontRow(state.font, onFont)
                        SizeStepper(state.textSizePt, onTextSize)
                    }
                    EditorTool.FORM -> FormStrip(state, isSearching, onMark, onTextSize, onSaveForm)
                    // No font or size row: both are read off the page and offered in the dialog,
                    // where they can be seen next to the words they will apply to.
                    EditorTool.RETYPE -> {
                        ColorRow(state.textColor, onTextColor, TextPalette)
                        Hint(stringResource(R.string.pe_hint_replace_tool))
                    }
                    EditorTool.INSERT -> {
                        ColorRow(state.textColor, onTextColor, TextPalette)
                        Hint(stringResource(R.string.pe_hint_insert_tool))
                    }
                    EditorTool.SIGNATURE -> SignatureRow(
                        state = state,
                        onSelect = onSignature,
                        onCapture = onCaptureSignature,
                        onType = onTypeSignature,
                        onDelete = onDeleteSignature
                    )
                    EditorTool.STAMP -> StampRow(stamps, onImportStamp, onStamp, onDeleteStamp)
                    EditorTool.ERASER -> {
                        WidthSlider(state.eraserRadiusPt, onEraserRadius, ERASER_RANGE)
                        Hint(stringResource(R.string.pe_hint_eraser))
                    }
                    EditorTool.WHITEOUT -> {
                        ColorRow(state.whiteoutColor, onWhiteoutColor, WhiteoutPalette)
                        WidthSlider(state.whiteoutWidthPt, onWhiteoutWidth, WHITEOUT_RANGE)
                        Hint(stringResource(R.string.pe_hint_whiteout))
                    }
                    null -> Hint(stringResource(R.string.pe_hint_pick_tool))
                }
            }
        }

        IconButton(onClick = onPrevious, enabled = canGoBack) {
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.pe_previous_page)
            )
        }
        IconButton(onClick = onNext, enabled = canGoForward) {
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = stringResource(R.string.pe_next_page)
            )
        }
    }
}

@Composable
internal fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 12.dp)
    )
}

@Composable
private fun ColorRow(
    selected: Color,
    onSelect: (Color) -> Unit,
    palette: List<Color> = InkPalette
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        palette.forEach { color ->
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(color)
                    .border(
                        width = if (color == selected) 3.dp else 0.dp,
                        color = MaterialTheme.colorScheme.onSurface,
                        shape = CircleShape
                    )
                    .clickable { onSelect(color) }
            )
        }
    }
}

@Composable
private fun WidthSlider(
    width: Float,
    onWidth: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float> = 1f..12f
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(R.string.pe_width_pt, width.roundToInt()),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val sliderState = remember(range) { SliderState(width, trackRange = range) }
        sliderState.value = width
        Slider(
            state = sliderState,
            onValueChange = onWidth,
            modifier = Modifier.width(120.dp)
        )
    }
}

@Composable
private fun ShapeRow(selected: ShapeKind, onSelect: (ShapeKind) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ShapeKind.entries.forEach { kind ->
            FilterChip(
                selected = kind == selected,
                onClick = { onSelect(kind) },
                label = { Text(kind.label) }
            )
        }
    }
}

private val ShapeKind.label: String
    @Composable get() = stringResource(
        when (this) {
            ShapeKind.RECTANGLE -> R.string.pe_shape_box
            ShapeKind.ELLIPSE -> R.string.pe_shape_oval
            ShapeKind.LINE -> R.string.pe_shape_line
            ShapeKind.ARROW -> R.string.pe_shape_arrow
        }
    )

@Composable
private fun LineStyleRow(selected: LineStyle, onSelect: (LineStyle) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LineStyle.entries.forEach { style ->
            FilterChip(
                selected = style == selected,
                onClick = { onSelect(style) },
                label = {
                    Text(
                        when (style) {
                            LineStyle.SOLID -> stringResource(R.string.pe_line_solid)
                            LineStyle.SQUIGGLY -> stringResource(R.string.pe_line_squiggly)
                            LineStyle.STRIKETHROUGH -> stringResource(R.string.pe_line_strike)
                        }
                    )
                }
            )
        }
    }
}

@Composable
private fun FontRow(selected: OfficialFont, onSelect: (OfficialFont) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OfficialFont.entries.forEach { font ->
            FilterChip(
                selected = font == selected,
                onClick = { onSelect(font) },
                label = { Text(font.displayName) }
            )
        }
    }
}

@Composable
internal fun SizeStepper(size: Float, onSize: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onSize((size - 1f).coerceAtLeast(6f)) }) {
            Text("-", style = MaterialTheme.typography.titleMedium)
        }
        Text(stringResource(R.string.pe_width_pt, size.roundToInt()), style = MaterialTheme.typography.labelMedium)
        IconButton(onClick = { onSize((size + 1f).coerceAtMost(72f)) }) {
            Text("+", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun SignatureRow(
    state: PageEditorUiState,
    onSelect: (String?) -> Unit,
    onCapture: () -> Unit,
    onType: () -> Unit,
    onDelete: (String) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .clickable(onClick = onCapture),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.pe_capture_signature))
        }
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .clickable(onClick = onType),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.Keyboard,
                contentDescription = stringResource(R.string.signature_typed_open)
            )
        }

        state.signatures.forEach { signature ->
            val isActive = signature.id == state.activeSignatureId
            Box(
                modifier = Modifier
                    .height(44.dp)
                    .width(72.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .border(
                        width = if (isActive) 2.dp else 0.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(12.dp)
                    )
                    .clickable { onSelect(if (isActive) null else signature.id) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = signature.label,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                if (isActive) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.pe_delete_signature),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(14.dp)
                            .clickable { onDelete(signature.id) }
                    )
                }
            }
        }

        if (state.activeSignatureId != null) {
            Text(
                text = stringResource(R.string.pe_tap_to_place_signature),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Decodes a captured signature page subsampled by a power of two that keeps its longest edge at or
 * above [SignatureExtractor.MAX_EDGE], so the extractor's own downscale still sets the final size and
 * ink quality while a camera-resolution page never sits in memory at full size.
 */
internal suspend fun decodeBitmap(context: android.content.Context, uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val options = BitmapFactory.Options().apply {
            inSampleSize = SignatureExtractor.sampleSizeFor(bounds.outWidth, bounds.outHeight)
        }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }.getOrNull()
}

private const val MAX_ZOOM = 6f

/** A screen lower than this is a phone on its side. */
private val LOW_SCREEN = 480.dp

/** The largest a point of the page is shown when a field is zoomed to, however wide the screen. */
private val READING_SCALE = 1.5.dp
private const val TAP_SLOP_PX = 14f
private const val TEXT_BOX_WIDTH_PT = 220f
private const val TEXT_BOX_LINES = 3f
private const val LIVE_BAND_PT = 5f
private const val FIELD_TINT_ALPHA = 0.22f
private const val FIELD_FRAME_PT = 1f
private const val ERASER_RING_WIDTH_PT = 1.2f
private val ERASER_RING = Color(0xFF9E9E9E)
private val SELECTION_TINT = Color(0x552196F3)
private val ERASER_RANGE = 4f..40f
private val WHITEOUT_RANGE = 4f..48f
