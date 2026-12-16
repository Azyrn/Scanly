/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.html2pdf

import java.io.File
import java.net.URI
import java.util.Locale

/**
 * The made-up https origin documents are served from. `.invalid` can never resolve (RFC 2606), so
 * even a request that slipped past the interceptor could not reach anyone; every request is
 * answered locally anyway. An https origin rather than file:// gives the page a normal secure
 * context (fonts, storage, fetch all behave as on the web) with file access left switched off.
 */
const val LOCAL_ORIGIN = "https://scanly-local.invalid"
const val DOC_PREFIX = "/doc/"
const val ASSET_PREFIX = "/__scanly/"

/**
 * Where an MHTML archive's cid: links are served. Desktop Chrome never requests a cid: URL from an
 * ordinary page (WebView does, through shouldInterceptRequest), so both get them rewritten to this.
 */
const val CID_PREFIX = "/__cid/"
private const val CID_URL = LOCAL_ORIGIN + CID_PREFIX

/** A file the page asked for, found in what the user picked. */
data class SiteFile(val file: File, val mimeType: String, val charset: String? = null)

/** Where a document's own files come from: a folder (a picked page, a zip), or an MHTML archive. */
interface HtmlSite {
    /** The URL the document is loaded at. */
    val entryUrl: String

    /** The local file behind [url] (fragment already removed), or null when the pick doesn't hold it. */
    fun resolve(url: String): SiteFile?

    /** Whether [url] would have been served from the picked file, had it been there. */
    fun isLocal(url: String): Boolean

    /** Whether the documents and styles this site serves have their cid: links rewritten ([CidLinks]). */
    val rewritesCidLinks: Boolean get() = false
}

/** A folder holding the page and whatever files came with it, served under [LOCAL_ORIGIN]/doc/. */
class DirectorySite(private val root: File, entryPath: String) : HtmlSite {
    override val entryUrl: String = LOCAL_ORIGIN + DOC_PREFIX + encodePath(entryPath)

    private val canonicalRoot = root.canonicalFile

    override fun isLocal(url: String): Boolean = url.startsWith(LOCAL_ORIGIN + DOC_PREFIX)

    override fun resolve(url: String): SiteFile? {
        if (!isLocal(url)) return null
        val raw = url.substring(LOCAL_ORIGIN.length + DOC_PREFIX.length).substringBefore('?').substringBefore('#')
        val segments = normalizeSegments(percentDecode(raw).replace('\\', '/')) ?: return null
        var file = findFile(segments) ?: return null
        if (file.isDirectory) file = findChild(file, "index.html") ?: findChild(file, "index.htm") ?: return null
        if (!file.isFile || !file.canonicalPath.startsWith(canonicalRoot.path)) return null
        return SiteFile(file, MimeTypes.forName(file.name))
    }

    /** Exact path first; else each segment matched ignoring case, as a Windows-made zip expects. */
    private fun findFile(segments: List<String>): File? {
        val exact = File(root, segments.joinToString("/"))
        if (exact.exists()) return exact
        var current = root
        for (segment in segments) current = findChild(current, segment) ?: return null
        return current
    }

    private fun findChild(dir: File, name: String): File? {
        val direct = File(dir, name)
        if (direct.exists()) return direct
        return dir.listFiles()?.sortedBy { it.name }?.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }
}

/** An MHTML archive's parts, served at the URLs they were saved from. */
class MhtmlSite(private val archive: MhtmlArchive) : HtmlSite {
    private val main: MhtmlPart = archive.mainPart()
        ?: throw IllegalArgumentException("no html part")

    private val mainLocation: String? =
        main.location?.takeIf { it.startsWith("http://") || it.startsWith("https://") }

    override val entryUrl: String = mainLocation ?: (LOCAL_ORIGIN + DOC_PREFIX + "index.html")

    private val byUrl: Map<String, MhtmlPart> = buildMap {
        for (part in archive.parts.asReversed()) {
            part.location?.let { resolveAgainst(entryUrl, it) }?.let { put(withoutFragment(it), part) }
        }
        put(withoutFragment(entryUrl), main)
    }

    /** By Content-ID, and by a `cid:` Content-Location, which is how Chrome names a page's styles. */
    private val byCid: Map<String, MhtmlPart> = archive.parts.flatMap { part ->
        listOfNotNull(part.contentId, part.location?.takeIf { it.startsWith("cid:") }?.removePrefix("cid:"))
            .map { it.lowercase(Locale.ROOT) to part }
    }.toMap()

    override val rewritesCidLinks: Boolean get() = true

    override fun isLocal(url: String): Boolean =
        url.startsWith("cid:") || url.startsWith(LOCAL_ORIGIN + DOC_PREFIX) || url.startsWith(CID_URL)

    override fun resolve(url: String): SiteFile? {
        val cid = when {
            url.startsWith("cid:") -> url.removePrefix("cid:")
            url.startsWith(CID_URL) -> url.removePrefix(CID_URL).substringBefore('?')
            else -> null
        }
        // A relative url() inside a cid: stylesheet lands under the cid prefix; Chrome wrote it
        // relative to the page, so it is looked up there.
        val part = if (cid != null) {
            byCid[percentDecode(cid).lowercase(Locale.ROOT)]
                ?: resolveAgainst(entryUrl, cid)?.let { byUrl[withoutFragment(it)] }
        } else {
            byUrl[withoutFragment(url)]
        }
        return part?.let { SiteFile(it.file, it.mimeType, it.charset) }
    }
}

internal fun withoutFragment(url: String): String = url.substringBefore('#')

internal fun resolveAgainst(base: String, reference: String): String? = runCatching {
    URI(base).resolve(URI(reference.replace(" ", "%20"))).toString()
}.getOrNull()

/** Rewrites `cid:` links in markup and CSS (after a quote, a parenthesis, `=` or space) to [CID_PREFIX]. */
object CidLinks {
    private val CID = Regex("(?i)(?<=[\"'(=\\s])cid:")

    fun rewrite(text: String): String = CID.replace(text, LOCAL_ORIGIN + CID_PREFIX)
}

/** "a/./b/../c" to [a, c]; null when it climbs above the root. */
internal fun normalizeSegments(path: String): List<String>? {
    val out = ArrayList<String>()
    for (segment in path.split('/')) {
        when (segment) {
            "", "." -> Unit
            ".." -> if (out.isEmpty()) return null else out.removeAt(out.lastIndex)
            else -> out.add(segment)
        }
    }
    return out
}

/** %XX sequences as UTF-8; a malformed escape is kept as written. */
internal fun percentDecode(text: String): String {
    if ('%' !in text) return text
    val bytes = java.io.ByteArrayOutputStream()
    var i = 0
    while (i < text.length) {
        val c = text[i]
        val hex = if (c == '%' && i + 2 <= text.lastIndex) text.substring(i + 1, i + PERCENT_ESCAPE_LENGTH) else null
        val value = hex?.takeIf { h -> h.all { it in HEX_DIGITS } }?.toInt(HEX_RADIX)
        if (value != null) {
            bytes.write(value)
            i += PERCENT_ESCAPE_LENGTH
        } else {
            bytes.write(c.toString().toByteArray(Charsets.UTF_8))
            i++
        }
    }
    return bytes.toString(Charsets.UTF_8.name())
}

/** Percent-encodes each segment of [path], keeping the slashes. */
internal fun encodePath(path: String): String = path.split('/').joinToString("/") { segment ->
    buildString {
        for (byte in segment.toByteArray(Charsets.UTF_8)) {
            val c = (byte.toInt() and BYTE_MASK).toChar()
            val safe = c.isLetterOrDigit() && c.code < ASCII_LIMIT || c in PATH_SAFE
            append(if (safe) c.toString() else "%%%02X".format(c.code))
        }
    }
}

private const val HEX_RADIX = 16
private const val HEX_DIGITS = "0123456789abcdefABCDEF"
private const val PERCENT_ESCAPE_LENGTH = 3
private const val BYTE_MASK = 0xFF
private const val ASCII_LIMIT = 128
private const val PATH_SAFE = "-._~!$&'()*+,;=:@"

/** Content types by file extension, for the files a page links to. */
object MimeTypes {
    const val HTML = "text/html"
    const val XHTML = "application/xhtml+xml"

    private val byExtension = mapOf(
        "html" to HTML, "htm" to HTML, "shtml" to HTML, "xhtml" to XHTML, "xht" to XHTML,
        "css" to "text/css", "js" to "text/javascript", "mjs" to "text/javascript",
        "json" to "application/json", "xml" to "application/xml", "txt" to "text/plain",
        "svg" to "image/svg+xml", "svgz" to "image/svg+xml", "png" to "image/png", "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg", "jfif" to "image/jpeg", "gif" to "image/gif", "webp" to "image/webp",
        "avif" to "image/avif", "bmp" to "image/bmp", "ico" to "image/x-icon", "tif" to "image/tiff",
        "tiff" to "image/tiff", "woff" to "font/woff", "woff2" to "font/woff2", "ttf" to "font/ttf",
        "otf" to "font/otf", "eot" to "application/vnd.ms-fontobject", "mp4" to "video/mp4",
        "webm" to "video/webm", "mp3" to "audio/mpeg", "wasm" to "application/wasm", "pdf" to "application/pdf"
    )

    fun forName(name: String): String =
        byExtension[name.substringAfterLast('.', "").lowercase(Locale.ROOT)] ?: "application/octet-stream"

    fun isHtml(mimeType: String): Boolean = mimeType == HTML || mimeType == XHTML
}
