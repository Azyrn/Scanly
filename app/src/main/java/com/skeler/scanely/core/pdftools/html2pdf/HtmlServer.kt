/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.html2pdf

import java.io.File
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/** Opens an app asset (or a classpath resource such as pdfbox's Liberation Sans) by path. */
fun interface AssetSource {
    fun open(path: String): InputStream?
}

/** One answer to a request; exactly one of [file] and [bytes] is set. */
class HtmlResponse(
    val status: Int,
    val mimeType: String,
    val charset: String?,
    val headers: Map<String, String>,
    val file: File? = null,
    val bytes: ByteArray? = null
) {
    val blocked: Boolean get() = status != OK

    fun open(): InputStream = file?.inputStream() ?: (bytes ?: ByteArray(0)).inputStream()

    companion object {
        const val OK = 200
        const val NOT_FOUND = 404
    }
}

/**
 * Answers every request a document makes, so conversion never depends on the network: the page's
 * own files from [site], the bundled fonts from [assets], and for anything else an empty 404 with
 * the URL kept for the user's note. HTML is decoded, given the injected head
 * ([HtmlInjection.HEAD]) and served as UTF-8.
 *
 * Plain Kotlin on purpose: the WebView's shouldInterceptRequest wraps it on the phone, and
 * tools/hostconv runs the very same code for the desktop Chrome reference (html_eval.py), so both
 * renderers receive byte-identical responses. Called from WebView's IO threads, hence the
 * synchronized collections.
 */
class HtmlServer(
    private val site: HtmlSite,
    private val assets: AssetSource,
    /** Test fixtures only: how long font and image responses are held back, to exercise readiness. */
    private val slowResourcesMs: Long = 0
) {
    /** URLs on other hosts the page asked for, in first-request order. */
    val blocked: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())

    /** URLs that would have been the page's own files, but the pick didn't contain them. */
    val missing: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())

    private val requestCount = AtomicInteger()
    private val inFlightCount = AtomicInteger()

    /** Requests started so far; a count that grows after the page settled means it loaded more. */
    val requests: Int get() = requestCount.get()

    @Volatile
    private var lastActivityNanos = System.nanoTime()

    val inFlight: Int get() = inFlightCount.get()

    /** How long ago the last request started or finished. */
    fun idleMillis(): Long = (System.nanoTime() - lastActivityNanos) / NANOS_PER_MILLI

    /** Marks a request as started; pair with [finished]. The WebView side calls these around [serve]. */
    fun started() {
        requestCount.incrementAndGet()
        inFlightCount.incrementAndGet()
        lastActivityNanos = System.nanoTime()
    }

    fun finished() {
        inFlightCount.decrementAndGet()
        lastActivityNanos = System.nanoTime()
    }

    fun serve(url: String): HtmlResponse {
        val clean = withoutFragment(url)
        val bundledFont = if (clean.startsWith(FONT_PREFIX)) font(clean.substringAfterLast('/')) else null
        val found = if (bundledFont == null) site.resolve(clean) else null
        return when {
            bundledFont != null -> bundledFont
            found == null -> notFound(clean)
            MimeTypes.isHtml(found.mimeType) -> html(found)
            site.rewritesCidLinks && found.mimeType == "text/css" -> css(found)
            else -> HtmlResponse(HtmlResponse.OK, found.mimeType, found.charset, HEADERS, file = found.file)
        }
    }

    private fun notFound(url: String): HtmlResponse {
        // WebView asks for the origin's favicon on its own; the page never referenced it, so it is not a skipped resource.
        when {
            url == FAVICON -> Unit
            site.isLocal(url) -> missing.add(url)
            else -> blocked.add(url)
        }
        return HtmlResponse(HtmlResponse.NOT_FOUND, "text/plain", null, HEADERS, bytes = ByteArray(0))
    }

    /** Latin-1 round-trips every byte, so the stylesheet's own encoding is left as it was. */
    private fun css(found: SiteFile): HtmlResponse {
        val css = CidLinks.rewrite(found.file.readText(Charsets.ISO_8859_1)).toByteArray(Charsets.ISO_8859_1)
        return HtmlResponse(HtmlResponse.OK, found.mimeType, found.charset, HEADERS, bytes = css)
    }

    /** Only fonts and images are held back; the document and its styles arrive at once. */
    fun delayFor(response: HtmlResponse): Long =
        if (slowResourcesMs > 0 && (response.mimeType.startsWith("font/") || response.mimeType.startsWith("image/"))) {
            slowResourcesMs
        } else {
            0
        }

    private fun font(name: String): HtmlResponse? {
        val path = BundledFonts.files[name] ?: return null
        val bytes = assets.open(path)?.use { it.readBytes() } ?: return null
        return HtmlResponse(HtmlResponse.OK, "font/ttf", null, HEADERS, bytes = bytes)
    }

    private fun html(found: SiteFile): HtmlResponse {
        if (found.file.length() > MAX_HTML_BYTES) throw HtmlInputException("page too large")
        val bytes = found.file.readBytes()
        val decoded = HtmlCharset.decode(bytes, HtmlCharset.detect(bytes, found.charset))
        val text = if (site.rewritesCidLinks) CidLinks.rewrite(decoded) else decoded
        val served = HtmlInjection.transform(text).toByteArray(Charsets.UTF_8)
        return HtmlResponse(HtmlResponse.OK, found.mimeType, "utf-8", HEADERS, bytes = served)
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
        const val FONT_PREFIX = LOCAL_ORIGIN + ASSET_PREFIX + "fonts/"
        private const val FAVICON = "$LOCAL_ORIGIN/favicon.ico"

        /** A 300-page report is a few megabytes; past this the page would not fit in the app's memory twice over. */
        const val MAX_HTML_BYTES = 32L * 1024 * 1024

        /** Fonts are fetched cross-origin from an MHTML page's own origin, so they must allow it. */
        val HEADERS = mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store")
    }
}
