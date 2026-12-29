/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.ui.pdftools.markdown

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.skeler.scanely.R
import com.skeler.scanely.core.pdftools.ToolInput
import com.skeler.scanely.core.text.MdPictures
import com.skeler.scanely.navigation.LocalNavigator
import com.skeler.scanely.ui.components.ExportContent
import com.skeler.scanely.ui.components.ExportPanel
import com.skeler.scanely.ui.components.ExtractedTextSection
import com.skeler.scanely.ui.components.FloatingBackButton
import com.skeler.scanely.ui.components.OpenContent
import com.skeler.scanely.ui.components.ResultActionBar
import com.skeler.scanely.ui.components.ResultExport
import com.skeler.scanely.ui.components.ResultFindBar
import com.skeler.scanely.ui.components.ResultFindField
import com.skeler.scanely.ui.components.ResultMenu
import com.skeler.scanely.ui.components.ResultMenuActions
import com.skeler.scanely.ui.components.ResultPhaseContent
import com.skeler.scanely.ui.components.ResultsTitle
import com.skeler.scanely.ui.components.ScanResultSkeleton
import com.skeler.scanely.ui.components.TEXT_EXPORT_FORMATS
import com.skeler.scanely.ui.components.TextExportFormat
import com.skeler.scanely.ui.components.TextFindState
import com.skeler.scanely.ui.components.WithPictures
import com.skeler.scanely.ui.components.copyText
import com.skeler.scanely.ui.components.rememberBackgroundValue
import com.skeler.scanely.ui.components.rememberExtractedTextState
import com.skeler.scanely.ui.components.rememberMarkdownPrinter
import com.skeler.scanely.ui.components.rememberPanelState
import com.skeler.scanely.ui.components.rememberTextExporter
import com.skeler.scanely.ui.components.rememberTextFindState
import com.skeler.scanely.ui.components.unavailableFormats
import kotlinx.coroutines.delay

@Composable
fun rememberMarkdownFilePicker(onPicked: (Uri) -> Unit): () -> Unit {
    val picker = rememberLauncherForActivityResult(OpenContent()) { uri -> uri?.let(onPicked) }
    return { picker.launch(ToolInput.TEXT.mimeTypes) }
}

/** A text file from the phone, read as Markdown by the engine that draws the scan results, on the same frame. */
@Composable
fun MarkdownReaderScreen() {
    val vm: MarkdownReaderViewModel = hiltViewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val pictures by vm.pictures.collectAsStateWithLifecycle()
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        folder?.let(vm::showPicturesFrom)
    }
    val context = LocalContext.current
    WithPictures(pictures.shown) {
        MarkdownReader(
            state = state,
            pictures = pictures,
            onAnother = rememberMarkdownFilePicker(vm::open),
            onShowWeb = vm::showWebPictures,
            onChooseFolder = {
                // The picker opens where the file is, if the file says so.
                val file = (state as? ReaderState.Reading)?.source
                folderPicker.launch(file?.takeIf { DocumentsContract.isDocumentUri(context, it) })
            }
        )
    }
}

@Composable
internal fun MarkdownReader(
    state: ReaderState,
    pictures: ReaderPictures,
    onAnother: () -> Unit,
    onShowWeb: () -> Unit,
    onChooseFolder: () -> Unit
) {
    val navigator = LocalNavigator.current
    val file = state as? ReaderState.Reading
    val find = rememberTextFindState()
    val finding = file != null && find.isOpen
    val context = LocalContext.current
    val exportPanel = rememberPanelState()
    BackHandler(enabled = finding, onBack = find::close)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
        ) {
            if (finding) ResultFindField(find)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    // Another file is another place to read, from its top.
                    .verticalScroll(key(file?.source) { rememberScrollState() })
                    .padding(horizontal = 20.dp)
            ) {
                if (!finding) ResultsTitle(file?.name ?: stringResource(R.string.pdf_tool_markdown_reader))
                if (file != null && !finding) PictureOffers(pictures, onShowWeb, onChooseFolder)
                ReaderBody(state, find, onAnother)
                Spacer(modifier = Modifier.navigationBarsPadding().height(24.dp))
            }
            when {
                finding -> ResultFindBar(find)
                file != null -> ResultActionBar(
                    state = rememberExtractedTextState(file.text),
                    text = file.text,
                    onExport = exportPanel::open,
                    onCopy = { copyText(context, it) },
                    onSaveEdit = null
                )
            }
        }

        FloatingBackButton({ if (finding) find.close() else navigator.back() })
        if (file != null && !finding) {
            val export = rememberExport(file, pictures.shown)
            val print = rememberMarkdownPrinter()
            ExportPanel(exportPanel, export)
            ResultMenu(export, ResultMenuActions(onFind = { find.open() }, onPrint = print))
        }
    }
}

/** Saved copies take the file's own name. */
@Composable
private fun rememberExport(file: ReaderState.Reading, pictures: MdPictures): ResultExport {
    val content = remember(file, pictures) { ExportContent(file.text, isMarkdown = true, pictures = pictures) }
    val disabled = rememberBackgroundValue(file, setOf(TextExportFormat.CSV)) { unavailableFormats(content) }
    return ResultExport(content, TEXT_EXPORT_FORMATS, disabled, rememberTextExporter(file.source))
}

@Composable
private fun ReaderBody(state: ReaderState, find: TextFindState, onAnother: () -> Unit) {
    ResultPhaseContent(phase = state) { shown ->
        when (shown) {
            ReaderState.Loading -> SlowFileSkeleton()
            is ReaderState.Failed -> UnreadFile(shown.message, onAnother)
            is ReaderState.Reading -> ExtractedTextSection(
                state = rememberExtractedTextState(shown.text),
                text = shown.text,
                markdown = true,
                find = find
            )
        }
    }
}

/** A file on the phone is read before the screen has slid in; only one from a cloud drive takes long enough. */
@Composable
private fun SlowFileSkeleton() {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(SLOW_FILE_MS)
        slow = true
    }
    if (slow) ScanResultSkeleton(modifier = Modifier.padding(top = 8.dp), showChips = false)
}

@Composable
private fun UnreadFile(@StringRes message: Int, onAnother: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Text(
            text = stringResource(message),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Button(onClick = onAnother) { Text(stringResource(R.string.pdf_tool_another_file)) }
    }
}

private const val SLOW_FILE_MS = 300L
