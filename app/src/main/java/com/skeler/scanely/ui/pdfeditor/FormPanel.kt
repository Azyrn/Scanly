/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
@file:OptIn(ExperimentalMaterial3Api::class)

package com.skeler.scanely.ui.pdfeditor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.TextFormat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.skeler.scanely.R
import com.skeler.scanely.core.pdfeditor.form.FormDetail
import com.skeler.scanely.core.pdfeditor.form.FormField
import com.skeler.scanely.core.pdfeditor.form.FormFieldType
import com.skeler.scanely.core.pdfeditor.form.FormFormat
import com.skeler.scanely.core.pdfeditor.form.FormInput
import com.skeler.scanely.core.pdfeditor.form.FormMark
import com.skeler.scanely.core.pdfeditor.form.answerable
import com.skeler.scanely.core.pdfeditor.form.detail
import com.skeler.scanely.core.pdfeditor.form.printDate
import com.skeler.scanely.core.pdfeditor.model.OfficialFont
import com.skeler.scanely.core.pdfeditor.model.TypedLook
import java.util.Calendar
import java.util.TimeZone

/**
 * Types one field of a form, over the tools at the bottom of the page editor. The page above
 * zooms to the field meanwhile, so the answer is written next to its question. On a screen that [isLow],
 * a phone on its side, all of it is one row, or the keyboard would leave nothing of the page.
 */
@Composable
fun FormEntryPanel(
    entry: FormEntry,
    hasPrevious: Boolean,
    hasNext: Boolean,
    isLow: Boolean,
    onDraft: (String) -> Unit,
    onLook: (TypedLook) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onDone: () -> Unit
) {
    val field = entry.field
    val isLeftToRight = LocalLayoutDirection.current == LayoutDirection.Ltr
    val takesTyping = field.type == FormFieldType.TEXT || field.allowsOwnText
    val isOneRow = isLow && takesTyping
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = if (isLow) 4.dp else 8.dp)
    ) {
        // One row for all of it: what the panel doesn't take, the page keeps above the keyboard.
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isOneRow) {
                FieldText(entry, hasNext, isLow = true, onDraft, onNext, onDone, Modifier.weight(1f))
            } else {
                Text(
                    text = field.title,
                    style = MaterialTheme.typography.titleSmall,
                    // On the panel's own side, whichever script the label is in.
                    textAlign = if (isLeftToRight) TextAlign.Left else TextAlign.Right,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            if (isOneRow) LookMenu(entry, onLook)
            if (!takesTyping && entry.draft.isNotEmpty()) ClearButton { onDraft("") }
            if (hasNext) TextButton(onClick = onDone) { Text(stringResource(R.string.pdf_tool_done)) }
            IconButton(onClick = onPrevious, enabled = hasPrevious) {
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = stringResource(R.string.pdf_form_previous)
                )
            }
            Button(onClick = if (hasNext) onNext else onDone) {
                Text(stringResource(if (hasNext) R.string.pdf_form_next else R.string.pdf_tool_done))
            }
        }
        if (takesTyping && !isOneRow) {
            LookRow(entry, onLook)
            FieldText(entry, hasNext, isLow = false, onDraft, onNext, onDone)
        }
        if (field.type == FormFieldType.CHOICE) {
            val height = when {
                isOneRow -> 48.dp
                isLow -> 144.dp
                else -> 240.dp
            }
            FieldOptions(field, entry.draft, onDraft, Modifier.heightIn(max = height))
        }
    }
}

/** The fonts offered for a form, each under its own name and that of the font everyone knows it by. */
private val FORM_FONTS = listOf(
    OfficialFont.CALIBRI_LIKE to "Carlito (Calibri)",
    OfficialFont.SERIF to "Liberation Serif (Times New Roman)",
    OfficialFont.SANS to "Liberation Sans (Arial)"
)

/** Font and size of what is typed. Auto follows the print around the place, and shows what size that gave. */
@Composable
private fun LookRow(entry: FormEntry, onLook: (TypedLook) -> Unit) = Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = Modifier.horizontalScroll(rememberScrollState())
) {
    val look = entry.look
    FilterChip(
        selected = look == TypedLook(),
        onClick = { onLook(TypedLook()) },
        label = { Text(stringResource(R.string.pdf_form_font_auto)) }
    )
    SizeStepper(entry.sizePt) { onLook(look.copy(sizePt = it)) }
    FORM_FONTS.forEach { (font, name) ->
        FilterChip(
            selected = look.font == font,
            onClick = { onLook(look.copy(font = font)) },
            label = { Text(name) }
        )
    }
}

/** The same behind one button, for a screen without room for another row. */
@Composable
private fun LookMenu(entry: FormEntry, onLook: (TypedLook) -> Unit) = Box {
    var isOpen by remember { mutableStateOf(false) }
    val look = entry.look
    IconButton(onClick = { isOpen = true }) {
        Icon(Icons.Rounded.TextFormat, contentDescription = stringResource(R.string.pdf_form_font))
    }
    // Without the focus the keyboard stays, and with it the place on the page.
    DropdownMenu(
        expanded = isOpen,
        onDismissRequest = { isOpen = false },
        properties = PopupProperties(focusable = false)
    ) {
        LookItem(stringResource(R.string.pdf_form_font_auto), look == TypedLook()) { onLook(TypedLook()) }
        FORM_FONTS.forEach { (font, name) ->
            LookItem(name, look.font == font) { onLook(look.copy(font = font)) }
        }
        SizeStepper(entry.sizePt) { onLook(look.copy(sizePt = it)) }
    }
}

@Composable
private fun LookItem(name: String, isChosen: Boolean, onClick: () -> Unit) = DropdownMenuItem(
    text = { Text(name) },
    trailingIcon = if (isChosen) {
        { Icon(Icons.Rounded.Check, contentDescription = null) }
    } else {
        null
    },
    onClick = onClick,
    modifier = Modifier.semantics { selected = isChosen }
)

private val FormField.title: String get() = if (isRequired) "$label *" else label

@Composable
private fun ClearButton(onClick: () -> Unit) = IconButton(onClick = onClick) {
    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.id_watermark_clear))
}

@Composable
private fun FieldText(
    entry: FormEntry,
    hasNext: Boolean,
    isLow: Boolean,
    onDraft: (String) -> Unit,
    onNext: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val field = entry.field
    val focus = remember { FocusRequester() }
    // Kept here and not read back from the view model, or fast typing would lose the cursor.
    var text by remember(field.name) { mutableStateOf(entry.draft.asInput()) }
    if (text.text != entry.draft) text = entry.draft.asInput()
    var showCalendar by remember(field.name) { mutableStateOf(false) }
    LaunchedEffect(field.name) { focus.requestFocus() }

    val isMultiline = field.input == FormInput.MULTILINE
    val datePattern = (field.format as? FormFormat.Date)?.pattern
    val detail = field.detail
    val count: (@Composable () -> Unit)? = if (field.maxLength > 0) {
        { Text("${text.text.length} / ${field.maxLength}") }
    } else {
        null
    }
    OutlinedTextField(
        value = text,
        onValueChange = { typed ->
            if (field.maxLength == 0 || typed.text.length <= field.maxLength || typed.text.length < text.text.length) {
                text = typed
                onDraft(typed.text)
            }
        },
        textStyle = LocalTextStyle.current.copy(
            textDirection = if (entry.isRightToLeft) TextDirection.ContentOrRtl else TextDirection.ContentOrLtr
        ),
        label = if (isLow) {
            { Text(field.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        } else {
            null
        },
        placeholder = datePattern?.let { { Text(it) } },
        trailingIcon = {
            Row {
                if (entry.draft.isNotEmpty()) ClearButton { onDraft("") }
                if (datePattern != null) {
                    IconButton(onClick = { showCalendar = true }) {
                        Icon(
                            Icons.Rounded.CalendarMonth,
                            contentDescription = stringResource(R.string.pdf_form_pick_date)
                        )
                    }
                }
            }
        },
        suffix = count.takeIf { isLow },
        supportingText = count.takeUnless { isLow },
        visualTransformation = if (field.input == FormInput.PASSWORD) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        singleLine = !isMultiline,
        maxLines = if (isMultiline && !isLow) MULTILINE_ROWS else 1,
        keyboardOptions = KeyboardOptions(
            capitalization = if (field.input == FormInput.TEXT && detail != FormDetail.EMAIL) {
                KeyboardCapitalization.Sentences
            } else {
                KeyboardCapitalization.None
            },
            keyboardType = field.keyboard(detail),
            imeAction = when {
                isMultiline -> ImeAction.Default
                hasNext -> ImeAction.Next
                else -> ImeAction.Done
            }
        ),
        keyboardActions = KeyboardActions(onNext = { onNext() }, onDone = { onDone() }),
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focus)
            .semantics { detail?.let { contentType = it.contentType } }
    )

    if (showCalendar && datePattern != null) {
        CalendarDialog(
            onPick = { year, month, day ->
                showCalendar = false
                onDraft(printDate(datePattern, year, month, day))
            },
            onDismiss = { showCalendar = false }
        )
    }
}

private fun String.asInput() = TextFieldValue(this, TextRange(length))

private fun FormField.keyboard(detail: FormDetail?): KeyboardType = when {
    input == FormInput.NUMBER -> KeyboardType.Decimal
    input == FormInput.PASSWORD -> KeyboardType.Password
    detail == FormDetail.EMAIL -> KeyboardType.Email
    detail == FormDetail.PHONE -> KeyboardType.Phone
    else -> KeyboardType.Text
}

private val FormDetail.contentType: ContentType
    get() = when (this) {
        FormDetail.FULL_NAME -> ContentType.PersonFullName
        FormDetail.FIRST_NAME -> ContentType.PersonFirstName
        FormDetail.LAST_NAME -> ContentType.PersonLastName
        FormDetail.EMAIL -> ContentType.EmailAddress
        FormDetail.PHONE -> ContentType.PhoneNumber
        FormDetail.BIRTH_DATE -> ContentType.BirthDateFull
        FormDetail.STREET -> ContentType.AddressStreet
        FormDetail.POSTCODE -> ContentType.PostalCode
        FormDetail.CITY -> ContentType.AddressLocality
        FormDetail.COUNTRY -> ContentType.AddressCountry
    }

@Composable
private fun CalendarDialog(onPick: (year: Int, month: Int, day: Int) -> Unit, onDismiss: () -> Unit) {
    // The picker speaks UTC midnights whatever the phone's own time zone; it starts on the phone's own today.
    val state = rememberDatePickerState(System.currentTimeMillis().let { it + TimeZone.getDefault().getOffset(it) })
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedDateMillis != null,
                onClick = {
                    val day = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
                    day.timeInMillis = state.selectedDateMillis ?: return@TextButton
                    onPick(day.get(Calendar.YEAR), day.get(Calendar.MONTH) + 1, day.get(Calendar.DAY_OF_MONTH))
                }
            ) { Text(stringResource(R.string.pdf_tool_done)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.chat_cancel)) } }
    ) {
        DatePicker(state)
    }
}

@Composable
private fun FieldOptions(field: FormField, draft: String, onDraft: (String) -> Unit, modifier: Modifier) {
    val chosen = draft.split('\n').filter { it.isNotEmpty() }
    LazyColumn(modifier = modifier.fillMaxWidth()) {
        items(field.options) { option ->
            val isChosen = option.value in chosen
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(role = if (field.isMultiSelect) Role.Checkbox else Role.RadioButton) {
                        onDraft(
                            when {
                                !field.isMultiSelect -> option.value
                                isChosen -> (chosen - option.value).joinToString("\n")
                                // In the list's own order, as the form would store them.
                                else -> field.options.map { it.value }
                                    .filter { it in chosen || it == option.value }
                                    .joinToString("\n")
                            }
                        )
                    }
                    .semantics { selected = isChosen }
            ) {
                Text(option.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                if (isChosen) {
                    Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

/** What the strip above the tools offers while a form is filled in. */
@Composable
fun FormStrip(
    state: PageEditorUiState,
    isSearching: Boolean,
    onMark: (FormMark?) -> Unit,
    onTextSize: (Float) -> Unit,
    onSave: () -> Unit
) {
    val form = state.form
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            form != null && form.fillable.isNotEmpty() -> {
                Button(onClick = onSave) { Text(stringResource(R.string.pdf_tool_save)) }
                Hint(
                    if (state.filledFields == 0) {
                        stringResource(R.string.pdf_form_tap_box)
                    } else {
                        stringResource(R.string.pdf_form_filled_count, state.filledFields, form.answerable.size)
                    }
                )
            }
            else -> {
                val hasPlaces = state.paper.values.any { it.fields.isNotEmpty() }
                Button(onClick = onSave, enabled = state.canUndo) { Text(stringResource(R.string.pdf_tool_save)) }
                if (!state.canUndo && hasPlaces) Hint(stringResource(R.string.pdf_form_tap_box))
                MarkChip(state.mark == null, stringResource(R.string.tx_fmt_text)) { onMark(null) }
                MarkChip(state.mark == FormMark.TICK, "✓") { onMark(FormMark.TICK) }
                MarkChip(state.mark == FormMark.CROSS, "✕") { onMark(FormMark.CROSS) }
                MarkChip(state.mark == FormMark.DOT, "●") { onMark(FormMark.DOT) }
                // Text has its size chosen while it is typed, where it can be seen.
                if (state.mark != null) SizeStepper(state.markSizePt, onTextSize)
                if (!hasPlaces && !isSearching) Hint(stringResource(R.string.pdf_form_tap_line))
            }
        }
    }
}

@Composable
private fun MarkChip(isSelected: Boolean, label: String, onClick: () -> Unit) =
    FilterChip(selected = isSelected, onClick = onClick, label = { Text(label) })

/** Asks whether the saved copy stays a form. */
@Composable
fun SaveFormDialog(missing: Int, canStayEditable: Boolean, onSave: (lock: Boolean) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pdf_form_save_title)) },
        text = {
            Column {
                if (missing > 0) {
                    Text(
                        text = stringResource(R.string.pdf_form_missing, missing),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                }
                SaveChoice(
                    title = stringResource(R.string.pdf_form_save_editable),
                    detail = stringResource(R.string.pdf_form_save_editable_detail),
                    isEnabled = canStayEditable
                ) { onSave(false) }
                SaveChoice(
                    title = stringResource(R.string.pdf_form_save_locked),
                    detail = stringResource(R.string.pdf_form_save_locked_detail),
                    isEnabled = true
                ) { onSave(true) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.chat_cancel)) } }
    )
}

@Composable
private fun SaveChoice(title: String, detail: String, isEnabled: Boolean, onClick: () -> Unit) {
    val alpha = if (isEnabled) 1f else DISABLED_ALPHA
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = isEnabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 12.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha)
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)
        )
    }
}

private const val MULTILINE_ROWS = 4
private const val DISABLED_ALPHA = 0.38f
