/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.html2pdf

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** The input is not something this tool can read (a bad zip, a zip bomb, an archive with no page). */
class HtmlInputException(message: String, cause: Throwable? = null) : IOException(message, cause)

private fun refuse(reason: String): Nothing = throw HtmlInputException(reason)

/**
 * Caps for unpacking a picked archive. Sizes are counted as bytes are written, never taken from
 * the archive's own headers, which a zip bomb lies in.
 */
data class ArchiveLimits(
    val maxEntries: Int = MAX_ENTRIES,
    val maxTotalBytes: Long = MAX_TOTAL_BYTES,
    val maxEntryBytes: Long = MAX_ENTRY_BYTES
)

private const val MAX_ENTRIES = 10_000
private const val MAX_TOTAL_BYTES = 256L * 1024 * 1024
private const val MAX_ENTRY_BYTES = 64L * 1024 * 1024

// Small single-purpose checks (path safety, litter, page names) read better apart than merged.
@Suppress("TooManyFunctions")
object SafeUnzip {
    /**
     * Unpacks [zip] into [into] and returns the relative paths written. Entries that would land
     * outside [into] (absolute paths, "..", drive letters) are refused outright, as is any archive
     * over [limits].
     */
    fun extract(
        zip: File,
        into: File,
        limits: ArchiveLimits = ArchiveLimits(),
        onEntry: () -> Unit = {}
    ): List<String> {
        val root = into.canonicalFile.apply { mkdirs() }
        val written = ArrayList<String>()
        var total = 0L
        open(zip).use { archive ->
            for (entry in archive.entries()) {
                onEntry()
                val path = pathOf(entry) ?: continue
                if (written.size >= limits.maxEntries) refuse("too many entries")
                total += unpack(
                    archive,
                    entry,
                    target(root, path),
                    minOf(limits.maxEntryBytes, limits.maxTotalBytes - total)
                )
                written.add(path)
            }
        }
        return written
    }

    private fun open(zip: File): ZipFile = try {
        ZipFile(zip)
    } catch (e: IOException) {
        throw HtmlInputException("not a zip: ${e.javaClass.simpleName}", e)
    }

    /** The entry's safe relative path; null for folders and litter, a refusal for an escape. */
    private fun pathOf(entry: ZipEntry): String? {
        if (entry.isDirectory) return null
        val path = safeEntryPath(entry.name) ?: refuse("unsafe entry path")
        return path.takeUnless(::isJunk)
    }

    private fun target(root: File, path: String): File {
        val target = File(root, path)
        if (!target.canonicalPath.startsWith(root.path + File.separator)) refuse("unsafe entry path")
        target.parentFile?.mkdirs()
        // "a" and "a/b.html" in one archive: whichever comes second has nowhere to go.
        if (target.isDirectory || target.parentFile?.isDirectory == false) refuse("entry clashes with another entry")
        return target
    }

    private fun unpack(archive: ZipFile, entry: ZipEntry, target: File, budget: Long): Long =
        damagedOnRead { archive.getInputStream(entry) }.use { input ->
            target.outputStream().use { output -> copyCapped(input, output, budget) }
        }

    /** The page to print: index.html nearest the top, else the only (or first) page nearest the top. */
    fun chooseEntry(paths: List<String>): String? {
        val pages = paths.filter { isPageName(nameOf(it)) }
        if (pages.isEmpty()) return null
        val shallowest = pages.minOf { depth(it) }
        val top = pages.filter { depth(it) == shallowest }.sorted()
        return top.firstOrNull { nameOf(it) in INDEX_NAMES }
            ?: pages.filter { nameOf(it) in INDEX_NAMES }.minByOrNull(::depth)
            ?: top.first()
    }

    private fun nameOf(path: String) = path.substringAfterLast('/').lowercase(Locale.ROOT)

    private fun isPageName(name: String) = PAGE_SUFFIXES.any { name.endsWith(it) }

    private fun depth(path: String) = path.count { it == '/' }

    private fun isJunk(path: String) = path.startsWith("__MACOSX/") || path.substringAfterLast('/') in JUNK_NAMES

    /** A zip entry name as a safe relative path, or null when it tries to leave the folder. */
    internal fun safeEntryPath(name: String): String? {
        val path = name.replace('\\', '/')
        if (path.startsWith("/") || DRIVE.containsMatchIn(path) || '\u0000' in path) return null
        val segments = path.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.isEmpty() || segments.any { it == ".." }) return null
        return segments.joinToString("/")
    }

    private val DRIVE = Regex("^[A-Za-z]:")
    private val INDEX_NAMES = setOf("index.html", "index.htm", "default.html", "default.htm")
    private val PAGE_SUFFIXES = listOf(".html", ".htm", ".xhtml")
    private val JUNK_NAMES = setOf(".DS_Store", "Thumbs.db")
}

/** Copies at most [budget] bytes; one byte more means the archive is over its caps. */
private fun copyCapped(input: InputStream, output: OutputStream, budget: Long): Long {
    val buffer = ByteArray(COPY_BUFFER)
    var copied = 0L
    var read = damagedOnRead { input.read(buffer) }
    while (read >= 0) {
        copied += read
        if (copied > budget) refuse("archive over its size caps")
        output.write(buffer, 0, read)
        read = damagedOnRead { input.read(buffer) }
    }
    return copied
}

/**
 * A zip's central directory can be fine while an entry's own header or data is not: that is damaged
 * input, not an I/O failure. Only reads go through here, so a full disk still reports as one.
 */
private inline fun <T> damagedOnRead(read: () -> T): T = try {
    read()
} catch (e: IOException) {
    throw HtmlInputException("damaged entry: ${e.javaClass.simpleName}", e)
}

private const val COPY_BUFFER = 64 * 1024

/** One part of an MHTML archive, decoded into its own file. */
data class MhtmlPart(
    val location: String?,
    val contentId: String?,
    val mimeType: String,
    val charset: String?,
    val file: File
)

data class MhtmlArchive(val parts: List<MhtmlPart>, val startId: String?) {
    /** The part named by the archive's `start` parameter, else its first HTML part. */
    fun mainPart(): MhtmlPart? =
        startId?.let { id -> parts.firstOrNull { it.contentId.equals(id, ignoreCase = true) } }
            ?: parts.firstOrNull { MimeTypes.isHtml(it.mimeType) }
}

/**
 * Reads an MHTML (.mht/.mhtml) file — RFC 2557 multipart/related — into one file per part,
 * streaming, so a large saved page never sits in memory whole. Bodies are base64,
 * quoted-printable or sent as is (7bit/8bit/binary); parts are named by Content-Location and
 * Content-ID. WebView can load MHTML itself, but only from a file:// URL and with its own rules;
 * reading it here lets every part go through the same interceptor as any other input.
 */
object MhtmlReader {
    fun read(source: File, into: File, limits: ArchiveLimits = ArchiveLimits(), onPart: () -> Unit = {}): MhtmlArchive {
        into.mkdirs()
        BufferedInputStream(source.inputStream(), READ_BUFFER).use { input ->
            val lines = ByteLines(input)
            val type = readHeaders(lines)["content-type"].orEmpty()
            val boundary = parameter(type, "boundary")
            if (!type.lowercase(Locale.ROOT).startsWith("multipart/") || boundary == null) {
                refuse("not a multipart archive")
            }
            skipPreamble(lines, boundary)
            val parts = ArrayList<MhtmlPart>()
            var total = 0L
            var closed = false
            while (!closed) {
                onPart()
                if (parts.size >= limits.maxEntries) refuse("too many parts")
                val budget = minOf(limits.maxEntryBytes, limits.maxTotalBytes - total)
                val (part, last) = readPart(lines, boundary, File(into, "part-${parts.size}"), budget)
                parts.add(part)
                total += part.file.length()
                closed = last
            }
            return MhtmlArchive(parts, parameter(type, "start")?.removeSurrounding("<", ">"))
        }
    }

    private fun skipPreamble(lines: ByteLines, boundary: String) {
        do {
            val line = lines.next() ?: refuse("no parts")
        } while (isBoundary(line.text, boundary) == null)
    }

    /** One part decoded into [file], and whether its boundary closed the archive. */
    private fun readPart(lines: ByteLines, boundary: String, file: File, budget: Long): Pair<MhtmlPart, Boolean> {
        val headers = readHeaders(lines)
        val raw = File(file.path + ".raw")
        val last = copyBody(lines, boundary, raw, budget)
        decode(raw, file, headers["content-transfer-encoding"].orEmpty().trim().lowercase(Locale.ROOT))
        raw.delete()
        val type = headers["content-type"] ?: "text/plain"
        val part = MhtmlPart(
            location = headers["content-location"]?.trim()?.takeIf { it.isNotEmpty() },
            contentId = headers["content-id"]?.trim()?.removeSurrounding("<", ">")?.takeIf { it.isNotEmpty() },
            mimeType = type.substringBefore(';').trim().lowercase(Locale.ROOT),
            charset = parameter(type, "charset"),
            file = file
        )
        return part to last
    }

    /** Header names lower-cased, folded continuation lines joined; stops at the blank line. */
    private fun readHeaders(lines: ByteLines): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        var last: String? = null
        var text = lines.next()?.let { String(it.text, Charsets.ISO_8859_1) }.orEmpty()
        while (text.isNotEmpty()) {
            val folded = text[0] == ' ' || text[0] == '\t'
            val colon = text.indexOf(':')
            when {
                folded && last != null -> headers[last] = headers.getValue(last) + " " + text.trim()
                colon > 0 -> {
                    last = text.substring(0, colon).trim().lowercase(Locale.ROOT)
                    headers[last] = text.substring(colon + 1).trim()
                }
            }
            text = lines.next()?.let { String(it.text, Charsets.ISO_8859_1) }.orEmpty()
        }
        return headers
    }

    /** Writes the body up to the next boundary into [out]; true when that boundary closes the archive. */
    private fun copyBody(lines: ByteLines, boundary: String, out: File, budget: Long): Boolean {
        var written = 0L
        out.outputStream().buffered().use { sink ->
            // The line break before a boundary belongs to the boundary, so each break is held back
            // until the next line shows it was part of the body.
            var pendingBreak = ByteArray(0)
            var line = lines.next()
            var closing = if (line == null) true else isBoundary(line.text, boundary)
            while (line != null && closing == null) {
                sink.write(pendingBreak)
                sink.write(line.text)
                written += pendingBreak.size + line.text.size
                if (written > budget) refuse("archive over its size caps")
                pendingBreak = line.terminator
                line = lines.next()
                closing = if (line == null) true else isBoundary(line.text, boundary)
            }
            return closing ?: true
        }
    }

    /** null when [line] is not a boundary; true for the closing one. */
    private fun isBoundary(line: ByteArray, boundary: String): Boolean? {
        if (line.size < boundary.length + 2 || line[0] != DASH || line[1] != DASH) return null
        return when (String(line, Charsets.ISO_8859_1).trimEnd()) {
            "--$boundary" -> false
            "--$boundary--" -> true
            else -> null
        }
    }

    private fun decode(raw: File, out: File, encoding: String) {
        when (encoding) {
            "base64" -> raw.inputStream().buffered().use { input ->
                out.outputStream().buffered().use { MimeDecoding.base64(input, it) }
            }
            "quoted-printable" -> raw.inputStream().buffered().use { input ->
                out.outputStream().buffered().use { MimeDecoding.quotedPrintable(input, it) }
            }
            else -> if (!raw.renameTo(out)) raw.copyTo(out, overwrite = true)
        }
    }

    /** A MIME header parameter (`boundary="x"`), unquoted. */
    internal fun parameter(header: String, name: String): String? {
        val pattern = Regex("(?i)(?:^|;)\\s*" + Regex.escape(name) + "\\s*=\\s*(\"([^\"]*)\"|[^;\\s]+)")
        val match = pattern.find(header) ?: return null
        return match.groupValues[2].ifEmpty { match.groupValues[1] }.trim()
    }

    private const val READ_BUFFER = 64 * 1024
    private const val DASH = '-'.code.toByte()
}

/** Content-Transfer-Encoding decoders for MHTML part bodies, streaming from file to file. */
object MimeDecoding {
    /** RFC 2045 6.7: "=XX" is a byte, "=" at a line end is a soft break; anything else passes. */
    fun quotedPrintable(input: InputStream, output: OutputStream) {
        val bytes = input.readBytes()
        var i = 0
        while (i < bytes.size) {
            val (value, length) = if (bytes[i] == EQUALS) escape(bytes, i) else bytes[i].toInt() to 1
            if (value >= 0) output.write(value)
            i += length
        }
    }

    /** The byte an "=" at [at] stands for (-1 for a soft break) and how many bytes it spans. */
    private fun escape(bytes: ByteArray, at: Int): Pair<Int, Int> {
        val first = bytes.getOrNull(at + 1)
        val second = bytes.getOrNull(at + 2)
        return when {
            first == CR && second == LF -> -1 to SOFT_BREAK_CRLF
            first == LF || first == CR -> -1 to SOFT_BREAK_LF
            else -> hexByte(first, second)?.let { it to HEX_ESCAPE } ?: (bytes[at].toInt() to 1)
        }
    }

    /**
     * Lenient MIME base64 (RFC 2045 6.8): characters outside the alphabet, line breaks included,
     * are skipped and decoding stops at padding. java.util.Base64 would do this but needs API 26.
     */
    fun base64(input: InputStream, output: OutputStream) {
        var quantum = 0
        var count = 0
        var c = input.read()
        while (c >= 0 && c != '='.code) {
            val value = BASE64_VALUES.getOrElse(c) { -1 }
            if (value >= 0) {
                quantum = quantum shl BASE64_BITS or value
                count++
            }
            if (count == BASE64_QUANTUM) {
                writeBits(output, quantum, BYTES_PER_QUANTUM)
                quantum = 0
                count = 0
            }
            c = input.read()
        }
        // 2 leftover characters carry 1 byte (4 spare bits), 3 carry 2 bytes (2 spare bits).
        if (count > 1) writeBits(output, quantum shr (BASE64_BITS * count % BYTE_BITS), count - 1)
    }

    /** The low [bytes] bytes of [bits], most significant first. */
    private fun writeBits(output: OutputStream, bits: Int, bytes: Int) {
        for (k in bytes - 1 downTo 0) output.write(bits shr (k * BYTE_BITS) and BYTE)
    }

    private val BASE64_VALUES = IntArray(ASCII) { -1 }.apply {
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".forEachIndexed { i, ch -> this[ch.code] = i }
    }

    private fun hexByte(first: Byte?, second: Byte?): Int? {
        if (first == null || second == null) return null
        return String(byteArrayOf(first, second), Charsets.ISO_8859_1).takeIf { it.all(::isHex) }?.toInt(HEX)
    }

    private fun isHex(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    private const val ASCII = 128
    private const val BYTE = 0xFF
    private const val BYTE_BITS = 8
    private const val BASE64_BITS = 6
    private const val BASE64_QUANTUM = 4
    private const val BYTES_PER_QUANTUM = 3
    private const val HEX = 16
    private const val HEX_ESCAPE = 3
    private const val SOFT_BREAK_CRLF = 3
    private const val SOFT_BREAK_LF = 2
    private const val EQUALS = '='.code.toByte()
    private const val CR = '\r'.code.toByte()
    private const val LF = '\n'.code.toByte()
}

/** A line's bytes and the break that ended it (CRLF, LF or none at the end of the input). */
private class ByteLine(val text: ByteArray, val terminator: ByteArray)

/** Splits a stream into lines without decoding it, so binary bodies come through byte for byte. */
private class ByteLines(private val input: InputStream) {
    private val buffer = ByteArrayOutputStream()

    fun next(): ByteLine? {
        buffer.reset()
        var b = input.read()
        while (b >= 0 && b != '\n'.code) {
            buffer.write(b)
            b = input.read()
        }
        val bytes = buffer.toByteArray()
        return when {
            b < 0 && bytes.isEmpty() -> null
            b < 0 -> ByteLine(bytes, ByteArray(0))
            bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte() -> ByteLine(bytes.copyOf(bytes.size - 1), CRLF)
            else -> ByteLine(bytes, LF_ONLY)
        }
    }

    private companion object {
        val CRLF = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte())
        val LF_ONLY = byteArrayOf('\n'.code.toByte())
    }
}
