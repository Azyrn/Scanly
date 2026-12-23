@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.skeler.scanely.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.skeler.scanely.R
import com.skeler.scanely.core.ai.AiRunInfo
import com.skeler.scanely.core.common.LocalReadingTextScale
import com.skeler.scanely.core.text.MarkdownParser
import com.skeler.scanely.core.text.MdBlock
import kotlin.math.roundToInt

/** The title both results screens scroll under their pinned buttons. */
@Composable
fun ResultsTitle() {
    Box(modifier = Modifier.fillMaxWidth().height(RESULT_HEADER_HEIGHT), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.scr_results_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Medium
        )
    }
}

/**
 * Section title for a results screen. Kept deliberately short so the header costs little vertical
 * space and more of the extracted text lands above the fold.
 */
@Composable
fun ResultsSectionHeader(icon: ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.size(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
fun rememberExtractedTextState(text: String): ExtractedTextState {
    val holder: ExtractedTextHolder = viewModel()
    return remember(holder, text) { holder.stateFor(text) }
}

/** Steps the reading font scale. Stays open so the reader can settle on a size by eye. */
@Composable
internal fun TextSizeMenuItem() {
    val scale = LocalReadingTextScale.current

    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            text = stringResource(R.string.pdf_stamp_numbers_text_size),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(
                onClick = scale::shrink,
                enabled = scale.canShrink,
                modifier = Modifier.size(36.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(
                    Icons.Rounded.Remove,
                    contentDescription = stringResource(R.string.cmp_smaller_text),
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = stringResource(R.string.cmp_zoom_percent, (scale.value * 100).roundToInt()),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(64.dp)
            )
            FilledTonalIconButton(
                onClick = scale::grow,
                enabled = scale.canGrow,
                modifier = Modifier.size(36.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(
                    Icons.Rounded.Add,
                    contentDescription = stringResource(R.string.cmp_bigger_text),
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            TextButton(onClick = scale::reset, enabled = scale.value != 1f) {
                Text(stringResource(R.string.cmp_reset))
            }
        }
    }
}

/** A format the preview can't produce stays visible, but says why it is off. */
@Composable
fun ExportMenuItem(
    format: TextExportFormat,
    enabled: Boolean,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = { Text(format.label) },
        enabled = enabled,
        trailingIcon = if (enabled) {
            null
        } else {
            {
                Text(
                    text = stringResource(R.string.cmp_no_table),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        onClick = onClick
    )
}

/** What a result view draws, parsed ahead so the view before it stays up until this one is ready. */
private sealed interface ResultBody {
    class Reading(val blocks: List<ReadingBlock>) : ResultBody
    class Markdown(val blocks: List<MdBlock>) : ResultBody
    class Mono(val blocks: List<String>) : ResultBody
}

private fun ResultBody.findableTexts(): List<List<String>> = when (this) {
    is ResultBody.Reading -> blocks.map { listOf(it.text) }
    is ResultBody.Markdown -> findableTexts(blocks)
    is ResultBody.Mono -> blocks.map { listOf(it) }
}

private data class ResultBodyInput(
    val text: String?,
    val markdown: Boolean,
    val mono: Boolean,
    val headings: Map<String, Int>
)

private fun ResultBodyInput.parser(): (() -> ResultBody)? = text?.let { source ->
    {
        when {
            markdown -> ResultBody.Markdown(MarkdownParser.parse(source))
            mono -> ResultBody.Mono(lineBlocks(source))
            else -> ResultBody.Reading(readingBlocks(source, headings))
        }
    }
}

/** [text] is null while the chosen view is being prepared; what was shown before stays until then. */
@Composable
fun ExtractedTextSection(
    state: ExtractedTextState,
    text: String?,
    modifier: Modifier = Modifier,
    credential: (@Composable () -> Unit)? = null,
    markdown: Boolean = false,
    mono: Boolean = false,
    images: Map<String, String> = emptyMap(),
    headings: Map<String, Int> = emptyMap(),
    find: TextFindState? = null
) {
    val shown = if (state.editing) state.draft else text
    // Counted off the main thread, and the last count stays up until the new one is ready:
    // resetting it on every change would make "0 words" flicker under the text while it is edited.
    var counts by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(shown) {
        if (shown == null) return@LaunchedEffect
        counts = computeForDisplay { shown.trim().split(Regex("\\s+")).count { it.isNotBlank() } to shown.length }
    }
    val input = ResultBodyInput(text, markdown, mono, headings)
    val body = rememberLatestValue(input, input.parser())
    LaunchedEffect(find, find?.isOpen, body) {
        if (find != null && find.isOpen && body != null) find.search { body.findableTexts() }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        if (credential != null && !state.editing) {
            credential()
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (state.editing) {
            EditableReadableText(value = state.draft, onValueChange = { state.draft = it })
        } else {
            CompositionLocalProvider(LocalTextFind provides find) {
                when (body) {
                    is ResultBody.Reading -> ReadableTextContent(body.blocks)
                    is ResultBody.Markdown -> MarkdownContent(body.blocks, images = images)
                    is ResultBody.Mono -> CodeTextContent(body.blocks)
                    null -> Unit
                }
            }
        }

        // Never above an empty body: the count alone would jump down when the text arrives.
        counts?.takeIf { state.editing || body != null }?.let { (words, chars) ->
            Text(
                text = stringResource(
                    R.string.cmp_word_char_counts,
                    pluralStringResource(R.plurals.cmp_word_count, words, words),
                    pluralStringResource(R.plurals.cmp_char_count, chars, chars)
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
fun CredentialBadge(
    runInfo: AiRunInfo,
    modifier: Modifier = Modifier
) {
    val content = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.Cloud,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(13.dp)
        )
        Spacer(modifier = Modifier.size(6.dp))
        Text(
            // The user's own provider answered, never Scanly's: name theirs.
            text = "${runInfo.provider} · ${runInfo.model}",
            style = MaterialTheme.typography.labelSmall,
            color = content.copy(alpha = 0.85f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun ExportMenu(
    expanded: Boolean,
    formats: List<TextExportFormat>,
    disabledFormats: Set<TextExportFormat>,
    onSelect: (TextExportFormat) -> Unit,
    onDismiss: () -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = DpOffset(52.dp, 8.dp),
        shape = RoundedCornerShape(12.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp,
        modifier = Modifier.width(184.dp)
    ) {
        Text(
            text = stringResource(R.string.cmp_save_as),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 6.dp)
        )
        formats.forEach { format ->
            val enabled = format !in disabledFormats
            DropdownMenuItem(
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 20.dp),
                text = {
                    Text(
                        text = format.label,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                },
                trailingIcon = if (enabled) {
                    null
                } else {
                    {
                        Text(
                            text = stringResource(R.string.cmp_no_table),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                onClick = { onSelect(format) }
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
    }
}
