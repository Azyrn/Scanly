@file:OptIn(ExperimentalMaterial3Api::class)

package com.skeler.scanely.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.skeler.scanely.R
import com.skeler.scanely.core.ai.AllowanceReason
import com.skeler.scanely.core.ai.PageRange
import com.skeler.scanely.core.pdftools.organize.PageRanges

/**
 * Separate groups one page range may have: worker/src/pages.ts MAX_SELECTION_PARTS. Choices are
 * sent as compact ranges ("1-100"), so only scattered single pages come near it.
 */
private const val MAX_RANGE_PARTS = 64

/** What the picker chooses from: the pages of one PDF, or photos picked for one scan. */
sealed interface PickerItems {
    val count: Int

    data class PdfPages(val fileName: String, override val count: Int) : PickerItems

    data class Photos(val uris: List<android.net.Uri>) : PickerItems {
        override val count: Int get() = uris.size
    }
}

/** The page ceiling the picker enforces, why, and what a page costs (null: nothing, on the user's own model). */
data class PickerLimit(val pages: Int, val reason: AllowanceReason, val creditsPerPage: Int?)

/**
 * Chooses which pages of a PDF, or which of the photos picked, one AI Scan reads.
 *
 * Pages are the billing unit, so scanning five pages of a two-hundred-page contract costs five, and
 * a file over [limit] is offered in parts rather than refused. The first [limit] are chosen to start
 * with; a range or single taps change that. [onConfirm] gets the chosen 1-based numbers.
 */
@Composable
fun PagePickerDialog(
    items: PickerItems,
    limit: PickerLimit,
    onConfirm: (Set<Int>) -> Unit,
    onDismiss: () -> Unit,
    /** The file's name, when it is one of several picked together. */
    subtitle: String? = null,
) {
    val total = items.count
    val ceiling = limit.pages.coerceIn(0, total)
    val photos = items is PickerItems.Photos
    // Keyed on the items: files picked together reuse this dialog, and each starts from its own pages.
    var spec by rememberSaveable(items) { mutableStateOf(specOf((1..ceiling).toSet())) }
    var blocked by remember(items) { mutableStateOf<Blocked?>(null) }
    val parsed = remember(spec, total) { if (spec.isBlank()) emptyList() else PageRange.parse(spec, total) }
    val selected = parsed?.toSet().orEmpty()
    val tooMany = selected.size > ceiling
    val pieces = remember(selected) { PageRanges.compact(selected).size }
    val canScan = parsed != null && selected.isNotEmpty() && !tooMany && pieces <= MAX_RANGE_PARTS

    fun toggle(page: Int) {
        val next = if (page in selected) selected - page else selected + page
        blocked = when {
            page !in selected && selected.size >= ceiling -> Blocked.LIMIT
            PageRanges.compact(next).size > MAX_RANGE_PARTS -> Blocked.PIECES
            else -> null
        }
        if (blocked == null) spec = specOf(next)
    }

    BasicAlertDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(32.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Text(
                    text = stringResource(
                        if (photos) R.string.cmp_photo_picker_title else R.string.cmp_page_range_title
                    ),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                subtitle?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = intro(items, ceiling),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                reason(limit.reason, ceiling)?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }

                if (!photos) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = spec,
                        onValueChange = { spec = it; blocked = null },
                        singleLine = true,
                        isError = parsed == null || tooMany,
                        // Page numbers read left to right in every language, Arabic included.
                        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
                        label = { Text(stringResource(R.string.pdf_tool_split_ranges_label)) },
                        placeholder = { Text(stringResource(R.string.cmp_page_range_example)) },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = status(
                            photos,
                            parsed == null,
                            tooMany || blocked == Blocked.LIMIT,
                            pieces > MAX_RANGE_PARTS || blocked == Blocked.PIECES,
                            selected.size,
                            ceiling,
                            total
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (canScan && blocked == null) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        blocked = null
                        spec = if (selected.isEmpty()) specOf((1..ceiling).toSet()) else ""
                    }) {
                        Text(
                            if (selected.isEmpty()) {
                                pluralStringResource(R.plurals.cmp_page_picker_select_first, ceiling, ceiling)
                            } else {
                                stringResource(R.string.cmp_page_picker_clear)
                            }
                        )
                    }
                }

                LazyVerticalGrid(
                    columns = GridCells.Adaptive(if (photos) 72.dp else 52.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 264.dp)
                ) {
                    items(total, key = { it }) { index ->
                        val page = index + 1
                        PickerTile(
                            page = page,
                            photo = (items as? PickerItems.Photos)?.uris?.get(index),
                            selected = page in selected,
                            onToggle = { toggle(page) }
                        )
                    }
                }

                limit.creditsPerPage?.let { perPage ->
                    Spacer(Modifier.height(10.dp))
                    val n = selected.size
                    Text(
                        text = if (perPage == 0) {
                            pluralStringResource(R.plurals.cmp_page_picker_trial_cost, n, n)
                        } else {
                            pluralStringResource(R.plurals.cmp_page_picker_credits, n * perPage, n * perPage)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Spacer(Modifier.height(16.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilledTonalButton(
                        onClick = onDismiss,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        modifier = Modifier.weight(1f).height(52.dp)
                    ) {
                        Text(stringResource(R.string.chat_cancel))
                    }
                    Button(
                        onClick = { onConfirm(selected) },
                        enabled = canScan,
                        modifier = Modifier.weight(1f).height(52.dp)
                    ) {
                        Text(stringResource(R.string.cmp_page_range_scan_count, selected.size))
                    }
                }
            }
        }
    }
}

private enum class Blocked { LIMIT, PIECES }

private fun specOf(pages: Set<Int>): String = PageRanges.spec(PageRanges.compact(pages))

/** [pages] as the range the server and the user's own endpoint take, or null for every page of [total]. */
fun rangeFor(pages: Set<Int>, total: Int): String? =
    if (pages.size == total) null else specOf(pages)

@Composable
private fun intro(items: PickerItems, ceiling: Int): String = when (items) {
    is PickerItems.PdfPages -> if (items.count > ceiling) {
        pluralStringResource(R.plurals.cmp_page_picker_pdf_over, items.count, items.count, ceiling)
    } else {
        pluralStringResource(R.plurals.cmp_page_range_intro, items.count, items.fileName, items.count)
    }
    is PickerItems.Photos ->
        pluralStringResource(R.plurals.cmp_page_picker_photos_over, items.count, items.count, ceiling)
}

/** Why the ceiling is below the plan's pages per scan, or null when the plan is what sets it. */
@Composable
private fun reason(reason: AllowanceReason, ceiling: Int): String? = when (reason) {
    AllowanceReason.PLAN -> null
    AllowanceReason.DAILY_PAGES -> pluralStringResource(R.plurals.cmp_page_picker_reason_daily, ceiling, ceiling)
    AllowanceReason.CREDITS -> pluralStringResource(R.plurals.cmp_page_picker_reason_credits, ceiling, ceiling)
    AllowanceReason.EXTRACTION -> pluralStringResource(R.plurals.cmp_page_picker_reason_extraction, ceiling, ceiling)
    AllowanceReason.TRIAL -> pluralStringResource(R.plurals.cmp_page_picker_reason_trial, ceiling, ceiling)
}

@Composable
@Suppress("LongParameterList")
private fun status(
    photos: Boolean,
    unreadable: Boolean,
    overLimit: Boolean,
    tooManyPieces: Boolean,
    chosen: Int,
    ceiling: Int,
    total: Int
): String = when {
    unreadable -> stringResource(R.string.cmp_page_range_use_numbers, total)
    overLimit && photos -> pluralStringResource(R.plurals.cmp_photo_picker_pick_up_to, ceiling, ceiling)
    overLimit -> pluralStringResource(R.plurals.cmp_page_range_pick_up_to, ceiling, ceiling, total)
    tooManyPieces -> stringResource(R.string.cmp_page_picker_too_many_pieces)
    photos -> pluralStringResource(R.plurals.cmp_photo_picker_n_of_total, total, chosen, total)
    else -> pluralStringResource(R.plurals.cmp_page_range_n_of_total, total, chosen, total)
}

@Composable
private fun PickerTile(page: Int, photo: android.net.Uri?, selected: Boolean, onToggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val label = stringResource(
        if (photo != null) R.string.cmp_photo_picker_photo_label else R.string.cmp_page_picker_page_label,
        page
    )
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) colors.primaryContainer else colors.surfaceContainerHighest,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
        border = if (selected) BorderStroke(2.dp, colors.primary) else null,
        modifier = Modifier
            .aspectRatio(if (photo != null) 0.75f else 1f)
            .clip(RoundedCornerShape(12.dp))
            .toggleable(value = selected, role = Role.Checkbox, onValueChange = { onToggle() })
            .semantics { contentDescription = label }
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (photo != null) {
                AsyncImage(
                    model = photo,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(text = "$page", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
            }
            if (selected) {
                Surface(
                    shape = CircleShape,
                    color = colors.primary,
                    contentColor = colors.onPrimary,
                    modifier = Modifier.align(Alignment.TopEnd).padding(3.dp).size(16.dp)
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.padding(2.dp))
                }
            }
        }
    }
}
