package com.skeler.scanely.ui.components

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintManager
import android.util.Base64
import android.util.Log
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.skeler.scanely.R
import com.skeler.scanely.core.text.MarkdownHtml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Prints through the system print dialog (which also offers Save as PDF).
 * [asMarkdown] renders the text's Markdown structure; otherwise it prints verbatim.
 */
@Composable
fun rememberMarkdownPrinter(): (text: String, asMarkdown: Boolean) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(context, scope) {
        {
                text, asMarkdown ->
            scope.launch { print(context, text, asMarkdown) }
        }
    }
}

private suspend fun print(context: Context, text: String, asMarkdown: Boolean) {
    if (text.isBlank()) return
    val html = withContext(Dispatchers.Default) {
        if (asMarkdown) MarkdownHtml.render(text) { mathFont(context) } else MarkdownHtml.renderPlain(text)
    }
    val jobName = "Scanly_" +
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())

    val printManager = context.getSystemService(PrintManager::class.java)
    try {
        printHtml(WebView(context), html, jobName) { adapter ->
            printManager.print(
                jobName,
                adapter,
                PrintAttributes.Builder()
                    .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                    .build()
            )
        }
    } catch (e: ActivityNotFoundException) {
        // The print spooler is a system app a user can remove; without it there is no dialog to open.
        Log.w(TAG, "No print service", e)
        Toast.makeText(context, R.string.cmp_print_unavailable, Toast.LENGTH_SHORT).show()
    }
}

/** The equation font inside the page itself, which has no other way to it. */
@SuppressLint("ResourceType") // A font is a file in the app like any raw resource.
internal fun mathFont(context: Context): String {
    val font = context.resources.openRawResource(R.font.stix_two_math).use { it.readBytes() }
    return "data:font/ttf;base64," + Base64.encodeToString(font, Base64.NO_WRAP)
}

private const val TAG = "MarkdownPrint"

/**
 * Loads [html] into [webView] and hands its print adapter to [submit]. Until [submit] returns, this
 * coroutine owns the WebView and destroys it (on the main thread) if cancelled or failed while the page
 * loads, e.g. the user left Results; after it, the adapter owns it and destroys it once, in onFinish.
 */
internal suspend fun printHtml(
    webView: WebView,
    html: String,
    jobName: String,
    submit: (PrintDocumentAdapter) -> Unit
) {
    var handedOff = false
    try {
        suspendCancellableCoroutine { done ->
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    if (!done.isActive) return
                    try {
                        submit(releasingAdapter(view.createPrintDocumentAdapter(jobName), view))
                    } catch (e: ActivityNotFoundException) {
                        done.resumeWithException(e)
                        return
                    }
                    handedOff = true
                    done.resume(Unit)
                }
            }
            webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        }
    } finally {
        if (!handedOff) {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                webView.stopLoading()
                webView.destroy()
            }
        }
    }
}

/** Frees the WebView (and the Activity it references) once the print job is done with it. */
private fun releasingAdapter(delegate: PrintDocumentAdapter, view: WebView) =
    object : PrintDocumentAdapter() {
        override fun onStart() = delegate.onStart()

        override fun onLayout(
            oldAttributes: PrintAttributes?,
            newAttributes: PrintAttributes?,
            cancellationSignal: CancellationSignal?,
            callback: LayoutResultCallback?,
            extras: Bundle?
        ) = delegate.onLayout(oldAttributes, newAttributes, cancellationSignal, callback, extras)

        override fun onWrite(
            pages: Array<out PageRange>?,
            destination: ParcelFileDescriptor?,
            cancellationSignal: CancellationSignal?,
            callback: WriteResultCallback?
        ) = delegate.onWrite(pages, destination, cancellationSignal, callback)

        private var released = false

        override fun onFinish() {
            delegate.onFinish()
            if (released) return
            released = true
            view.destroy()
        }
    }
