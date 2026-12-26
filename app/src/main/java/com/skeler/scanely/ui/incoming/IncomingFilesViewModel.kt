package com.skeler.scanely.ui.incoming

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import com.skeler.scanely.core.common.UriNames
import com.skeler.scanely.core.incoming.IncomingFiles
import com.skeler.scanely.core.incoming.IncomingRequest
import com.skeler.scanely.core.pdfeditor.PdfEntitlementGate
import com.skeler.scanely.core.pdftools.PdfTool
import com.skeler.scanely.core.pdftools.ToolInput
import com.skeler.scanely.ui.pdftools.ToolSpec
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** A request once its files have been looked at. [name] is the first file's, for the sheet's title. */
internal class IncomingLook(val plan: IncomingPlan, val name: String?)

@HiltViewModel
class IncomingFilesViewModel @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    private val incoming: IncomingFiles,
    private val gate: PdfEntitlementGate,
    private val specs: Map<PdfTool, @JvmSuppressWildcards ToolSpec>
) : ViewModel() {

    /** Asks each file's provider what it is; a provider can be slow, and can throw anything. */
    internal suspend fun look(request: IncomingRequest): IncomingLook = withContext(Dispatchers.IO) {
        val names = request.uris.map { UriNames.displayName(appContext, it) }
        val kinds = request.uris.mapIndexed { index, uri ->
            // The address may end in the name that a provider does not give.
            incomingKind(typeOf(uri), names[index] ?: uri.lastPathSegment, request.mimeType)
        }
        IncomingLook(planFor(kinds, offered()), names.firstOrNull())
    }

    fun handOver(uris: List<Uri>): String = incoming.handOver(uris)

    private fun typeOf(uri: Uri): String? = runCatching { appContext.contentResolver.getType(uri) }.getOrNull()

    /** A tool behind Pro is left out for everyone else, as the sheet has no paywall of its own. */
    private fun offered(): Map<PdfTool, ToolInput> = PdfTool.entries
        .filter { !it.requiresPro || gate.isPro.value }
        .mapNotNull { tool ->
            val input = when {
                tool.opensEditor -> ToolInput.PDF
                tool == PdfTool.MARKDOWN_READER -> ToolInput.TEXT
                else -> specs[tool]?.input
            }
            input?.let { tool to it }
        }
        .toMap()
}
