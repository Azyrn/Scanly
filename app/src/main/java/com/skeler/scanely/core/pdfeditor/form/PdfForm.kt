/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max

enum class FormFieldType { TEXT, CHECK_BOX, RADIO, CHOICE, SIGNATURE, BUTTON }

/** What a text field's own format asks for, as far as it helps typing. */
enum class FormInput { TEXT, MULTILINE, NUMBER, DATE, PASSWORD }

/** A choice as the file stores it ([value]) and as the form shows it ([label]). */
data class FormOption(val value: String, val label: String)

/** The text settings of a field (its /DA). A [sizePt] of zero leaves the size to the box. */
data class FormTextStyle(val face: PrintFace, val sizePt: Float, val argb: Int)

/** Where one box of a field sits and how it looks. [page] and [index] name it to `Qpdf.nativeFillForm`. */
data class FormWidget(
    val page: Int,
    val index: Int,
    /** Page points from the top left of the page as shown, like every [com.skeler.scanely.core.pdfeditor.model.PdfEdit]. */
    val box: Rect,
    /** The box as its content sees it: not the shown [box] when the page or the field is turned. */
    val widthPt: Float = box.width,
    val heightPt: Float = box.height,
    val isHidden: Boolean = false,
    /** For check boxes and radio buttons: the field value that switches this one on. */
    val state: String = "",
    /** Whether the file already holds a drawing of it (for a button: of its switched-on state). */
    val isDrawn: Boolean = false,
    val mark: String = "",
    val fillArgb: Int? = null,
    val borderArgb: Int? = null,
    val borderWidthPt: Float = 1f,
    val isUnderlined: Boolean = false
)

data class FormField(
    /** The full dotted name; several boxes with one name are one field and always hold one value. */
    val name: String,
    val type: FormFieldType,
    val label: String,
    val value: String,
    val widgets: List<FormWidget>,
    val style: FormTextStyle = FormTextStyle(PrintFace(), 0f, BLACK),
    val input: FormInput = FormInput.TEXT,
    val options: List<FormOption> = emptyList(),
    /** Zero for no limit. */
    val maxLength: Int = 0,
    /** 0 left, 1 centre, 2 right. */
    val align: Int = 0,
    val isRequired: Boolean = false,
    val isReadOnly: Boolean = false,
    /** One character per cell across the box, as for a postcode or an account number. */
    val isComb: Boolean = false,
    /** A choice shown as an open list rather than a drop-down. */
    val isList: Boolean = false,
    val isMultiSelect: Boolean = false,
    /** A drop-down that also takes typed text. */
    val allowsOwnText: Boolean = false,
    val canSwitchOff: Boolean = true,
    /** How the form writes what is typed: decimals, a currency, a date layout. */
    val format: FormFormat? = null,
    /** How the form works this field out from others. */
    val calculation: FormCalculation? = null,
    /** The form hides this field for as long as all of these are empty; empty when it has no such rule. */
    val hiddenWhileEmpty: List<String> = emptyList()
) {
    val isFillable: Boolean
        get() = !isReadOnly && type != FormFieldType.BUTTON && widgets.any { !it.isHidden }

    val takesText: Boolean get() = type == FormFieldType.TEXT || type == FormFieldType.CHOICE

    /** What the box shows for [value]: a choice or a number is stored under one text and shown under another. */
    fun shown(value: String): String = when (type) {
        FormFieldType.CHOICE -> options.firstOrNull { it.value == value }?.label ?: value
        FormFieldType.TEXT -> format?.shown(value) ?: value
        else -> value
    }

    /** [current] after a tap on [widget] of a check box or radio button. */
    fun toggled(current: String, widget: FormWidget): String {
        val state = widget.onState
        return if (current == state && canSwitchOff) OFF else state
    }

    companion object {
        const val OFF = "Off"
        internal const val BLACK = 0xFF000000.toInt()
    }
}

/** The value a check box or radio button takes when it is on; the usual one when the file names none. */
val FormWidget.onState: String get() = state.ifEmpty { "Yes" }

/** The form of one PDF. Immutable: typed values are staged as edits, never written back here. */
data class PdfForm(
    val fields: List<FormField>,
    /** The file leaves drawing its fields to the viewer, so on saving every one needs a drawing. */
    val needsDrawing: Boolean = false,
    /** Only an XFA form, Adobe's own format, which nothing but Acrobat can show. */
    val isXfaOnly: Boolean = false,
    /** The names of the fields the form works out itself, in the order it does. */
    private val order: List<String> = emptyList()
) {
    val fillable: List<FormField> = fields.filter { it.isFillable }

    private val byName = fields.associateBy { it.name }

    val calculated: List<FormField> =
        (order.mapNotNull(byName::get) + fields).distinct().filter { it.calculation != null }

    fun field(name: String): FormField? = byName[name]

    fun value(name: String, typed: Map<String, String>): String = typed[name] ?: byName[name]?.value.orEmpty()

    /** The box under [point], or the nearest one within reach of a finger. */
    fun at(page: Int, point: Offset, reachPt: Float = REACH_PT): Pair<FormField, FormWidget>? =
        fillable
            .flatMap { field -> field.widgets.filter { it.page == page && !it.isHidden }.map { field to it } }
            .map { it to it.second.box.distanceTo(point) }
            .filter { it.second <= reachPt }
            // Inside two boxes at once, the smaller is the one meant.
            .minWithOrNull(compareBy({ it.second }, { it.first.second.box.width * it.first.second.box.height }))
            ?.first

    /** The next field to type into after [name], in the order the pages list their boxes. */
    fun after(name: String): FormField? = beside(name, 1)

    /** The field to type into that comes before [name]. */
    fun before(name: String): FormField? = beside(name, -1)

    private fun beside(name: String, step: Int): FormField? {
        val typed = fillable.filter { it.takesText }
        return typed.indexOfFirst { it.name == name }.takeIf { it >= 0 }?.let { typed.getOrNull(it + step) }
    }

    companion object {
        private const val REACH_PT = 6f

        /** Null for a document without a form; [json] comes from `Qpdf.nativeFormFields`. */
        fun parse(json: String): PdfForm? {
            if (json.isBlank()) return null
            val root = JSONObject(json)
            val fonts = PrintFace.table(root.optJSONObject("fonts"))
            val boxes = root.getJSONArray("widgets").objects()
            val fields = boxes.groupBy { it.optString("name") }.map { (name, group) -> field(name, group, fonts) }
            return PdfForm(
                fields = fields,
                needsDrawing = root.optBoolean("redraw"),
                isXfaOnly = fields.isEmpty() && root.optBoolean("xfa"),
                order = root.optJSONArray("order")?.let { list ->
                    (0 until list.length()).map(list::getString)
                }.orEmpty()
            )
        }
    }
}

/** The fields that take an answer. A signature is drawn over its field and leaves it empty, so it doesn't count. */
val PdfForm.answerable: List<FormField> get() = fillable.filter { it.type != FormFieldType.SIGNATURE }

/** How many fields already hold something: a switched-off box and an empty line don't. */
fun PdfForm.filledCount(typed: Map<String, String>): Int = answerable.count { !it.isBlank(value(it.name, typed)) }

fun FormField.isBlank(value: String): Boolean = value.isBlank() || type.isSwitch && value == FormField.OFF

val FormFieldType.isSwitch: Boolean get() = this == FormFieldType.CHECK_BOX || this == FormFieldType.RADIO

private fun Rect.distanceTo(point: Offset): Float {
    val dx = maxOf(left - point.x, 0f, point.x - right)
    val dy = maxOf(top - point.y, 0f, point.y - bottom)
    return Offset(dx, dy).getDistance()
}

private fun field(name: String, group: List<JSONObject>, fonts: Map<String, PrintFace>): FormField {
    val first = group.first()
    val flags = FieldFlags(first.optInt("flags"))
    val type = typeOf(first.optString("type"), flags)
    val isText = type == FormFieldType.TEXT
    val isChoice = type == FormFieldType.CHOICE
    val format = FormFormat.parse(first.optString("format"))
    val script = first.optString("calculate")
    val calculation = FormCalculation.parse(script)
    val maxLength = first.optInt("max").coerceAtLeast(0)
    return FormField(
        name = name,
        type = type,
        label = first.optString("label").trim().ifEmpty { readableName(name) },
        value = valueOf(group),
        widgets = group.map(::widget),
        style = textStyle(first.optString("font"), fonts),
        input = if (isText) inputOf(flags, format) else FormInput.TEXT,
        options = first.optJSONArray("options").arrays().map { FormOption(it.getString(0), it.getString(1)) },
        maxLength = maxLength,
        align = first.optInt("align").coerceIn(0, 2),
        isRequired = flags.has(FLAG_REQUIRED),
        // A locked field with a script too complex to follow can only be typed.
        isReadOnly = flags.has(FLAG_READ_ONLY) && (calculation != null || script.isEmpty()),
        isComb = isText && flags.isComb && maxLength > 0,
        isList = isChoice && !flags.has(FLAG_COMBO),
        isMultiSelect = isChoice && flags.has(FLAG_MULTI_SELECT),
        allowsOwnText = isChoice && flags.isOpenCombo,
        canSwitchOff = type != FormFieldType.RADIO,
        format = format,
        calculation = calculation,
        hiddenWhileEmpty = hiddenWhileEmpty(first.optString("check"))
    )
}

/** A field's flags, by their bit position in the PDF specification. */
private class FieldFlags(private val bits: Int) {
    fun has(position: Int) = bits and (1 shl (position - 1)) != 0
    val isComb: Boolean get() = has(FLAG_COMB) && !has(FLAG_MULTILINE)
    val isOpenCombo: Boolean get() = has(FLAG_COMBO) && has(FLAG_EDIT)
}

/** Of several boxes with one name, the one that is switched on says what the field holds. */
private fun valueOf(group: List<JSONObject>): String {
    val values = group.map { it.optString("value") }
    return values.firstOrNull { it.isNotEmpty() && it != FormField.OFF } ?: values.first()
}

private fun typeOf(code: String, flags: FieldFlags): FormFieldType = when {
    code == "Tx" -> FormFieldType.TEXT
    code == "Ch" -> FormFieldType.CHOICE
    code == "Sig" -> FormFieldType.SIGNATURE
    code != "Btn" || flags.has(FLAG_PUSH_BUTTON) -> FormFieldType.BUTTON
    flags.has(FLAG_RADIO) -> FormFieldType.RADIO
    else -> FormFieldType.CHECK_BOX
}

private fun inputOf(flags: FieldFlags, format: FormFormat?): FormInput = when {
    flags.has(FLAG_MULTILINE) -> FormInput.MULTILINE
    flags.has(FLAG_PASSWORD) -> FormInput.PASSWORD
    format is FormFormat.Date -> FormInput.DATE
    format is FormFormat.Number || format is FormFormat.Percent -> FormInput.NUMBER
    else -> FormInput.TEXT
}

private fun widget(json: JSONObject): FormWidget {
    val box = json.getJSONArray("box")
    fun side(i: Int) = box.getDouble(i).toFloat()
    return FormWidget(
        page = json.getInt("page"),
        index = json.getInt("index"),
        box = Rect(side(0), side(1), side(2), side(BOX_BOTTOM)),
        widthPt = json.getDouble("width").toFloat(),
        heightPt = json.getDouble("height").toFloat(),
        isHidden = json.optBoolean("hidden"),
        state = json.optString("state"),
        isDrawn = json.optBoolean("drawn"),
        mark = json.optString("mark"),
        fillArgb = argb(json.optJSONArray("fill").floats()),
        borderArgb = argb(json.optJSONArray("border").floats()),
        borderWidthPt = json.optDouble("borderWidth", 1.0).toFloat().coerceIn(0f, MAX_BORDER_PT),
        isUnderlined = json.optString("borderStyle") == "U"
    )
}

/**
 * The last part of a machine name as words, for a form whose author gave its fields no labels:
 * "topmostSubform[0].Page1[0].first_name[0]" reads "first name".
 */
internal fun readableName(name: String): String = name.substringAfterLast('.')
    .replace(Regex("\\[\\d+]"), "")
    .replace(Regex("(?<=[a-z])(?=[A-Z])"), " ")
    .replace('_', ' ')
    .trim()

/** Reads a /DA such as "0 0 1 rg /TiRo 9 Tf": the last font and colour set win. [fonts] says what its names mean. */
internal fun textStyle(commands: String, fonts: Map<String, PrintFace> = emptyMap()): FormTextStyle {
    val tokens = commands.trim().split(Regex("\\s+"))
    val font = tokens.lastIndexOf("Tf")
    val family = tokens.getOrNull(font - 2).orEmpty().removePrefix("/")
    val size = tokens.getOrNull(font - 1)?.toFloatOrNull() ?: 0f
    val colour = tokens.indexOfLast { it in COLOUR_PARTS }
    val parts = COLOUR_PARTS[tokens.getOrNull(colour)] ?: 0
    val numbers = tokens.subList(max(0, colour - parts), max(0, colour)).mapNotNull { it.toFloatOrNull() }
    return FormTextStyle(
        face = fonts[family] ?: PrintFace.named(family),
        sizePt = size.coerceIn(0f, MAX_TEXT_PT),
        argb = argb(numbers) ?: FormField.BLACK
    )
}

/** A PDF colour of one (grey), three (RGB) or four (CMYK) parts; null for none, which is transparent. */
internal fun argb(parts: List<Float>): Int? {
    val rgb = when (parts.size) {
        1 -> List(RGB) { parts[0] }
        RGB -> parts
        CMYK -> (0 until RGB).map { (1f - parts[it]) * (1f - parts[RGB]) }
        else -> return null
    }
    return Color(rgb[0].coerceIn(0f, 1f), rgb[1].coerceIn(0f, 1f), rgb[2].coerceIn(0f, 1f)).toArgb()
}

private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

private fun JSONArray?.arrays(): List<JSONArray> =
    this?.let { list -> (0 until list.length()).map { list.getJSONArray(it) } }.orEmpty()

private fun JSONArray?.floats(): List<Float> =
    this?.let { list -> (0 until list.length()).map { list.getDouble(it).toFloat() } }.orEmpty()

private const val FLAG_READ_ONLY = 1
private const val FLAG_REQUIRED = 2
private const val FLAG_MULTILINE = 13
private const val FLAG_PASSWORD = 14
private const val FLAG_RADIO = 16
private const val FLAG_PUSH_BUTTON = 17
private const val FLAG_COMBO = 18
private const val FLAG_EDIT = 19
private const val FLAG_MULTI_SELECT = 22
private const val FLAG_COMB = 25

private const val BOX_BOTTOM = 3
private const val RGB = 3
private const val CMYK = 4

/** The colour commands of a /DA and how many numbers each takes. */
private val COLOUR_PARTS = mapOf("g" to 1, "rg" to RGB, "k" to CMYK)
private const val MAX_BORDER_PT = 12f
private const val MAX_TEXT_PT = 144f
