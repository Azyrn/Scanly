@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.skeler.scanely.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOutCirc
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skeler.scanely.R
import com.skeler.scanely.core.ai.AiStage
import com.skeler.scanely.core.common.LocalReadingTextScale
import com.skeler.scanely.core.ocr.BatchProgress
import com.skeler.scanely.navigation.EaseOutExpo
import com.skeler.scanely.navigation.LocalScreenArrived
import kotlinx.coroutines.flow.first

@Composable
internal fun ReadableTextContent(
    blocks: List<ReadingBlock>,
    modifier: Modifier = Modifier
) {
    val customSelectionColors = TextSelectionColors(
        handleColor = MaterialTheme.colorScheme.primary,
        backgroundColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
    )

    val scale = LocalReadingTextScale.current.value
    val readingStyle = MaterialTheme.typography.bodyLarge.copy(
        fontSize = 14.sp * scale,
        lineHeight = 20.sp * scale,
        letterSpacing = 0.01.sp,
        textDirection = TextDirection.Content
    )

    CompositionLocalProvider(LocalTextSelectionColors provides customSelectionColors) {
        SelectionContainer {
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val find = LocalTextFind.current
                BlocksOnDemand(blocks, spacing = 10.dp, reveal = { find?.current?.block ?: -1 }) { index, block ->
                    FindBlock(index) {
                        FindableText(
                            text = remember(block) { AnnotatedString(block.text) },
                            style = block.headingLevel?.let { headingStyle(it, scale) } ?: readingStyle,
                            color = MaterialTheme.colorScheme.onSurface,
                            // Full width, so a short line aligns by its own direction and not the app's.
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = if (block.headingLevel != null) 6.dp else 0.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun headingStyle(level: Int, scale: Float): TextStyle {
    val style = when (level) {
        1 -> MaterialTheme.typography.titleLarge
        2 -> MaterialTheme.typography.titleMedium
        else -> MaterialTheme.typography.titleSmall
    }
    return style.copy(
        fontSize = style.fontSize * scale,
        lineHeight = style.lineHeight * scale,
        fontWeight = FontWeight.SemiBold,
        textDirection = TextDirection.Content
    )
}

/** This style at the size the reader chose in the result menu. */
@Composable
internal fun TextStyle.atReadingSize(): TextStyle {
    val scale = LocalReadingTextScale.current.value
    return copy(fontSize = fontSize * scale, lineHeight = lineHeight * scale)
}

@Composable
internal fun CodeTextContent(
    blocks: List<String>,
    modifier: Modifier = Modifier
) {
    val selectionColors = TextSelectionColors(
        handleColor = MaterialTheme.colorScheme.primary,
        backgroundColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
    )

    CompositionLocalProvider(LocalTextSelectionColors provides selectionColors) {
        SelectionContainer {
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 16.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp)
            ) {
                val find = LocalTextFind.current
                BlocksOnDemand(blocks, reveal = { find?.current?.block ?: -1 }) { index, lines ->
                    FindBlock(index) {
                        FindableText(
                            text = remember(lines) { AnnotatedString(lines) },
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            ).atReadingSize(),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun EditableReadableText(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val readingStyle = MaterialTheme.typography.bodyLarge.copy(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.01.sp,
        textDirection = TextDirection.Content,
        color = MaterialTheme.colorScheme.onSurface
    )

    BasicTextField(
        // Not saveable: the draft is kept by ExtractedTextHolder, and a long one crashes the saved state.
        state = rememberSyncedTextFieldState(value, onValueChange, saveable = false),
        textStyle = readingStyle,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 16.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(12.dp)
    )
}

@Composable
fun ProcessingContent(
    modifier: Modifier = Modifier,
    currentFile: Int = 0,
    totalFiles: Int = 0,
    stage: AiStage? = null,
    stageMessage: String? = null,
    streamingText: String? = null,
    onCancel: (() -> Unit)? = null
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        ArrivingLoadingIndicator()
        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = when (stage) {
                AiStage.PREPARING -> stringResource(R.string.chat_preparing_file)
                AiStage.UPLOADING -> stringResource(R.string.cmp_stage_uploading)
                AiStage.PROCESSING -> stringResource(R.string.cmp_stage_processing)
                AiStage.GENERATING -> stringResource(R.string.cmp_stage_generating)
                AiStage.COMPLETE -> stringResource(R.string.cmp_stage_complete)
                null -> if (totalFiles > 1) {
                    stringResource(R.string.cmp_processing_file_of, currentFile, totalFiles)
                } else {
                    stringResource(R.string.cmp_extracting_text)
                }
            },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )

        if (stage != null) {
            Spacer(modifier = Modifier.height(12.dp))
            val stageProgress = rememberCreepingStageProgress(stage)
            LinearProgressIndicator(
                progress = { stageProgress.value },
                modifier = Modifier
                    .width(220.dp)
                    .clip(RoundedCornerShape(50))
            )
        }

        if (totalFiles > 1 && stage != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.cmp_file_of, currentFile, totalFiles),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stageMessage ?: stringResource(R.string.cmp_may_take_few_moments),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = if (stageMessage != null) {
                MaterialTheme.colorScheme.tertiary
            } else {
                MaterialTheme.colorScheme.outline
            },
            modifier = Modifier.padding(horizontal = 24.dp)
        )

        if (!streamingText.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(20.dp))
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = streamingText.takeLast(400).trimStart(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(16.dp)
                )
            }
        }

        if (onCancel != null) {
            Spacer(modifier = Modifier.height(20.dp))
            OutlinedButton(onClick = onCancel) {
                Text(stringResource(R.string.chat_cancel))
            }
        }
    }
}

/**
 * The morphing indicator, held back until the screen has slid in, then faded in.
 *
 * Its first composition builds seven shape morphs on the main thread: 65-100 ms in a debug build
 * (perfetto, 2026-12-06), every instance. Composed in a push's first frame, that stall swallowed
 * the slide. A static frame takes the stall without anyone seeing it, and the status text and
 * progress bar beneath already answer the tap.
 */
@Composable
private fun ArrivingLoadingIndicator() {
    val arrived = LocalScreenArrived.current
    var show by remember { mutableStateOf(arrived.value) }
    LaunchedEffect(arrived) {
        snapshotFlow { arrived.value }.first { it }
        show = true
    }
    Box(modifier = Modifier.size(48.dp)) {
        AnimatedVisibility(
            visible = show,
            enter = fadeIn(tween(INDICATOR_ENTER_MS, easing = EaseOutExpo)) +
                scaleIn(tween(INDICATOR_ENTER_MS, easing = EaseOutExpo), initialScale = 0.9f)
        ) {
            LoadingIndicator(modifier = Modifier.size(48.dp))
        }
    }
}

/**
 * Stage progress that never sits still: each stage jumps to its share of the bar, then creeps
 * toward the next one, slowing as it goes, without reaching it. A determinate bar frozen at 60 %
 * for the seconds the server reads a page looked stuck; a bar that keeps moving reads as work.
 */
@Composable
private fun rememberCreepingStageProgress(stage: AiStage): State<Float> {
    val progress = remember { Animatable(stageStart(stage)) }
    LaunchedEffect(stage) {
        val start = stageStart(stage)
        // A later stage never pulls the bar back, even when the creep overshot its start.
        if (progress.value < start) progress.animateTo(start, tween(STAGE_JUMP_MS, easing = EaseOutExpo))
        val ceiling = start + (stageStart(stage, 1) - start) * CREEP_SHARE
        if (progress.value < ceiling) progress.animateTo(ceiling, tween(CREEP_MS, easing = EaseOutCirc))
    }
    return progress.asState()
}

private fun stageStart(stage: AiStage, ahead: Int = 0): Float =
    ((stage.ordinal + 1 + ahead) / STAGE_COUNT).coerceAtMost(1f)

private const val STAGE_COUNT = 5f
private const val STAGE_JUMP_MS = 320
private const val CREEP_MS = 14_000
private const val CREEP_SHARE = 0.85f
private const val INDICATOR_ENTER_MS = 240

@Composable
fun TranslatingContent(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        LoadingIndicator(modifier = Modifier.size(48.dp))
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.cmp_translating),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Nothing to show. [failure] is set when the scan failed rather than found nothing, so the app's
 * fault isn't reported as "No text extracted" and blamed on the user's document.
 */
@Composable
fun EmptyResultContent(modifier: Modifier = Modifier, failure: String? = null) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (failure != null) {
                stringResource(R.string.cmp_couldnt_read_file)
            } else {
                stringResource(R.string.cmp_no_text_extracted)
            },
            style = MaterialTheme.typography.titleMedium,
            color = if (failure != null) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = failure ?: stringResource(R.string.cmp_try_different_image),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.outline,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun BatchScanProgress(
    progress: BatchProgress,
    modifier: Modifier = Modifier
) {
    val animated by animateFloatAsState(
        targetValue = progress.fraction,
        animationSpec = tween(300),
        label = "BatchProgress"
    )
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (progress.pages) {
                // The page being read now, so the count starts at 1 and stops at the last page.
                stringResource(
                    R.string.cmp_pdf_reading_page,
                    (progress.done + 1).coerceAtMost(progress.total),
                    progress.total
                )
            } else {
                pluralStringResource(
                    R.plurals.cmp_batch_scanning,
                    progress.total,
                    progress.done.coerceAtLeast(1),
                    progress.total
                )
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(10.dp))
        LinearProgressIndicator(
            progress = { animated },
            modifier = Modifier
                .width(220.dp)
                .clip(RoundedCornerShape(50))
        )
    }
}
