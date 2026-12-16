/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.html2pdf

import com.skeler.scanely.core.pdftools.pdf2office.exact.OfficeFamily
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

/**
 * The fonts every document gets, by the names pages ask for: the metric twins the app bundles
 * (Liberation for Times New Roman/Arial/Courier New, Carlito for Calibri, Caladea for Cambria).
 * A page's own @font-face for one of these names comes later in the document and so wins, as web
 * fonts must.
 *
 * Each family gets Noto Naskh Arabic 1.08 for the Arabic block, as Windows' own Times New Roman and
 * Arial carry Arabic, so a page's Arabic looks and extracts the same on every phone. Not the 2.x
 * build the Office converters use: it draws a letter as a dotless body plus a separate dot (its ccmp
 * decomposes uni0646 into uni06BA + dotabovear), and Chromium's PDF text layer then gives the
 * letter's character to the dot, so the PDF's Arabic could not be searched or copied. 1.08 draws
 * each letter as one glyph. Not the phone's own fonts either: those differ by maker (Samsung's SEC
 * Naskh), and so did the PDFs.
 */
object BundledFonts {
    private val ALIASES = mapOf(
        OfficeFamily.TIMES to listOf("Times New Roman", "Times", "Liberation Serif", "Tinos"),
        OfficeFamily.ARIAL to listOf("Arial", "Helvetica", "Liberation Sans", "Arimo"),
        OfficeFamily.COURIER to listOf("Courier New", "Courier", "Liberation Mono", "Cousine"),
        OfficeFamily.CALIBRI to listOf("Calibri", "Carlito"),
        OfficeFamily.CAMBRIA to listOf("Cambria", "Caladea")
    )

    private const val FONT_URL = LOCAL_ORIGIN + ASSET_PREFIX + "fonts/"
    private const val ARABIC_RANGE = "U+0600-06FF, U+0750-077F, U+08A0-08FF, U+FB50-FDFF, U+FE70-FEFF"
    private const val ARABIC_REGULAR = "html2pdf/NotoNaskhArabicSingle-Regular.ttf"
    private const val ARABIC_BOLD = "html2pdf/NotoNaskhArabicSingle-Bold.ttf"
    private const val REGULAR = 400
    private const val BOLD = 700

    /** Served file name to the asset (or pdfbox resource) path it is read from. */
    val files: Map<String, String> = buildMap {
        for (family in OfficeFamily.entries) {
            for (bold in listOf(false, true)) for (italic in listOf(false, true)) {
                val path = family.asset(bold, italic)
                put(path.substringAfterLast('/'), path)
            }
        }
        put(ARABIC_REGULAR.substringAfterLast('/'), ARABIC_REGULAR)
        put(ARABIC_BOLD.substringAfterLast('/'), ARABIC_BOLD)
    }

    val css: String = buildString {
        for (bold in listOf(false, true)) face(OfficeFamily.ARABIC_NAME, arabic(bold), bold, false, null)
        for ((family, names) in ALIASES) for (name in names) {
            for (bold in listOf(false, true)) for (italic in listOf(false, true)) {
                face(name, family.asset(bold, italic), bold, italic, range = null)
            }
            // Declared after the Latin faces: of two faces covering a character the later one wins.
            for (bold in listOf(false, true)) for (italic in listOf(false, true)) {
                face(name, arabic(bold), bold, italic, ARABIC_RANGE)
            }
        }
    }

    private fun arabic(bold: Boolean) = if (bold) ARABIC_BOLD else ARABIC_REGULAR

    private fun StringBuilder.face(name: String, path: String, bold: Boolean, italic: Boolean, range: String?) {
        append("@font-face{font-family:\"").append(name).append("\";src:url(\"")
            .append(FONT_URL).append(path.substringAfterLast('/')).append("\") format(\"truetype\");font-weight:")
            .append(if (bold) BOLD else REGULAR).append(";font-style:").append(if (italic) "italic" else "normal")
        if (range != null) append(";unicode-range:").append(range)
        append("}\n")
    }
}

/**
 * What every served HTML document gets at the start of its head, before any of its own markup —
 * the place a browser's own defaults would sit, so the page's rules all come later and win.
 *
 * - the bundled font faces ([BundledFonts]);
 * - "ua": the defaults desktop Chrome resolves through its font settings (Times New Roman for
 *   text, Courier New for code). Blink never looks generic families up in @font-face
 *   (CSSFontSelector::GetFontData), so on the phone they would reach the system's Roboto and Noto
 *   Serif instead. Off until prepare.js has measured font sizes, which it then keeps;
 * - "nobg": strips backgrounds when the user turned them off. WebView's exporter always prints
 *   backgrounds (aw_pdf_exporter.cc sets should_print_backgrounds), so this is the only switch;
 * - "guard": no WebSocket or WebRTC, the two ways out that never pass shouldInterceptRequest.
 *
 * Written without `<` or `&` inside the style and script bodies, so it is also well-formed XHTML.
 */
object HtmlInjection {
    private val CONTROL_CHARACTERS = Regex("[\\u0000-\\u0008\\u000B\\u000E-\\u001F\\u007F]")

    const val UA_CSS = ":where(html){font-family:\"Times New Roman\"}" +
        ":where(pre,xmp,listing,plaintext,tt,code,kbd,samp){font-family:\"Courier New\",monospace}" +
        ":where(input,textarea,select,button){font-family:Arial}"

    const val NO_BACKGROUND_CSS = ":not([data-scanly-bg]),:not([data-scanly-bg])::before," +
        ":not([data-scanly-bg])::after{background-color:transparent!important;background-image:none!important}"

    private const val GUARD_JS = "(function(){var w=window;" +
        "['WebSocket','WebTransport','RTCPeerConnection','webkitRTCPeerConnection'].forEach(function(n){" +
        "try{Object.defineProperty(w,n,{value:undefined,writable:false,configurable:false})}catch(e){}})})();"

    val HEAD: String = "<meta http-equiv=\"x-dns-prefetch-control\" content=\"off\" />" +
        "<style data-scanly=\"fonts\">\n" + BundledFonts.css + "</style>" +
        "<style data-scanly=\"ua\" media=\"not all\">" + UA_CSS + "</style>" +
        "<style data-scanly=\"nobg\" media=\"not all\">" + NO_BACKGROUND_CSS + "</style>" +
        "<script data-scanly=\"guard\">" + GUARD_JS + "</script>"

    /** [html] with [HEAD] at the start of its head, its socket-level hints and stray control characters removed. */
    fun transform(html: String): String {
        val cleaned = stripConnectionHints(stripControlCharacters(html))
        val at = insertionPoint(cleaned)
        return cleaned.substring(0, at) + HEAD + cleaned.substring(at)
    }

    /**
     * C0 controls other than tab, line feed, form feed and carriage return (and DEL) are junk left by
     * the program that wrote the page, never content. Chromium draws them differently per platform —
     * a visible box on desktop, nothing but a taller line on Android (U+0001 in a GPO page) — so they
     * go before either renderer sees them.
     */
    internal fun stripControlCharacters(html: String): String = CONTROL_CHARACTERS.replace(html, "")

    /**
     * After any BOM, doctype, XML declaration and leading comments (inserting before a doctype
     * would drop the page into quirks mode), then inside <head> or <html> when the page has them.
     */
    internal fun insertionPoint(html: String): Int {
        val prolog = prologEnd(html)
        val body = BODY_TAG.find(html, prolog)?.range?.first ?: html.length
        val tag = HEAD_TAG.find(html, prolog)?.takeIf { it.range.first < body }
            ?: HTML_TAG.find(html, prolog)?.takeIf { it.range.first < body }
        return tag?.range?.last?.plus(1) ?: prolog
    }

    /** Where the BOM, leading whitespace, comments, doctype and XML declaration end. */
    private fun prologEnd(html: String): Int {
        var i = if (html.startsWith("\uFEFF")) 1 else 0
        var next = skipItem(html, skipSpace(html, i))
        while (next != null) {
            i = next
            next = skipItem(html, skipSpace(html, i))
        }
        return minOf(i, html.length)
    }

    private fun skipSpace(html: String, from: Int): Int {
        var i = from
        while (i < html.length && html[i].isWhitespace()) i++
        return i
    }

    /** The end of a comment or `<!...>`/`<?...>` declaration at [at], or null when none starts there. */
    private fun skipItem(html: String, at: Int): Int? = when {
        html.startsWith("<!--", at) -> html.indexOf("-->", at).let { if (it < 0) html.length else it + COMMENT_END }
        html.startsWith(
            "<!",
            at
        ) || html.startsWith("<?", at) ->
            html.indexOf('>', at).let { if (it < 0) html.length else it + 1 }
        else -> null
    }

    /**
     * preconnect and dns-prefetch open sockets without a request the interceptor could answer,
     * and the preload scanner acts on them before any script runs, so they go from the markup.
     */
    internal fun stripConnectionHints(html: String): String = LINK_TAG.replace(html) { match ->
        val rel = REL_ATTR.find(match.value)?.groupValues?.drop(2)?.firstOrNull { it.isNotEmpty() }.orEmpty()
        val tokens = rel.lowercase(Locale.ROOT).split(Regex("\\s+"))
        if ("preconnect" in tokens || "dns-prefetch" in tokens) "" else match.value
    }

    private const val COMMENT_END = 3
    private val HEAD_TAG = Regex("<head(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    private val HTML_TAG = Regex("<html(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    private val BODY_TAG = Regex("<body[\\s>/]", RegexOption.IGNORE_CASE)
    private val LINK_TAG = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val REL_ATTR = Regex("\\brel\\s*=\\s*(\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE)
}

/**
 * The encoding a document is decoded with, decided here instead of by the browser so that the
 * phone and the desktop reference read the same characters: WebView defaults to UTF-8 and desktop
 * Chrome to windows-1252 for a page that doesn't say. Order as browsers do it: byte order mark,
 * the archive's declared charset, a <meta> in the first 1024 bytes; else UTF-8 when the bytes are
 * valid UTF-8, else windows-1252.
 */
object HtmlCharset {
    fun detect(bytes: ByteArray, declared: String? = null): Charset {
        val head = String(bytes, 0, minOf(bytes.size, PRESCAN_BYTES), Charsets.ISO_8859_1)
        return bom(bytes)
            ?: declared?.let(::forLabel)
            ?: META_CHARSET.find(head)?.let { forLabel(it.groupValues[1]) }
            ?: if (isUtf8(bytes)) Charsets.UTF_8 else windows1252()
    }

    /** The text of [bytes] in [charset], without a byte order mark. */
    fun decode(bytes: ByteArray, charset: Charset): String {
        val skip = when {
            charset == Charsets.UTF_8 && bytes.startsWith(UTF8_BOM) -> UTF8_BOM.size
            charset != Charsets.UTF_8 && bom(bytes) == charset -> UTF16_BOM_BYTES
            else -> 0
        }
        return String(bytes, skip, bytes.size - skip, charset)
    }

    private fun bom(bytes: ByteArray): Charset? = when {
        bytes.startsWith(UTF8_BOM) -> Charsets.UTF_8
        bytes.startsWith(byteArrayOf(0xFE.toByte(), 0xFF.toByte())) -> Charsets.UTF_16BE
        bytes.startsWith(byteArrayOf(0xFF.toByte(), 0xFE.toByte())) -> Charsets.UTF_16LE
        else -> null
    }

    /** WHATWG label handling for the labels pages actually use. */
    internal fun forLabel(label: String): Charset? {
        val name = label.trim().trim('"', '\'').lowercase(Locale.ROOT)
        return when (name) {
            "" -> null
            "utf8", "utf-8", "unicode-1-1-utf-8" -> Charsets.UTF_8
            // A <meta> can't truthfully declare UTF-16 (the bytes it sits in would not be ASCII).
            "utf-16", "utf-16le", "utf-16be" -> Charsets.UTF_8
            "iso-8859-1", "latin1", "l1", "us-ascii", "ascii", "iso8859-1", "cp1252", "windows-1252" -> windows1252()
            else -> runCatching { Charset.forName(name) }.getOrNull()
        }
    }

    private fun windows1252(): Charset = Charset.forName("windows-1252")

    private fun isUtf8(bytes: ByteArray): Boolean = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
        true
    } catch (@Suppress("SwallowedException") e: CharacterCodingException) {
        false
    }

    private fun ByteArray.startsWith(prefix: ByteArray) =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    private const val PRESCAN_BYTES = 1024
    private const val UTF16_BOM_BYTES = 2
    private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private val META_CHARSET = Regex("<meta[^>]+charset\\s*=\\s*[\"']?\\s*([\\w.:-]+)", RegexOption.IGNORE_CASE)
}
