/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.html2pdf

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.print.LayoutCallback
import android.print.PageRange
import android.print.PrintAttributes
import android.print.WriteCallback
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RequiresApi
import com.skeler.scanely.core.pdftools.ToolException
import com.skeler.scanely.core.pdftools.ToolFailure
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.roundToInt

private const val TAG = "HtmlRenderer"

/** Something that didn't settle or fit; each becomes a note for the user and a line in the harness report. */
enum class RenderIssue { LOAD_TIMEOUT, PREPARE_TIMEOUT, SETTLE_TIMEOUT, ONE_PAGE_TOO_LONG, ONE_PAGE_RETRIED }

/** What one render did, for the result notes and FidelityHarness's sidecar file. */
data class HtmlRenderReport(
    val pages: Int,
    val page: PageGeometry,
    val blocked: List<String>,
    val missing: List<String>,
    val navigationsBlocked: List<String>,
    val issues: Set<RenderIssue>,
    /** Milliseconds since the render started at which each stage ended. */
    val timingsMs: Map<String, Long>,
    /** prepare.js's own state: per-stage times, images, broken images, font sizes kept, page height. */
    val prepareState: JSONObject?,
    val visualStateFired: Boolean,
    val rechecks: Int,
    /** The page's h1–h6, for the PDF's bookmarks ([PdfOutline]). */
    val headings: List<OutlineHeading> = emptyList(),
    /** The running-string boxes, printed apart, page for page, to be stamped over the output. */
    val runningStrings: File? = null,
    /** The page's GCPM footnotes, laid out at the foot of their pages before printing. */
    val footnotes: FootnoteLayout? = null,
    /** The running elements' boxes, printed apart, page for page, to be stamped over the output. */
    val runningElements: File? = null
)

/**
 * Loads a document in an offscreen WebView and prints it to a PDF with WebView's own print path,
 * driven directly (onLayout, onWrite) rather than through the system print dialog.
 *
 * No Activity or window is needed: a WebView that has never been attached counts as visible "to
 * allow for background operations" (android_webview BrowserViewRenderer::IsClientVisible), so pages
 * run their scripts and animation frames, and printing re-lays the document out itself. The view
 * is given a size with measure/layout so the page's screen layout (what prepare.js measures) uses
 * the printable width.
 *
 * The same sequence runs on desktop Chrome in scripts/fidelity/html_eval.py; keep the two in step.
 */
// One function per stage of the load-settle-print sequence, so each mirrors a step of html_eval.py.
@Suppress("TooManyFunctions")
@Singleton
class HtmlRenderer @Inject constructor(@param:ApplicationContext private val context: Context) {

    suspend fun render(
        server: HtmlServer,
        entryUrl: String,
        options: HtmlToPdfOptions,
        output: File,
        pageTexts: suspend (File, Int) -> List<String> = { _, _ -> emptyList() }
    ): HtmlRenderReport = withContext(Dispatchers.Main) {
        val clock = Stopwatch()
        val issues = LinkedHashSet<RenderIssue>()
        val geometry = options.pageGeometry()
        val client = Client(server)
        val webView = createWebView()
        try {
            load(webView, client, geometry, entryUrl, issues)
            clock.mark("loaded")
            val settled = settle(webView, client, server, options, issues)
            clock.mark("quiet")
            val visual = visualState(webView).also { clock.mark("visualState") }
            val paged = readPaged(webView, options, geometry)
            val (page, pages) = printPaged(webView, paged, options, settled.state, output, issues, pageTexts)
            client.failIfBroken()
            clock.mark("printed")
            val (strings, elements) = overlays(webView).print(page, paged, output, pages, pageTexts)
            if (strings != null || elements != null) clock.mark("overlays")
            HtmlRenderReport(
                pages = pages,
                page = page,
                blocked = server.blocked.toList(),
                missing = server.missing.toList(),
                navigationsBlocked = client.navigationsBlocked.toList(),
                issues = issues,
                timingsMs = clock.timings,
                prepareState = settled.state,
                visualStateFired = visual,
                rechecks = settled.rechecks,
                headings = paged.headings,
                runningStrings = strings,
                footnotes = paged.footnotes,
                runningElements = elements
            )
        } finally {
            webView.stopLoading()
            webView.destroy()
        }
    }

    private suspend fun load(
        webView: WebView,
        client: Client,
        geometry: PageGeometry,
        entryUrl: String,
        issues: MutableSet<RenderIssue>
    ) {
        setUp(webView, client, geometry)
        webView.loadUrl(entryUrl)
        if (!client.await(LOAD_TIMEOUT_MS) { client.pageFinished }) issues += RenderIssue.LOAD_TIMEOUT
        client.failIfBroken()
    }

    /** WebView throws when its provider is missing or mid-update; that is a failure, not a crash. */
    private fun createWebView(): WebView = try {
        // A light theme, so prefers-color-scheme is light whatever the app's theme (WebView on API 33+
        // follows the context theme's isLightTheme).
        WebView(ContextThemeWrapper(context, android.R.style.Theme_Material_Light_NoActionBar))
    } catch (@Suppress("TooGenericExceptionCaught") e: RuntimeException) {
        Log.w(TAG, "WebView unavailable (${e.javaClass.simpleName})")
        throw ToolException(ToolFailure.Failed("webview unavailable"), e)
    }

    private fun setUp(webView: WebView, client: Client, geometry: PageGeometry) {
        configure(webView.settings)
        webView.webViewClient = client
        val width = (geometry.contentWidthPx * density()).roundToInt()
        val height = (geometry.contentHeightPx * density()).roundToInt()
        webView.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        webView.layout(0, 0, width, height)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure(settings: WebSettings) = settings.apply {
        // Layout scripts (tables built in JS, charts) need it; the page gets no bridge to the app.
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        blockNetworkLoads = true
        cacheMode = WebSettings.LOAD_NO_CACHE
        mediaPlaybackRequiresUserGesture = true
        setGeolocationEnabled(false)
        setSupportMultipleWindows(false)
        setSupportZoom(false)
        useWideViewPort = false
        loadWithOverviewMode = false
        // Desktop Chrome's sizes (WebView's own minimum is 8 px); text zoom pinned so the system
        // font scale doesn't reach the PDF.
        textZoom = FULL_ZOOM
        defaultFontSize = DEFAULT_FONT_PX
        defaultFixedFontSize = DEFAULT_FIXED_FONT_PX
        minimumFontSize = 1
        minimumLogicalFontSize = MINIMUM_LOGICAL_FONT_PX
        // Only reached for characters the bundled fonts lack; html_eval.py sets the same names.
        standardFontFamily = "serif"
        serifFontFamily = "serif"
        sansSerifFontFamily = "sans-serif"
        fixedFontFamily = "monospace"
        cursiveFontFamily = "cursive"
        fantasyFontFamily = "fantasy"
        defaultTextEncodingName = "UTF-8"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) safeBrowsingEnabled = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) isAlgorithmicDarkeningAllowed = false
    }

    private fun density(): Float = context.resources.displayMetrics.density

    private class Settled(val state: JSONObject?, val rechecks: Int)

    /**
     * prepare.js (fonts mapped, sizes kept, images decoded, two frames), then a quiet network: a
     * page that adds pictures after it loaded gets another round, up to [MAX_RECHECKS].
     */
    private suspend fun settle(
        webView: WebView,
        client: Client,
        server: HtmlServer,
        options: HtmlToPdfOptions,
        issues: MutableSet<RenderIssue>
    ): Settled {
        val script = context.assets.open(PREPARE_JS).use { it.readBytes().toString(Charsets.UTF_8) }
        evaluate(webView, script)
        var requestsSeen = server.requests
        val opts = JSONObject().put("backgrounds", options.backgrounds).put("onePage", options.onePage)
        evaluate(webView, "__scanly.start($opts)")
        var state = pollState(webView, client)
        var rechecks = 0
        var quiet = awaitQuiet(client, server)
        while (quiet && server.requests != requestsSeen && rechecks < MAX_RECHECKS) {
            requestsSeen = server.requests
            rechecks++
            evaluate(webView, "__scanly.recheck()")
            state = pollState(webView, client)
            quiet = awaitQuiet(client, server)
        }
        if (!quiet) issues += RenderIssue.SETTLE_TIMEOUT
        if (state?.optBoolean("done") != true) issues += RenderIssue.PREPARE_TIMEOUT
        return Settled(state, rechecks)
    }

    private suspend fun awaitQuiet(client: Client, server: HtmlServer): Boolean =
        client.await(SETTLE_TIMEOUT_MS) { server.inFlight == 0 && server.idleMillis() >= QUIET_MS }

    private suspend fun pollState(webView: WebView, client: Client): JSONObject? {
        val deadline = SystemClock.elapsedRealtime() + SETTLE_TIMEOUT_MS
        var state: JSONObject? = null
        while (SystemClock.elapsedRealtime() < deadline) {
            client.failIfBroken()
            val raw = evaluate(webView, "window.__scanly ? __scanly.state() : '{}'")
            state = raw?.let(::decodeState)
            if (state?.optBoolean("done") == true) break
            delay(POLL_MS)
        }
        return state
    }

    /**
     * The print, and with cross-references ([CrossRefs]) one more that fills in their page numbers.
     */
    @Suppress("LongParameterList")
    private suspend fun printPaged(
        webView: WebView,
        paged: PagedMedia,
        options: HtmlToPdfOptions,
        state: JSONObject?,
        output: File,
        issues: MutableSet<RenderIssue>,
        pageTexts: suspend (File, Int) -> List<String>
    ): Pair<PageGeometry, Int> {
        var printed = print(webView, paged.paper, options, state, output, issues)
        val refs = paged.crossRefs ?: return printed
        val numbers = CrossRefs.pages(refs, pageTexts(output, printed.second))
        evaluate(webView, CrossRefs.updateCall(numbers, paged.boxWidthPx))
        visualState(webView)
        printed = print(webView, paged.paper, options, state, output, issues)
        // A number of another width than the placeholder may have moved a target: find them again
        // (the update keeps the markers' pages in the bookmark-style text search) and reprint once.
        if (numbers.values.any { it.toString().length != CrossRefs.PLACEHOLDER.length }) {
            val again = CrossRefs.pagesByText(refs, pageTexts(output, printed.second), numbers)
            if (again != numbers) {
                evaluate(webView, CrossRefs.updateCall(again, paged.boxWidthPx))
                visualState(webView)
                printed = print(webView, paged.paper, options, state, output, issues)
            }
        }
        Log.w(TAG, "cross-references: ${numbers.size} of ${refs.targets.size} targets placed")
        return printed
    }

    private fun overlays(webView: WebView) =
        OverlayPrints({ evaluate(webView, it) }, { visualState(webView) }, { g, f -> printOnce(webView, g, f) })

    /** evaluateJavascript hands back the JSON of the value: here a JSON string holding JSON. */
    private fun decodeState(raw: String): JSONObject? = runCatching {
        JSONObject(JSONTokener(raw).nextValue() as String)
    }.getOrNull()

    private suspend fun readPaged(webView: WebView, options: HtmlToPdfOptions, chosen: PageGeometry): PagedMedia =
        PagedMediaReader({ evaluate(webView, it) }, { visualState(webView) }, ::asset).read(options, chosen)

    private fun asset(path: String): String = context.assets.open(path).use { it.readBytes().toString(Charsets.UTF_8) }

    /** The script's result, or null when the page is too busy to answer in time. */
    private suspend fun evaluate(webView: WebView, script: String): String? =
        withTimeoutOrNull(EVALUATE_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                webView.evaluateJavascript(script) { if (cont.isActive) cont.resume(it) }
            }
        }

    /**
     * Recorded for the readiness measurements only: an offscreen WebView may never draw, so the
     * callback may never come, and printing doesn't depend on it.
     */
    private suspend fun visualState(webView: WebView): Boolean = withTimeoutOrNull(VISUAL_STATE_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            val callback = object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    if (cont.isActive) cont.resume(true)
                }
            }
            webView.postVisualStateCallback(0, callback)
        }
    } ?: false

    /**
     * Paged, or one page as tall as prepare.js measured the content under the print rules. If the
     * one page still spills (print layout differs a little from the measured screen layout), it is
     * printed once more, taller.
     */
    private suspend fun print(
        webView: WebView,
        paged: PageGeometry,
        options: HtmlToPdfOptions,
        state: JSONObject?,
        output: File,
        issues: MutableSet<RenderIssue>
    ): Pair<PageGeometry, Int> {
        if (!options.onePage) return paged to printOnce(webView, paged, output)
        val measured = state?.optDouble("heightPx", Double.NaN)?.takeIf { !it.isNaN() && it > 0 }
        val tall = measured?.let(paged::onePage)
        if (tall == null) {
            issues += RenderIssue.ONE_PAGE_TOO_LONG
            return paged to printOnce(webView, paged, output)
        }
        val pages = printOnce(webView, tall, output)
        if (pages <= 1) return tall to pages
        issues += RenderIssue.ONE_PAGE_RETRIED
        val taller = tall.copy(heightPt = minOf(tall.heightPt * pages, PageGeometry.MAX_PAGE_PT))
        return taller to printOnce(webView, taller, output)
    }

    private suspend fun printOnce(webView: WebView, page: PageGeometry, output: File): Int {
        val adapter = webView.createPrintDocumentAdapter(output.nameWithoutExtension)
        val signal = CancellationSignal()
        adapter.onStart()
        try {
            val laidOut = suspendCancellableCoroutine<Boolean> { cont ->
                cont.invokeOnCancellation { signal.cancel() }
                val layout = callback { LayoutCallback { if (cont.isActive) cont.resume(it) } }
                adapter.onLayout(null, attributes(page), signal, layout, Bundle())
            }
            if (!laidOut) throw ToolException(ToolFailure.Failed("print layout failed"))
            val ranges = ParcelFileDescriptor.open(output, WRITE_MODE).use { fd ->
                suspendCancellableCoroutine<Array<PageRange>?> { cont ->
                    cont.invokeOnCancellation { signal.cancel() }
                    val write = callback { WriteCallback { if (cont.isActive) cont.resume(it) } }
                    adapter.onWrite(arrayOf(PageRange.ALL_PAGES), fd, signal, write)
                }
            }
            return ranges?.maxOfOrNull { it.end + 1 } ?: throw ToolException(ToolFailure.Failed("print write failed"))
        } finally {
            adapter.onFinish()
        }
    }

    /** 72 dpi: the only resolution at which WebView's exporter gets margins right (see PageGeometry). */
    private fun attributes(page: PageGeometry): PrintAttributes {
        val media = PrintAttributes.MediaSize(
            "scanly_${page.widthPt}x${page.heightPt}",
            "Scanly",
            page.widthMils,
            page.heightMils
        )
        val m = page.marginMils
        return PrintAttributes.Builder()
            .setMediaSize(media)
            .setResolution(PrintAttributes.Resolution("scanly_72", "72 dpi", POINTS_PER_INCH, POINTS_PER_INCH))
            .setMinMargins(PrintAttributes.Margins(m, m, m, m))
            .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
            .build()
    }

    /** The callbacks' constructors are hidden API (see android.print.PrintCallbacks.kt). */
    private inline fun <T> callback(create: () -> T): T = try {
        create()
    } catch (e: LinkageError) {
        Log.w(TAG, "print callbacks refused (${e.javaClass.simpleName})")
        throw ToolException(ToolFailure.Failed("print callbacks unavailable: ${e.javaClass.simpleName}"), e)
    }

    /**
     * Answers every request from [server] (on WebView's IO threads) and refuses every navigation
     * after the first, so a redirecting script can't swap the document out from under the print.
     */
    private class Client(private val server: HtmlServer) : WebViewClient() {
        @Volatile
        var pageFinished = false
            private set

        @Volatile
        private var broken: String? = null

        val navigationsBlocked: MutableList<String> = Collections.synchronizedList(ArrayList())

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            server.started()
            try {
                val response = try {
                    server.serve(request.url.toString())
                } catch (e: HtmlInputException) {
                    broken = e.message
                    null
                }
                if (response == null) return empty()
                val delayMs = server.delayFor(response)
                if (delayMs > 0) SystemClock.sleep(delayMs)
                return WebResourceResponse(
                    response.mimeType,
                    response.charset,
                    response.status,
                    if (response.blocked) "Blocked" else "OK",
                    response.headers,
                    response.open()
                )
            } finally {
                server.finished()
            }
        }

        private fun empty() = WebResourceResponse(
            "text/plain",
            null,
            HtmlResponse.NOT_FOUND,
            "Blocked",
            emptyMap(),
            ByteArray(0).inputStream()
        )

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            navigationsBlocked.add(request.url.toString())
            return true
        }

        override fun onPageFinished(view: WebView, url: String?) {
            pageFinished = true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) broken = "main frame error ${error.errorCode}"
        }

        /** A renderer that dies (out of memory on a huge page) must fail the run, not the app. Called from API 26 only. */
        @RequiresApi(Build.VERSION_CODES.O)
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            broken = if (detail.didCrash()) "renderer crashed" else "renderer killed"
            return true
        }

        fun failIfBroken() {
            broken?.let { reason ->
                Log.w(TAG, "HTML render failed: $reason")
                throw ToolException(if (reason == "page too large") ToolFailure.Damaged else ToolFailure.Failed(reason))
            }
        }

        /** Polls [condition] on the main thread; false when [timeoutMs] passed first. */
        suspend fun await(timeoutMs: Long, condition: () -> Boolean): Boolean {
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (!condition()) {
                failIfBroken()
                if (SystemClock.elapsedRealtime() > deadline) return false
                delay(POLL_MS)
            }
            return true
        }
    }

    private companion object {
        const val PREPARE_JS = "html2pdf/prepare.js"
        const val LOAD_TIMEOUT_MS = 30_000L
        const val SETTLE_TIMEOUT_MS = 20_000L
        const val EVALUATE_TIMEOUT_MS = 10_000L
        const val VISUAL_STATE_TIMEOUT_MS = 1_000L
        const val QUIET_MS = 300L
        const val MAX_RECHECKS = 3
        const val POLL_MS = 25L
        const val FULL_ZOOM = 100
        const val DEFAULT_FONT_PX = 16
        const val DEFAULT_FIXED_FONT_PX = 13
        const val MINIMUM_LOGICAL_FONT_PX = 6
        const val POINTS_PER_INCH = 72
        const val WRITE_MODE = ParcelFileDescriptor.MODE_READ_WRITE or
            ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
    }
}

/** Milliseconds since the render started at which each stage ended. */
private class Stopwatch {
    private val started = SystemClock.elapsedRealtime()
    val timings = LinkedHashMap<String, Long>()

    fun mark(stage: String) {
        timings[stage] = SystemClock.elapsedRealtime() - started
    }
}
