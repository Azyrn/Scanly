@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.skeler.scanely.ui.screens

import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.skeler.scanely.core.ai.AiFeature
import com.skeler.scanely.core.ai.AiResult
import com.skeler.scanely.core.ocr.OcrResult
import com.skeler.scanely.core.ocr.OcrSource
import com.skeler.scanely.core.ocr.scanFailureMessage
import com.skeler.scanely.core.text.DocumentJson
import com.skeler.scanely.core.text.MarkdownParser
import com.skeler.scanely.navigation.Destination
import com.skeler.scanely.navigation.LocalNavigator
import com.skeler.scanely.navigation.OnScreenExit
import com.skeler.scanely.ui.ScanViewModel
import com.skeler.scanely.ui.components.BatchScanProgress
import com.skeler.scanely.ui.components.CredentialBadge
import com.skeler.scanely.ui.components.DocumentLinksCard
import com.skeler.scanely.ui.components.EmptyResultContent
import com.skeler.scanely.ui.components.ExportContent
import com.skeler.scanely.ui.components.ExtractedFieldsCard
import com.skeler.scanely.ui.components.ExtractedTextSection
import com.skeler.scanely.ui.components.FixTextStrip
import com.skeler.scanely.ui.components.LanguageChipRow
import com.skeler.scanely.ui.components.PaywallSheet
import com.skeler.scanely.ui.components.ProcessingContent
import com.skeler.scanely.ui.components.ResultActionBar
import com.skeler.scanely.ui.components.ResultExport
import com.skeler.scanely.ui.components.ResultFindBar
import com.skeler.scanely.ui.components.ResultFindField
import com.skeler.scanely.ui.components.ResultMenu
import com.skeler.scanely.ui.components.ResultMenuActions
import com.skeler.scanely.ui.components.ResultPhaseContent
import com.skeler.scanely.ui.components.ResultRetryBar
import com.skeler.scanely.ui.components.ResultsTitle
import com.skeler.scanely.ui.components.STRUCTURED_EXPORT_FORMATS
import com.skeler.scanely.ui.components.ScanResultSkeleton
import com.skeler.scanely.ui.components.SignInRequiredSheet
import com.skeler.scanely.ui.components.TEXT_EXPORT_FORMATS
import com.skeler.scanely.ui.components.TextExportFormat
import com.skeler.scanely.ui.components.TranslatingContent
import com.skeler.scanely.ui.components.TranslationLanguages
import com.skeler.scanely.ui.components.UnclearPassagesNotice
import com.skeler.scanely.ui.components.bleed
import com.skeler.scanely.ui.components.copyText
import com.skeler.scanely.ui.components.markdownHeadings
import com.skeler.scanely.ui.components.rememberBackgroundValue
import com.skeler.scanely.ui.components.rememberExtractedTextState
import com.skeler.scanely.ui.components.rememberMarkdownPrinter
import com.skeler.scanely.ui.components.rememberTextExporter
import com.skeler.scanely.ui.components.rememberTextFindState
import com.skeler.scanely.ui.components.unavailableFormats
import com.skeler.scanely.ui.viewmodel.AiScanViewModel
import com.skeler.scanely.ui.viewmodel.FixTextViewModel
import com.skeler.scanely.ui.viewmodel.OcrViewModel
import com.skeler.scanely.ui.viewmodel.PaywallViewModel
import com.skeler.scanely.ui.viewmodel.aiDisplayText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResultsScreen() {
    val context = LocalContext.current
    val activity = LocalActivity.current as ComponentActivity
    val scanViewModel: ScanViewModel = hiltViewModel(activity)
    val aiViewModel: AiScanViewModel = hiltViewModel(activity)
    val offeredFeatures by aiViewModel.offeredFeatures.collectAsStateWithLifecycle()
    val ocrViewModel: OcrViewModel = hiltViewModel(activity)
    val navigator = LocalNavigator.current

    val scanState by scanViewModel.uiState.collectAsStateWithLifecycle()
    val aiState by aiViewModel.aiState.collectAsStateWithLifecycle()
    val ocrState by ocrViewModel.uiState.collectAsStateWithLifecycle()

    val isProcessing = aiState.isProcessing || ocrState.isProcessing
    val isTranslating = aiState.isTranslating

    val historyText = scanState.historyText
    val aiResultText = aiDisplayText(aiState.result)
    val ocrResultText = when (val result = ocrState.result) {
        is OcrResult.Success -> result.text
        else -> null
    }
    val primaryResultText = historyText ?: aiResultText ?: ocrResultText
    val isAiResult = aiResultText != null

    val cachedLanguages = aiState.translationCache.keys.toList()
    val currentLanguage = aiState.currentLanguage
    val displayText = currentLanguage?.let { aiState.translationCache[it] } ?: primaryResultText

    // The AI answers in Markdown: "Original" reads it as plain text, "Markdown" renders it,
    // and "JSON" shows the same structure as data (one element per block, typed).
    var resultView by remember { mutableStateOf(ResultView.PLAIN) }

    // Markdown/JSON exports only describe data the offline engine still has (edits drop it).
    val paddleResult = (ocrState.result as? OcrResult.Success)
        ?.takeIf { it.source == OcrSource.PADDLE }
        ?.takeIf { it.blocks.isNotEmpty() || it.markdown != null }
        ?.takeIf { historyText == null && aiResultText == null && currentLanguage == null }
    val structuredMarkdown = paddleResult?.markdown?.takeIf { it.isNotBlank() }
    // Only provenance-known AI text is treated as Markdown; sniffing plain OCR text corrupts it.
    val parsed = rememberBackgroundValue<ParsedResult?>(Triple(displayText, isAiResult, structuredMarkdown), null) {
        displayText?.let { text ->
            val markdown = isAiResult && MarkdownParser.looksLikeMarkdown(text)
            val plain = if (markdown) MarkdownParser.toPlainText(text) else text
            val source = structuredMarkdown ?: text.takeIf { markdown }
            ParsedResult(plain, source, source?.let(::markdownHeadings).orEmpty())
        }
    }
    val markdownSource = parsed?.markdown
    // The chips stay as they were while another language is parsed, instead of dropping out for a frame.
    val shownParsed = rememberLastWhile(parsed, parsed != null)
    val hasMarkdown = shownParsed?.markdown != null
    val markdownMode = resultView == ResultView.MARKDOWN && hasMarkdown
    val jsonMode = resultView == ResultView.JSON && hasMarkdown
    // Made with the result, not on the tap, so the JSON chip has something to show at once.
    val jsonText = rememberBackgroundValue<String?>(markdownSource, null) {
        markdownSource?.let(DocumentJson::fromMarkdown)
    }
    val printText = rememberMarkdownPrinter()

    val exportText = rememberTextExporter()
    // Structure (offline boxes or AI Markdown) is what a JSON file can carry.
    val exportFormats = if (paddleResult != null || hasMarkdown) {
        STRUCTURED_EXPORT_FORMATS
    } else {
        TEXT_EXPORT_FORMATS
    }

    val isOnline by scanViewModel.isOnline.collectAsStateWithLifecycle()
    val showSignInPrompt by scanViewModel.showSignInPrompt.collectAsStateWithLifecycle()

    val paywallViewModel: PaywallViewModel = hiltViewModel(activity)
    val paywallState by paywallViewModel.state.collectAsStateWithLifecycle()

    // The server refused the scan for a reason a bigger plan fixes — out of pages, document too
    // long, format not in the plan. Its own message says exactly which, so the sheet can show the
    // real reason instead of a generic pitch.
    // A translation refused for the same class of reason gets the same sheet, instead of a toast
    // telling the user to retry a call their plan will refuse again.
    val fixer: FixTextViewModel = hiltViewModel()
    val fixState by fixer.state.collectAsStateWithLifecycle()
    val fixUpgrade by fixer.upgrade.collectAsStateWithLifecycle()
    val upgradeError = (aiState.result as? AiResult.Error)
        ?.takeIf { it.isUpgradePath }
        ?: aiState.translationUpgrade
        ?: fixUpgrade
    val upgradeReason = upgradeError?.message
    // By the refusal and not its words: the same tool tapped again opens the sheet again.
    var paywallDismissed by remember(upgradeError) { mutableStateOf(false) }

    var showLanguageMenu by remember { mutableStateOf(false) }
    val languages = TranslationLanguages.ALL

    val textState = rememberExtractedTextState(displayText.orEmpty())
    val onSaveExtracted: (String) -> Unit = { edited ->
        when {
            currentLanguage != null -> aiViewModel.updateText(edited)
            historyText != null -> scanViewModel.updateHistoryText(edited)
            isAiResult -> aiViewModel.updateText(edited)
            // Editing the offline engine's Markdown view feeds Markdown back, not plain text.
            markdownMode && structuredMarkdown != null -> ocrViewModel.updateMarkdown(edited)
            else -> ocrViewModel.updateText(edited)
        }
    }

    val onFixText: () -> Unit = {
        if (displayText != null) {
            scanViewModel.triggerAiWithRateLimit {
                fixer.fix(displayText) { fixed ->
                    val undo: () -> Unit
                    when {
                        currentLanguage != null || (historyText == null && isAiResult) -> {
                            undo = { aiViewModel.updateText(displayText, currentLanguage) }
                            aiViewModel.updateText(fixed.text, currentLanguage)
                        }
                        historyText != null -> {
                            undo = { scanViewModel.updateHistoryText(displayText) }
                            scanViewModel.updateHistoryText(fixed.text)
                        }
                        else -> {
                            val scanned = ocrState.result as? OcrResult.Success
                            undo = { scanned?.let(ocrViewModel::restore) }
                            ocrViewModel.applyFixes(fixed)
                        }
                    }
                    undo
                }
            }
        }
    }
    val find = rememberTextFindState()

    val onBack: () -> Unit = { if (find.isOpen) find.close() else navigator.back() }

    // Discarded when the screen is actually gone, rather than on a timer sized to outlast the pop
    // animation, so a cancelled back gesture doesn't wipe the result the user is still reading.
    OnScreenExit {
        scanViewModel.clearState()
        aiViewModel.clearResult()
        ocrViewModel.clearResult()
    }

    LaunchedEffect(aiState.message) {
        aiState.message?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            aiViewModel.consumeMessage()
        }
    }

    if (upgradeReason != null && !paywallDismissed) {
        PaywallSheet(
            state = paywallState,
            reason = upgradeReason,
            isFeatureLock = upgradeError.isFeatureLock,
            onDismiss = {
                paywallDismissed = true
                paywallViewModel.consumeMessage()
                aiViewModel.consumeTranslationUpgrade()
                fixer.consumeUpgrade()
            },
            onRedeem = { key -> paywallViewModel.redeem(key) },
            onRestore = { paywallViewModel.restorePurchase() },
            onConfirmEmail = { paywallViewModel.confirmEmail() },
            onRetry = { paywallViewModel.refresh() },
            canWatchAd = paywallState.canWatchAd,
            onWatchAd = { paywallViewModel.watchAd(activity) }
        )
    }

    // Guards the AI rescan and translate actions below.
    if (showSignInPrompt) {
        SignInRequiredSheet(
            onDismiss = { scanViewModel.dismissSignInPrompt() },
            onSignIn = {
                scanViewModel.dismissSignInPrompt()
                navigator.go(Destination.Auth)
            }
        )
    }

    // A failed AI run is shown as a failure, never as text. The same button retries it unless the
    // plan refused it — then the paywall is the next step and a retry would be refused again.
    val aiError = (aiState.result as? AiResult.Error)?.takeIf { displayText == null }
    val retryableError = aiError != null && !aiError.isUpgradePath

    val showRescan = !isProcessing && !isTranslating &&
        ((displayText != null && isAiResult) || retryableError) &&
        aiState.lastImageUri != null

    val onRescan: () -> Unit = {
        fixer.dismiss()
        aiViewModel.getRescanParams()?.let { params ->
            scanViewModel.triggerAiWithRateLimit {
                aiViewModel.processImage(params.uri, params.mode, params.pageRange, params.extractPreset)
            }
        }
    }

    // Copy, export, print, edit and the body all follow the visible view.
    val visibleText = when {
        parsed == null -> null
        jsonMode -> jsonText
        markdownMode -> markdownSource
        else -> parsed.plain
    }
    // The JSON view exports the document, not the JSON string: Save as JSON
    // then matches the screen and the other formats keep their layout.
    val preview = remember(visibleText, markdownSource, markdownMode, jsonMode, paddleResult) {
        visibleText?.let { text ->
            ExportContent(
                text = if (jsonMode) markdownSource.orEmpty() else text,
                isMarkdown = jsonMode || markdownMode,
                tableSource = markdownSource.takeUnless { jsonMode },
                blocks = paddleResult?.blocks.orEmpty()
            )
        }
    }
    val disabledFormats = rememberBackgroundValue(preview, setOf(TextExportFormat.CSV)) {
        preview?.let(::unavailableFormats).orEmpty()
    }
    val export = ResultExport(preview, exportFormats, disabledFormats, exportText)

    val phase = when {
        aiState.isProcessing -> ResultsPhase.AI_PROCESSING
        isProcessing -> ResultsPhase.OCR_PROCESSING
        isTranslating -> ResultsPhase.TRANSLATING
        aiError != null -> ResultsPhase.ERROR
        displayText != null && parsed == null -> ResultsPhase.PREPARING_VIEW
        displayText != null -> ResultsPhase.CONTENT
        else -> ResultsPhase.EMPTY
    }
    val shownPhase = rememberPhaseAcrossPreparation(phase)
    // Kept through the preparing frames, so switching view does not make the bar blink.
    val showBar = shownPhase == ResultsPhase.CONTENT || shownPhase == ResultsPhase.PREPARING_VIEW
    val finding = showBar && find.isOpen
    BackHandler(enabled = finding, onBack = find::close)
    // An edit starts from the text on screen, so a correction must not land in it, or be undone over it.
    LaunchedEffect(textState.editing) { if (textState.editing) fixer.dismiss() }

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
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = SCREEN_MARGIN)
            ) {
                if (!finding) ResultsTitle()
                // What the wait showed last: the view fading out keeps it instead of redrawing
                // itself from a state that has already finished.
                val processing = rememberLastWhile(aiState, aiState.isProcessing)
                ResultPhaseContent(phase = shownPhase) { shown ->
                    when (shown) {
                        ResultsPhase.AI_PROCESSING -> {
                            ProcessingContent(
                                currentFile = processing.currentFileIndex,
                                totalFiles = processing.totalFiles,
                                stage = processing.stage,
                                stageMessage = processing.stageMessage,
                                streamingText = processing.streamingText,
                                onCancel = {
                                    aiViewModel.cancelProcessing()
                                    onBack()
                                }
                            )
                        }
                        ResultsPhase.OCR_PROCESSING -> {
                            ocrState.progress?.let { progress ->
                                BatchScanProgress(
                                    progress = progress,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 20.dp)
                                )
                            }
                            ScanResultSkeleton(
                                modifier = Modifier.padding(top = 8.dp),
                                showChips = false
                            )
                        }
                        ResultsPhase.TRANSLATING -> {
                            TranslatingContent()
                        }
                        ResultsPhase.ERROR -> if (aiError != null) {
                            AiErrorContent(message = aiError.message, canRetry = retryableError)
                        }
                        ResultsPhase.PREPARING_VIEW -> {
                            androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        ResultsPhase.CONTENT -> if (displayText != null && shownParsed != null) {
                            val runInfo = aiState.runInfo
                            val freshAiSuccess = isAiResult && historyText == null && aiState.result is AiResult.Success
                            val credential: (@Composable () -> Unit)? =
                                if (freshAiSuccess && runInfo != null) {
                                    {
                                        CredentialBadge(runInfo = runInfo)
                                    }
                                } else {
                                    null
                                }

                            if (isAiResult && isOnline) {
                                LanguageChipRow(
                                    cachedLanguages = cachedLanguages,
                                    currentLanguage = currentLanguage,
                                    showLanguageMenu = showLanguageMenu,
                                    onShowLanguageMenu = { showLanguageMenu = true },
                                    onDismissLanguageMenu = { showLanguageMenu = false },
                                    onSelectOriginal = {
                                        resultView = ResultView.PLAIN
                                        aiViewModel.showOriginal()
                                    },
                                    onSelectCached = {
                                        resultView = ResultView.PLAIN
                                        aiViewModel.selectCachedLanguage(it)
                                    },
                                    allLanguages = languages,
                                    onNewLanguageSelected = { language ->
                                        showLanguageMenu = false
                                        scanViewModel.triggerAiWithRateLimit {
                                            resultView = ResultView.PLAIN
                                            aiViewModel.translateResult(language)
                                        }
                                    },
                                    onComposeText = { navigator.go(Destination.TextCompose) },
                                    showMarkdown = hasMarkdown,
                                    markdownSelected = markdownMode,
                                    onSelectMarkdown = { resultView = ResultView.MARKDOWN },
                                    showJson = hasMarkdown,
                                    jsonSelected = jsonMode,
                                    onSelectJson = { resultView = ResultView.JSON },
                                    showTranslate = AiFeature.TRANSLATE in offeredFeatures,
                                    modifier = Modifier.bleed(SCREEN_MARGIN),
                                    contentPadding = SCREEN_MARGIN
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                            } else if (hasMarkdown) {
                                // Offline scans have no language row; still offer the structured view.
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = !markdownMode && !jsonMode,
                                        onClick = { resultView = ResultView.PLAIN },
                                        label = { Text(stringResource(R.string.tx_fmt_text)) }
                                    )
                                    FilterChip(
                                        selected = markdownMode,
                                        onClick = { resultView = ResultView.MARKDOWN },
                                        label = { Text("Markdown") }
                                    )
                                    FilterChip(
                                        selected = jsonMode,
                                        onClick = { resultView = ResultView.JSON },
                                        label = { Text("JSON") }
                                    )
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                            }

                            // Both describe the scan itself, so they follow the scan and not a
                            // translation of it, and never a row reopened from history.
                            val scan = (aiState.result as? AiResult.Success)
                                ?.takeIf { historyText == null && currentLanguage == null }
                            if (scan != null) {
                                val cards: List<@Composable () -> Unit> = listOfNotNull(
                                    scan.extraction?.let {
                                        {
                                            ExtractedFieldsCard(
                                                it,
                                                onCopyJson = { json -> copyText(context, json) }
                                            )
                                        }
                                    },
                                    scan.unclear.takeIf { it.isNotEmpty() }
                                        ?.let { { UnclearPassagesNotice(it) } },
                                    scan.links.takeIf { it.isNotEmpty() }
                                        ?.let { { DocumentLinksCard(it) } }
                                )
                                cards.forEachIndexed { index, card ->
                                    card()
                                    Spacer(
                                        modifier = Modifier.height(
                                            if (index == cards.lastIndex) 14.dp else 8.dp
                                        )
                                    )
                                }
                            }

                            ExtractedTextSection(
                                state = textState,
                                text = visibleText,
                                credential = credential,
                                markdown = markdownMode,
                                mono = jsonMode,
                                images = (aiState.result as? AiResult.Success)?.images.orEmpty(),
                                headings = shownParsed.headings,
                                find = find
                            )
                        }
                        ResultsPhase.EMPTY -> {
                            EmptyResultContent(failure = scanFailureMessage(context, ocrState.result))
                        }
                    }
                }

                Spacer(modifier = Modifier.navigationBarsPadding().height(24.dp))
            }

            if (finding) {
                ResultFindBar(find)
            } else if (showBar) {
                FixTextStrip(
                    state = fixState,
                    onUndo = fixer::undo,
                    onDismiss = fixer::dismiss,
                    onShow = find::open
                )
                ResultActionBar(
                    state = textState,
                    text = visibleText,
                    export = export,
                    onCopy = { copyText(context, it) },
                    // JSON is a generated view of the result, not editable text.
                    onSaveEdit = if (jsonMode) null else onSaveExtracted
                )
            } else if (shownPhase == ResultsPhase.ERROR && showRescan) {
                ResultRetryBar(onRescan = onRescan)
            }
        }

        FilledTonalIconButton(
            onClick = onBack,
            shape = RoundedCornerShape(16.dp),
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 16.dp, top = 8.dp)
        ) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.pdf_tools_back))
        }

        if (showBar && !finding && !textState.editing) {
            ResultMenu(
                export = export,
                actions = ResultMenuActions(
                    onFind = { find.open() },
                    onFixText = onFixText.takeIf { AiFeature.FIX_TEXT in offeredFeatures },
                    onPrint = { printText(it.text, it.isMarkdown) },
                    onRescan = onRescan.takeIf { showRescan }
                )
            )
        }
    }
}

private val SCREEN_MARGIN = 20.dp

/** What the body of the screen is showing; each change crossfades. */
private enum class ResultsPhase {
    AI_PROCESSING, OCR_PROCESSING, TRANSLATING, ERROR, PREPARING_VIEW, CONTENT, EMPTY
}

private val PHASES_KEPT_WHILE_PREPARING = setOf(
    ResultsPhase.CONTENT,
    ResultsPhase.AI_PROCESSING,
    ResultsPhase.OCR_PROCESSING,
    ResultsPhase.TRANSLATING
)

/**
 * [phase], except that a result whose view is still being prepared in the background (a frame or
 * two of Markdown parsing) leaves the wait, or the text before it, on screen. Shown on its own, that
 * step flashed a blank screen with a bare progress line in between.
 */
@Composable
private fun rememberPhaseAcrossPreparation(phase: ResultsPhase): ResultsPhase {
    val shown = remember { arrayOf(phase) }
    if (phase != ResultsPhase.PREPARING_VIEW || shown[0] !in PHASES_KEPT_WHILE_PREPARING) shown[0] = phase
    return shown[0]
}

/** [value] while [keep] holds; afterwards, the last value it held. */
@Composable
private fun <T> rememberLastWhile(value: T, keep: Boolean): T {
    val last = remember { arrayOf<Any?>(value) }
    if (keep) last[0] = value
    @Suppress("UNCHECKED_CAST")
    return last[0] as T
}

/** Three readings of the same result: prose, rendered Markdown, or typed JSON elements. */
private data class ParsedResult(val plain: String, val markdown: String?, val headings: Map<String, Int>)

private enum class ResultView { PLAIN, MARKDOWN, JSON }

/** An AI run that produced nothing, said plainly, with the button below as the way forward. */
@Composable
private fun AiErrorContent(message: String, canRetry: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(R.string.scr_results_scan_failed),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.error
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = if (canRetry) stringResource(R.string.scr_results_scan_failed_retry, message) else message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}
