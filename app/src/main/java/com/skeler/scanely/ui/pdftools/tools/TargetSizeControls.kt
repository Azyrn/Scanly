/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.ui.pdftools.tools

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.skeler.scanely.R
import java.text.NumberFormat

/** Decimal units, as Android shows file sizes: under 1 MB here is under 1 MB for every site that asks for it. */
internal enum class SizeUnit(val bytes: Long, @StringRes val label: Int) {
    KB(1_000L, R.string.pe_unit_kb),
    MB(1_000_000L, R.string.pe_unit_mb)
}

/** What the user asked for, exactly as typed, so a half-typed number is never rewritten under them. */
internal data class TargetSize(val amount: String, val unit: SizeUnit) {
    /** Null until it is a size above zero. */
    val bytes: Long?
        get() = asciiDecimal(amount).toDoubleOrNull()?.let { (it * unit.bytes).toLong() }?.takeIf { it > 0 }

    companion object {
        val PRESETS_MB = listOf(1, 2, 5, 10)

        /** The largest preset the file does not meet yet, or half its size when it is under all of them. */
        fun suggestedFor(sizeBytes: Long): TargetSize {
            val preset = PRESETS_MB.lastOrNull { it * SizeUnit.MB.bytes < sizeBytes }
            if (preset != null) return TargetSize(preset.toString(), SizeUnit.MB)
            return TargetSize((sizeBytes / (2 * SizeUnit.KB.bytes)).coerceAtLeast(1).toString(), SizeUnit.KB)
        }
    }
}

private const val MAX_AMOUNT_LENGTH = 6
private const val DECIMAL_RADIX = 10
private const val DECIMAL_MARKS = ".,\u066B"

/** Keyboards type the user's own digits and decimal mark; both are kept on screen and read here. */
internal fun asciiDecimal(typed: String): String = buildString {
    typed.forEach { char ->
        when {
            char in DECIMAL_MARKS -> append('.')
            char.isDigit() -> append(Character.digit(char, DECIMAL_RADIX))
        }
    }
}

private fun amountOnly(typed: String): String =
    typed.filter { it.isDigit() || it in DECIMAL_MARKS }.take(MAX_AMOUNT_LENGTH)

/** The common upload limits as chips, and a box for any other. A limit the file already meets is greyed out. */
@Composable
internal fun TargetSizeControls(
    target: TargetSize,
    sizeBytes: Long,
    onChange: (TargetSize) -> Unit,
    modifier: Modifier = Modifier
) {
    val focus = LocalFocusManager.current
    val alreadyFits = (target.bytes ?: 0) >= sizeBytes
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(GAP)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(GAP)) {
            TargetSize.PRESETS_MB.forEach { megabytes ->
                val bytes = megabytes * SizeUnit.MB.bytes
                FilterChip(
                    selected = target.bytes == bytes,
                    onClick = {
                        focus.clearFocus()
                        onChange(TargetSize(megabytes.toString(), SizeUnit.MB))
                    },
                    enabled = bytes < sizeBytes,
                    label = {
                        Text(
                            stringResource(
                                R.string.pdf_tool_compress_fit_preset,
                                NumberFormat.getIntegerInstance().format(megabytes),
                                stringResource(SizeUnit.MB.label)
                            )
                        )
                    }
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(FIELD_GAP),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = target.amount,
                onValueChange = { onChange(target.copy(amount = amountOnly(it))) },
                label = { Text(stringResource(R.string.pdf_tool_compress_fit_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier.weight(1f)
            )
            SingleChoiceSegmentedButtonRow {
                SizeUnit.entries.forEachIndexed { index, unit ->
                    SegmentedButton(
                        selected = target.unit == unit,
                        onClick = { onChange(target.copy(unit = unit)) },
                        shape = SegmentedButtonDefaults.itemShape(index, SizeUnit.entries.size),
                        icon = {},
                        label = { Text(stringResource(unit.label)) }
                    )
                }
            }
        }
        if (alreadyFits) Text(stringResource(R.string.pdf_tool_compress_fit_already))
    }
}

private val GAP = 8.dp
private val FIELD_GAP = 12.dp
