/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.image

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream

/**
 * What a PDF needs from a JPEG besides its frame: the colour profile its pixels are in, and where the
 * picture ends. A phone's file can go on after that: a motion photo carries its video there, an HDR
 * photo its gain map, and no PDF reader shows either.
 */
internal class JpegExtras private constructor(
    /** The embedded RGB profile, or null when there is none or it is plain sRGB, which is what a PDF assumes. */
    val rgbProfile: ByteArray?,
    /** Bytes from the start to the end of the picture; null when the file stops before its picture does. */
    val length: Long?
) {
    companion object {
        fun read(file: File): JpegExtras = file.inputStream().buffered(BUFFER).use { Reader(it).read() }

        private const val BUFFER = 1 shl 16
    }

    private class Reader(private val input: InputStream) {
        private var position = 0L
        private val profile = sortedMapOf<Int, ByteArray>()

        fun read(): JpegExtras {
            val end = runCatching { walk() }.getOrElse { if (it is EOFException) null else throw it }
            return JpegExtras(joinedProfile(), end)
        }

        private fun byte(): Int = input.read().also { if (it < 0) throw EOFException() else position++ }

        private fun walk(): Long? {
            if (byte() != MARKER || byte() != SOI) return null
            var marker = nextMarker()
            while (marker != EOI) {
                if (marker !in RESTARTS && marker != TEM) segment(marker)
                marker = nextMarker()
            }
            return position
        }

        /** Skips to the next marker: over fill bytes, and over a scan's data, where FF 00 is a plain FF. */
        private fun nextMarker(): Int {
            while (true) {
                while (byte() != MARKER) Unit
                var code = byte()
                while (code == MARKER) code = byte()
                if (code != 0 && code !in RESTARTS) return code
            }
        }

        private fun segment(marker: Int) {
            val size = (byte() shl BYTE or byte()) - 2
            if (size < 0) throw EOFException()
            val body = ByteArray(size)
            var read = 0
            while (read < size) {
                val n = input.read(body, read, size - read)
                if (n < 0) throw EOFException()
                read += n
            }
            position += size
            if (marker == APP2 && size > ICC_HEADER && String(body, 0, ICC_TAG.length, Charsets.US_ASCII) == ICC_TAG) {
                profile[body[ICC_SEQUENCE].toUByte().toInt()] = body.copyOfRange(ICC_HEADER, size)
            }
        }

        private fun joinedProfile(): ByteArray? {
            val out = ByteArrayOutputStream()
            profile.values.forEach(out::write)
            val icc = out.toByteArray()
            val text = String(icc, Charsets.ISO_8859_1)
            val usable = icc.size > PROFILE_HEADER && text.startsWith("RGB ", PROFILE_SPACE) &&
                text.startsWith("acsp", PROFILE_MAGIC)
            // The profile's name is ASCII in version 2 files and UTF-16 in version 4.
            val plain = text.contains("sRGB") || text.contains("s\u0000R\u0000G\u0000B")
            return icc.takeIf { usable && !plain }
        }
    }
}

private const val BYTE = 8
private const val MARKER = 0xFF
private const val SOI = 0xD8
private const val EOI = 0xD9
private const val TEM = 0x01
private const val APP2 = 0xE2
private val RESTARTS = 0xD0..0xD7
private const val ICC_TAG = "ICC_PROFILE"
private const val ICC_SEQUENCE = 12
private const val ICC_HEADER = 14
private const val PROFILE_SPACE = 16
private const val PROFILE_MAGIC = 36
private const val PROFILE_HEADER = 128
