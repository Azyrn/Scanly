package com.skeler.scanely.core.text

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

private const val BOM = '\uFEFF'

/** The characters below a space that text files do hold: tab, line feed, form feed, carriage return, escape. */
private val TEXT_CONTROLS = setOf(0x09, 0x0A, 0x0C, 0x0D, 0x1B)
private const val FIRST_PRINTABLE = 0x20

/** How a file that opens with a byte order mark is written. */
private val MARKS = listOf(
    Charsets.UTF_8,
    Charsets.UTF_16LE,
    Charsets.UTF_16BE
).map { it to BOM.toString().toByteArray(it) }

/**
 * A text file's characters, or null when [bytes] are not text. UTF-8 and UTF-16 name themselves or prove
 * themselves; a file in neither was written by an old program, in the usual encoding of the reader's [language].
 */
internal fun decodeText(bytes: ByteArray, language: String): String? {
    val marked = markedCharset(bytes)
    return when {
        marked != null -> decodeStrictly(bytes, marked)?.trimStart(BOM)
        bytes.any(::isBinary) -> null
        else -> decodeStrictly(bytes, Charsets.UTF_8)
            ?: runCatching { String(bytes, Charset.forName(oldCharset(language))) }.getOrNull()
    }
}

private fun isBinary(byte: Byte): Boolean = byte in 0 until FIRST_PRINTABLE && byte.toInt() !in TEXT_CONTROLS

private fun markedCharset(bytes: ByteArray): Charset? =
    MARKS.firstOrNull { (_, mark) -> bytes.size >= mark.size && mark.indices.all { bytes[it] == mark[it] } }?.first

private fun decodeStrictly(bytes: ByteArray, charset: Charset): String? = try {
    // A new decoder reports what it cannot read, where String(bytes) would write it as question marks.
    charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: CharacterCodingException) {
    null
}

private fun oldCharset(language: String): String = when (language) {
    "ar", "fa", "ur" -> "windows-1256"
    "ru", "uk", "bg", "sr", "be" -> "windows-1251"
    "tr", "az" -> "windows-1254"
    "ja" -> "Shift_JIS"
    "ko" -> "EUC-KR"
    "zh" -> "GB18030"
    else -> "windows-1252"
}
