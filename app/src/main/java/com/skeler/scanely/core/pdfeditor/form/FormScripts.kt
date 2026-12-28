/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DateFormatSymbols
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale

/**
 * What a form's own scripts do to its values, for the calls Acrobat writes itself when an author picks
 * "Number", "Date" or "sum of" in a menu. Nothing from the file is run: a script that isn't one of these
 * is left alone, and its field is typed by hand.
 */
sealed interface FormFormat {

    /** What the field shows for a stored [value]; the value itself when the format can't apply to it. */
    fun shown(value: String): String

    data class Number(
        val decimals: Int,
        val separators: Separators,
        val inParentheses: Boolean = false,
        val currency: String = "",
        val isCurrencyFirst: Boolean = false
    ) : FormFormat {
        override fun shown(value: String): String {
            val number = numberOnly(value) ?: return value
            val digits = currency.takeIf { isCurrencyFirst }.orEmpty() + separators.print(number.abs(), decimals) +
                currency.takeUnless { isCurrencyFirst }.orEmpty()
            return when {
                number.setScale(decimals, RoundingMode.HALF_UP).signum() >= 0 -> digits
                inParentheses -> "($digits)"
                else -> "-$digits"
            }
        }
    }

    data class Percent(val decimals: Int, val separators: Separators) : FormFormat {
        override fun shown(value: String): String {
            val number = numberOnly(value) ?: return value
            val sign = if (number.signum() < 0) "-" else ""
            return sign + separators.print(number.abs().movePointRight(2), decimals) + "%"
        }
    }

    /** A date in a layout such as "dd/mm/yyyy". What was typed is kept: guessing day from month would be worse. */
    data class Date(val pattern: String) : FormFormat {
        override fun shown(value: String): String = value
    }

    /** Digits laid out in one of [masks], whichever has room for exactly as many. */
    data class Digits(val masks: List<String>) : FormFormat {
        override fun shown(value: String): String {
            if (value.any { it.isLetter() }) return value
            val digits = value.filter { it.isDigit() }.iterator()
            val count = value.count { it.isDigit() }
            val mask = masks.firstOrNull { mask -> mask.count { it == '9' } == count } ?: return value
            return mask.map { if (it == '9') digits.next() else it }.joinToString("")
        }
    }

    companion object {
        /** Reads the /F script of a field; null when there is none or it is the author's own code. */
        fun parse(script: String): FormFormat? {
            val (name, arguments) = CALL.matchEntire(script.trim())?.destructured ?: return null
            val parts = ARGUMENT.findAll(arguments).map { it.value.trim().trim('"', '\'') }.toList()
            val first = parts.firstOrNull() ?: return null
            val number = first.toIntOrNull()
            if (name.startsWith("AFDate_Format")) return Date(number?.let(DATES::getOrNull) ?: first)
            return number?.let { numbered(name, it, parts) }
        }

        private fun numbered(name: String, first: Int, parts: List<String>): FormFormat? = when (name) {
            "AFNumber_Format" -> number(first, parts)
            "AFPercent_Format" -> Percent(first.coerceIn(0, MAX_DECIMALS), Separators.of(parts.getOrNull(1)))
            "AFSpecial_Format" -> SPECIAL.getOrNull(first)?.let(::Digits)
            else -> null
        }

        private fun number(decimals: Int, parts: List<String>) = Number(
            decimals = decimals.coerceIn(0, MAX_DECIMALS),
            separators = Separators.of(parts.getOrNull(1)),
            inParentheses = parts.getOrNull(2) in PARENTHESES,
            currency = parts.getOrNull(CURRENCY).orEmpty().replace(UNICODE_ESCAPE) { code ->
                code.groupValues[1].toInt(HEX).toChar().toString()
            },
            isCurrencyFirst = parts.getOrNull(CURRENCY_FIRST) == "true"
        )

        private val CALL = Regex("(AF\\w+)\\s*\\((.*)\\)\\s*;?", RegexOption.DOT_MATCHES_ALL)
        private val ARGUMENT = Regex("\"[^\"]*\"|'[^']*'|[^,]+")
        private val UNICODE_ESCAPE = Regex("\\\\u([0-9a-fA-F]{4})")
        private val PARENTHESES = setOf("2", "3")
        private const val MAX_DECIMALS = 10
        private const val CURRENCY = 4
        private const val CURRENCY_FIRST = 5
        private const val HEX = 16

        // Acrobat's numbered layouts: US postcodes, phone and social security numbers, and its date list.
        private val SPECIAL = listOf(
            listOf("99999"),
            listOf("99999-9999"),
            listOf("999-9999", "(999) 999-9999"),
            listOf("999-99-9999")
        )
        private val DATES = listOf(
            "m/d", "m/d/yy", "mm/dd/yy", "mm/yy", "d-mmm", "d-mmm-yy", "dd-mmm-yy", "yy-mm-dd", "mmm-yy", "mmmm-yy",
            "mmm d, yyyy", "mmmm d, yyyy"
        )
    }
}

/** How a form writes thousands and decimals, whatever the phone's language is. */
enum class Separators(private val thousands: Char?, val decimal: Char) {
    COMMA_POINT(',', '.'),
    NONE_POINT(null, '.'),
    POINT_COMMA('.', ','),
    NONE_COMMA(null, ','),
    APOSTROPHE_POINT('\'', '.');

    fun print(number: BigDecimal, decimals: Int): String {
        val symbols = DecimalFormatSymbols(Locale.ROOT).apply {
            decimalSeparator = decimal
            thousands?.let { groupingSeparator = it }
        }
        val pattern = (if (thousands == null) "0" else "#,##0") + if (decimals > 0) "." + "0".repeat(decimals) else ""
        return DecimalFormat(pattern, symbols).apply { roundingMode = RoundingMode.HALF_UP }.format(number)
    }

    companion object {
        fun of(style: String?): Separators = style?.toIntOrNull()?.let(entries::getOrNull) ?: COMMA_POINT
    }
}

/**
 * The number in [text], typed in any country's way and with any script's digits; null when it holds none.
 * One separator alone is unclear: "1,234" is a thousand to a form that writes decimals with a point.
 */
internal fun parseNumber(text: String, decimal: Char = '.'): BigDecimal? {
    val digits = text.mapNotNull { c ->
        when (c) {
            '٫' -> decimal
            '.', ',' -> c
            else -> if (c.isDigit()) Character.forDigit(Character.digit(c, DECIMAL), DECIMAL) else null
        }
    }.joinToString("")
    if (digits.none { it.isDigit() }) return null
    val point = decimalAt(digits, decimal)
    val (whole, part) = listOf(digits.take(point), digits.drop(point)).map { side -> side.filter { it.isDigit() } }
    val number = BigDecimal("0$whole.${part}0")
    val isNegative = text.trimStart().firstOrNull { !it.isLetter() && it != ' ' } in MINUS
    return if (isNegative) number.negate() else number
}

/** Where the whole part of [digits] ends. */
private fun decimalAt(digits: String, decimal: Char): Int {
    val last = digits.indexOfLast { !it.isDigit() }
    if (last < 0) return digits.length
    val separator = digits[last]
    val isRepeated = digits.count { it == separator } > 1
    val isAlone = digits.all { it.isDigit() || it == separator }
    val looksLikeThousands = isAlone && separator != decimal && digits.length - last - 1 == GROUP && last > 0
    return if (isRepeated || looksLikeThousands) digits.length else last
}

/** [text] as a number field stores it: plain digits with a point, so every viewer's own sums can read it. */
internal fun storedNumber(text: String, format: FormFormat?): String {
    val decimal = when (format) {
        is FormFormat.Number -> format.separators.decimal
        is FormFormat.Percent -> format.separators.decimal
        else -> return text
    }
    return numberOnly(text, decimal)?.let(::plain) ?: text
}

/** Null for a number with words around it, which has to stay as it was typed. */
private fun numberOnly(text: String, decimal: Char = '.'): BigDecimal? =
    if (text.any { it.isLetter() }) null else parseNumber(text, decimal)

internal fun plain(number: BigDecimal): String =
    if (number.signum() == 0) "0" else number.stripTrailingZeros().toPlainString()

/** A day in the layout a form asks for ("dd/mm/yyyy", "d-mmm-yy"); [month] counts from 1. */
fun printDate(pattern: String, year: Int, month: Int, day: Int): String {
    val names = DateFormatSymbols(Locale.US)
    val weekday = GregorianCalendar(year, month - 1, day).get(Calendar.DAY_OF_WEEK)
    fun twoDigits(number: Int) = "$number".padStart(2, '0')
    val parts = mapOf(
        "d" to "$day",
        "dd" to twoDigits(day),
        "ddd" to names.shortWeekdays[weekday],
        "dddd" to names.weekdays[weekday],
        "m" to "$month",
        "mm" to twoDigits(month),
        "mmm" to names.shortMonths[month - 1],
        "mmmm" to names.months[month - 1],
        "yy" to twoDigits(year % CENTURY)
    )
    return DATE_PART.replace(pattern) { parts[it.value] ?: "$year" }
}

/** How a form works out one of its own fields from others. */
sealed interface FormCalculation {

    /** The result, given what each named field holds; null when it can't be worked out or nothing is filled in. */
    fun result(values: (String) -> List<String>): BigDecimal?

    /** A sum, product, average, smallest or largest of [fields]; a name stands for every field below it too. */
    data class Combine(val function: String, val fields: List<String>) : FormCalculation {
        override fun result(values: (String) -> List<String>): BigDecimal? {
            val texts = fields.flatMap(values)
            if (texts.all { it.isBlank() }) return null
            val numbers = texts.map { parseNumber(it) ?: BigDecimal.ZERO }
            return when (function) {
                "SUM" -> numbers.reduce(BigDecimal::add)
                "PRD" -> numbers.reduce(BigDecimal::multiply)
                "AVG" -> numbers.reduce(BigDecimal::add).divide(BigDecimal(numbers.size), SCALE, RoundingMode.HALF_UP)
                "MIN" -> numbers.min()
                else -> numbers.max()
            }
        }
    }

    /** Arithmetic on fields and numbers. */
    data class Formula(val tokens: List<Token>) : FormCalculation {
        override fun result(values: (String) -> List<String>): BigDecimal? {
            val texts = tokens.filterIsInstance<Token.Field>().flatMap { values(it.name) }
            if (texts.all { it.isBlank() }) return null
            return Arithmetic(tokens) { name ->
                values(name).firstOrNull()?.let { parseNumber(it) } ?: BigDecimal.ZERO
            }.solve()
        }
    }

    sealed interface Token {
        data class Field(val name: String) : Token
        data class Constant(val number: BigDecimal) : Token
        data class Symbol(val char: Char) : Token
    }

    companion object {
        /** Reads the /C script of a field; null when there is none or it is more than arithmetic. */
        fun parse(script: String): FormCalculation? {
            COMBINE.matchEntire(script.trim())?.destructured?.let { (function, list) ->
                val names = QUOTED.findAll(list).flatMap { it.groupValues[1].split(LIST_COMMA) }
                return Combine(function, names.toList())
            }
            // Acrobat keeps the author's own formula in a comment beside the code it made from it.
            val written = AUTHORED.find(script)?.groupValues?.get(1)
            val tokens = if (written != null) tokens(written, NAME) else assigned(script)?.let { tokens(it, GET_FIELD) }
            return tokens
                ?.takeIf { list -> Arithmetic(list) { BigDecimal.ONE }.isComplete() }
                ?.let(::Formula)
        }

        private fun assigned(script: String): String? =
            ASSIGNMENT.matchEntire(script.trim())?.groupValues?.get(1)?.replace(CONVERSION, "")

        private fun tokens(source: String, field: Regex): List<Token>? {
            val out = mutableListOf<Token>()
            var at = 0
            while (at < source.length) {
                val c = source[at]
                val number = CONSTANT.matchAt(source, at)
                val name = field.matchAt(source, at)
                when {
                    c.isWhitespace() -> at++
                    c in SYMBOLS -> {
                        out += Token.Symbol(c)
                        at++
                    }
                    number != null -> {
                        out += Token.Constant(BigDecimal(number.value))
                        at = number.range.last + 1
                    }
                    name != null -> {
                        out += Token.Field(name.groupValues[1].replace(ESCAPED, "$1").trim())
                        at = name.range.last + 1
                    }
                    else -> return null
                }
            }
            return out
        }

        private const val SYMBOLS = "+-*/()"
        private val COMBINE = Regex(
            "AFSimple_Calculate\\(\\s*[\"'](SUM|PRD|AVG|MIN|MAX)[\"']\\s*,\\s*(.*)\\)\\s*;?",
            RegexOption.DOT_MATCHES_ALL
        )
        private val QUOTED = Regex("[\"']([^\"']*)[\"']")
        private val LIST_COMMA = Regex(", ?")
        private val AUTHORED = Regex("BVCALC\\s+(.*?)\\s+EVCALC", RegexOption.DOT_MATCHES_ALL)
        private val ASSIGNMENT = Regex("event\\.value\\s*=([^=;]*);?")
        private val CONVERSION = Regex("\\b(AFMakeNumber|Number|parseFloat)(?=\\s*\\()")
        private val NAME = Regex("(\\p{L}(?:\\\\.|[^()*/+\\\\-])*)")
        private val GET_FIELD = Regex("(?:this\\.)?getField\\(\\s*[\"']([^\"']*)[\"']\\s*\\)\\.value\\b")
        private val CONSTANT = Regex("\\d+(\\.\\d+)?")
        private val ESCAPED = Regex("\\\\(.)")
    }
}

/** Solves a formula with the usual precedence. */
private class Arithmetic(
    private val tokens: List<FormCalculation.Token>,
    private val valueOf: (String) -> BigDecimal
) {
    private var at = 0

    /** Null for a formula that doesn't parse, or one that divides by zero. */
    fun solve(): BigDecimal? = try {
        at = 0
        sum().takeIf { at == tokens.size }
    } catch (_: ArithmeticException) {
        null
    }

    fun isComplete(): Boolean = tokens.isNotEmpty() && runCatching {
        at = 0
        sum()
    }.let { it.exceptionOrNull() !is Unreadable && at == tokens.size }

    private fun sum(): BigDecimal {
        var result = product()
        while (true) {
            result = when {
                take('+') -> result.add(product())
                take('-') -> result.subtract(product())
                else -> return result
            }
        }
    }

    private fun product(): BigDecimal {
        var result = factor()
        while (true) {
            result = when {
                take('*') -> result.multiply(factor())
                take('/') -> result.divide(factor(), SCALE, RoundingMode.HALF_UP)
                else -> return result
            }
        }
    }

    private fun factor(): BigDecimal {
        if (take('-')) return factor().negate()
        if (take('(')) return sum().also { if (!take(')')) throw Unreadable() }
        return when (val token = tokens.getOrNull(at++)) {
            is FormCalculation.Token.Constant -> token.number
            is FormCalculation.Token.Field -> valueOf(token.name)
            else -> throw Unreadable()
        }
    }

    private fun take(char: Char): Boolean {
        val isNext = tokens.getOrNull(at) == FormCalculation.Token.Symbol(char)
        if (isNext) at++
        return isNext
    }

    private class Unreadable : ArithmeticException()
}

/**
 * [typed] with the fields the form works out from others added, in the form's own order, since one
 * total often feeds the next. A total typed by hand stands, and with nothing typed nothing changes.
 */
fun PdfForm.withTotals(typed: Map<String, String>): Map<String, String> {
    if (typed.isEmpty() || calculated.isEmpty()) return typed
    val values = typed.toMutableMap()
    fun read(name: String) = fields
        .filter { it.name == name || it.name.startsWith("$name.") }
        .map { values[it.name] ?: it.value }
    calculated.filter { it.name !in typed }.forEach { field ->
        val result = field.calculation?.result(::read)?.setScale(RESULT_DECIMALS, RoundingMode.HALF_UP)
        if (!holds(field.value, result)) values[field.name] = result?.let(::plain).orEmpty()
    }
    return values
}

/**
 * The fields whose hiding changes once the form holds [values], and whether each is now shown. Some forms
 * hide a total until there is something to add up; followed only in the one shape [hiddenWhileEmpty] reads.
 */
fun PdfForm.revealed(values: Map<String, String>): Map<String, Boolean> {
    if (values.isEmpty()) return emptyMap()
    return fields.filter { it.hiddenWhileEmpty.isNotEmpty() }
        .associate { field -> field to field.hiddenWhileEmpty.any { value(it, values).isNotEmpty() } }
        .filter { (field, isShown) -> field.widgets.any { it.isHidden == isShown } }
        .mapKeys { it.key.name }
}

/** The fields in `event.target.hidden = (getField("a").value == "" && …)`; none for any other [script]. */
internal fun hiddenWhileEmpty(script: String): List<String> {
    val rule = HIDDEN.matchEntire(script.trim())?.groupValues?.get(1)?.trim() ?: return emptyList()
    val parts = rule.removeSurrounding("(", ")").split("&&")
        .map { IS_EMPTY.matchEntire(it.trim())?.groupValues?.get(1) }
    return if (null in parts) emptyList() else parts.filterNotNull()
}

private fun holds(value: String, result: BigDecimal?): Boolean =
    if (result == null) value.isEmpty() else parseNumber(value)?.compareTo(result) == 0

private val HIDDEN = Regex("event\\.target\\.hidden\\s*=([^=;][^;]*);?")
private val IS_EMPTY = Regex("(?:this\\.)?getField\\(\\s*[\"']([^\"']*)[\"']\\s*\\)\\.value\\s*===?\\s*(?:\"\"|'')")
private const val DECIMAL = 10
private const val GROUP = 3
private val MINUS = setOf('-', '−', '(')
private const val CENTURY = 100
private const val SCALE = 12
private const val RESULT_DECIMALS = 6
private val DATE_PART = Regex("m{1,4}|d{1,4}|y{2,4}")
