package com.skeler.scanely.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PostAdd
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import com.skeler.scanely.R

@Composable
fun LanguageChipRow(
    cachedLanguages: List<String>,
    currentLanguage: String?,
    showLanguageMenu: Boolean,
    onShowLanguageMenu: () -> Unit,
    onDismissLanguageMenu: () -> Unit,
    onSelectOriginal: () -> Unit,
    onSelectCached: (String) -> Unit,
    allLanguages: List<String>,
    onNewLanguageSelected: (String) -> Unit,
    onComposeText: () -> Unit,
    modifier: Modifier = Modifier,
    showMarkdown: Boolean = false,
    markdownSelected: Boolean = false,
    onSelectMarkdown: () -> Unit = {},
    showJson: Boolean = false,
    jsonSelected: Boolean = false,
    onSelectJson: () -> Unit = {},
    /** False while translation is switched off server-side; cached translations still show. */
    showTranslate: Boolean = true,
    /** Space before the first chip and after the last; the row itself runs from edge to edge. */
    contentPadding: Dp = 0.dp
) {
    val structuredView = markdownSelected || jsonSelected
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = contentPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = currentLanguage == null && !structuredView,
            onClick = onSelectOriginal,
            label = {
                // Beside a translation this chip is the way back to the scan's own language.
                val label = if (cachedLanguages.isEmpty()) R.string.tx_fmt_text else R.string.cmp_chip_original
                Text(stringResource(label))
            }
        )

        if (showMarkdown) {
            FilterChip(
                selected = markdownSelected,
                onClick = onSelectMarkdown,
                label = { Text("Markdown") }
            )
        }

        if (showJson) {
            FilterChip(
                selected = jsonSelected,
                onClick = onSelectJson,
                label = { Text("JSON") }
            )
        }

        cachedLanguages.forEach { language ->
            FilterChip(
                selected = currentLanguage == language && !structuredView,
                onClick = { onSelectCached(language) },
                label = { Text(language) }
            )
        }

        if (showTranslate) {
            Box {
                FilterChip(
                    selected = false,
                    onClick = onShowLanguageMenu,
                    label = { Text(stringResource(R.string.cmp_chip_translate)) }
                )

                DropdownMenu(
                    expanded = showLanguageMenu,
                    onDismissRequest = onDismissLanguageMenu
                ) {
                    allLanguages.filterNot { it in cachedLanguages }.forEach { language ->
                        DropdownMenuItem(
                            text = { Text(language) },
                            onClick = { onNewLanguageSelected(language) }
                        )
                    }
                }
            }
        }

        AssistChip(
            onClick = onComposeText,
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.PostAdd,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            },
            label = { Text(stringResource(R.string.cmp_chip_text_to_pdf)) }
        )
    }
}

/** Lets one row of a padded column reach both screen edges, by the column's own [margin]. */
fun Modifier.bleed(margin: Dp): Modifier = layout { measurable, constraints ->
    val extra = margin.roundToPx() * 2
    val placeable = measurable.measure(constraints.offset(horizontal = extra))
    layout(placeable.width - extra, placeable.height) { placeable.place(-extra / 2, 0) }
}
