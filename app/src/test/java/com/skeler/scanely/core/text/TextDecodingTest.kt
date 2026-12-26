package com.skeler.scanely.core.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.charset.Charset

class TextDecodingTest {
    private val text = "# Héllo عربي 日本\nline\ttwo\r\n"

    @Test fun utf8WithAndWithoutItsMark() {
        assertEquals(text, decodeText(text.toByteArray(), "en"))
        assertEquals(text, decodeText("\uFEFF$text".toByteArray(), "en"))
    }

    @Test fun utf16NamesItself() {
        assertEquals(text, decodeText("\uFEFF$text".toByteArray(Charsets.UTF_16LE), "en"))
        assertEquals(text, decodeText("\uFEFF$text".toByteArray(Charsets.UTF_16BE), "en"))
    }

    @Test fun anOldFileIsReadInTheReadersEncoding() {
        fun old(text: String, charset: String, language: String) =
            assertEquals(text, decodeText(text.toByteArray(Charset.forName(charset)), language))
        old("Café – 5 €", "windows-1252", "fr")
        old("Привет, мир", "windows-1251", "ru")
        old("مرحبا بالعالم", "windows-1256", "ar")
        old("こんにちは", "Shift_JIS", "ja")
        old("안녕하세요", "EUC-KR", "ko")
        old("你好，世界", "GB18030", "zh")
    }

    @Test fun whatIsNotTextIsRefused() {
        assertNull(decodeText(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00), "en"))
        assertNull(decodeText(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A), "en"))
        assertNull(decodeText("%PDF-1.7\n\u0000".toByteArray(), "en"))
        // A UTF-16 mark over an odd number of bytes: a picture's luck, not a text.
        assertNull(decodeText(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x41), "en"))
    }

    @Test fun anEmptyFileIsEmptyText() = assertEquals("", decodeText(ByteArray(0), "en"))
}
