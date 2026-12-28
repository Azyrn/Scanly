/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import java.text.Normalizer

/** Everyday details a form asks for, which the phone's autofill may already know. */
enum class FormDetail {
    FULL_NAME, FIRST_NAME, LAST_NAME, EMAIL, PHONE, BIRTH_DATE, STREET, POSTCODE, CITY, COUNTRY
}

/** What [FormField] asks for, from its label and name; null when unsure, which only costs a suggestion. */
val FormField.detail: FormDetail?
    get() {
        val isOneAnswer = type == FormFieldType.TEXT && !isComb
        if (!isOneAnswer || input == FormInput.PASSWORD || input == FormInput.MULTILINE) return null
        return sequenceOf(label, readableName(name)).firstNotNullOfOrNull(::detailIn)
    }

internal fun detailIn(label: String): FormDetail? {
    val words = Normalizer.normalize(label.lowercase(), Normalizer.Form.NFD)
        .replace(MARKS, "")
        .replace('ة', 'ه')
        .replace(NOT_WORDS, " ")
        .trim()
    // A long label is an instruction that mentions names and addresses, not a name or address box.
    if (words.isEmpty() || words.count { it == ' ' } >= MAX_WORDS || OTHERS.containsMatchIn(words)) return null
    return DETAILS.firstOrNull { (_, pattern) -> pattern.containsMatchIn(words) }?.first
}

private const val MAX_WORDS = 6
private val MARKS = Regex("\\p{Mn}+")
private val NOT_WORDS = Regex("[^\\p{L}\\p{N}]+")

private fun words(any: String) = Regex("(?<![\\p{L}\\p{N}])(?:$any)(?![\\p{L}\\p{N}])")

/** A company's, a spouse's or a file's name is not the user's. */
private val OTHERS = words(
    "company|business|employer|spouse|father|mother|child|bank|file|user ?name|" +
        "entreprise|societe|employeur|conjoint|pere|mere|banque|empresa|padre|madre|banco|" +
        "firma|arbeitgeber|vater|mutter|الاب|الام|الشركه|البنك|الزوج|الزوجه"
)

private const val PHONES = "phone|telephone|mobile|tel|cell|gsm|portable|telefono|telefon|handy|movil|celular|" +
    "الهاتف|رقم الهاتف|الجوال"
private const val BIRTH_DATES = "date of birth|birth ?date|dob|date de naissance|fecha de nacimiento|geburtsdatum|" +
    "تاريخ الميلاد|تاريخ الازدياد"
private const val POSTCODES = "zip|zip code|postcode|postal code|code postal|codigo postal|plz|postleitzahl|" +
    "الرمز البريدي"
private const val FIRST_NAMES = "first name|given names?|forenames?|prenoms?|vorname|nombres?|" +
    "الاسم الشخصي|الاسم الاول"
private const val LAST_NAMES = "last name|surname|family name|nom de famille|apellidos?|nachname|familienname|" +
    "الاسم العائلي|اللقب"
private const val FULL_NAMES = "full name|name|nom complet|nom et prenom|nom|nombre completo|الاسم الكامل|الاسم"
private const val STREETS = "address|street|street address|adresse|rue|direccion|calle|strasse|anschrift|العنوان"

// Tried in order: "first name" has to be found before "name", and an e-mail address before an address.
private val DETAILS = listOf(
    FormDetail.EMAIL to words("e ?mail|courriel|correo|البريد الالكتروني"),
    FormDetail.PHONE to words(PHONES),
    FormDetail.BIRTH_DATE to words(BIRTH_DATES),
    FormDetail.POSTCODE to words(POSTCODES),
    FormDetail.FIRST_NAME to words(FIRST_NAMES),
    FormDetail.LAST_NAME to words(LAST_NAMES),
    FormDetail.FULL_NAME to words(FULL_NAMES),
    FormDetail.STREET to words(STREETS),
    FormDetail.CITY to words("city|town|ville|ciudad|stadt|ort|المدينه"),
    FormDetail.COUNTRY to words("country|pays|pais|land|البلد|الدوله")
)
