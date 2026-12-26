package com.skeler.scanely.ui.incoming

import androidx.activity.ComponentActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import com.skeler.scanely.IncomingFilesEntryPoint
import com.skeler.scanely.R
import com.skeler.scanely.core.incoming.IncomingRequest
import com.skeler.scanely.core.pdftools.PdfTool
import com.skeler.scanely.navigation.Departures
import com.skeler.scanely.navigation.Destination
import com.skeler.scanely.navigation.OutsideVisit
import com.skeler.scanely.navigation.moveWhenSettled
import com.skeler.scanely.navigation.returnToCaller
import com.skeler.scanely.navigation.screenStack
import com.skeler.scanely.ui.pdfeditor.EditorTool
import com.skeler.scanely.ui.pdfeditor.PdfStudioViewModel
import com.skeler.scanely.ui.viewmodel.UnifiedScanViewModel
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first

/** Takes files from other apps to the screen that works on them, asking first when several could. */
@Composable
internal fun IncomingFilesHost(
    controller: NavHostController,
    departures: Departures,
    visit: OutsideVisit,
    activity: ComponentActivity
) {
    val context = LocalContext.current.applicationContext
    val incoming = remember {
        EntryPointAccessors.fromApplication(context, IncomingFilesEntryPoint::class.java).incomingFiles()
    }
    val request by incoming.request.collectAsStateWithLifecycle()
    // Nothing more is built until there is a file: this is composed on every start of the app.
    val arrived = request ?: return
    key(arrived) {
        IncomingFlow(
            request = arrived,
            controller = controller,
            departures = departures,
            visit = visit,
            activity = activity,
            onHandled = { incoming.handled(arrived) }
        )
    }
}

@Composable
private fun IncomingFlow(
    request: IncomingRequest,
    controller: NavHostController,
    departures: Departures,
    visit: OutsideVisit,
    activity: ComponentActivity,
    onHandled: () -> Unit
) {
    val vm: IncomingFilesViewModel = hiltViewModel(activity)
    val studio: PdfStudioViewModel = hiltViewModel(activity)
    val scans: UnifiedScanViewModel = hiltViewModel(activity)

    var choice by remember {
        val edit = IncomingChoice.Tool(PdfTool.EDIT)
        mutableStateOf<IncomingChoice?>(edit.takeIf { request.opensPdf })
    }
    var look by remember { mutableStateOf<IncomingLook?>(null) }
    var askToDiscard by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }

    LaunchedEffect(choice, discard) {
        val chosen = choice
        if (chosen == null) {
            val found = vm.look(request)
            if (found.plan is IncomingPlan.Run) choice = IncomingChoice.Tool(found.plan.tool) else look = found
            return@LaunchedEffect
        }
        val replacesDocument = chosen is IncomingChoice.Tool && chosen.tool.opensEditor && controller.isEditorOpen()
        // Waits out a save, which is still working on the document this would replace.
        if (replacesDocument && !discard && studio.uiState.first { !it.isBusy }.canSave) {
            askToDiscard = true
            return@LaunchedEffect
        }
        controller.moveWhenSettled(departures) {
            controller.start(chosen, request, vm, studio, scans)
            if (request.fromOutside) controller.currentBackStackEntry?.let { visit.begin(it.id) }
        }
        onHandled()
    }

    val dismiss = {
        onHandled()
        if (request.fromOutside) returnToCaller(activity)
    }
    val found = look
    when (val plan = found?.plan) {
        is IncomingPlan.Choose -> IncomingSheet(
            plan = plan,
            name = found.name,
            count = request.uris.size,
            onChoice = {
                look = null
                choice = it
            },
            onDismiss = dismiss
        )
        IncomingPlan.Unsupported -> AlertDialog(
            onDismissRequest = dismiss,
            text = { Text(stringResource(R.string.incoming_unsupported)) },
            confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.scan_close)) } }
        )
        else -> Unit
    }
    if (askToDiscard) {
        DiscardEditsDialog(
            onDiscard = {
                askToDiscard = false
                discard = true
            },
            onKeep = onHandled
        )
    }
}

/** The document already open has edits that opening another file would drop. */
@Composable
private fun DiscardEditsDialog(onDiscard: () -> Unit, onKeep: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.pe_discard_title)) },
        text = { Text(stringResource(R.string.pe_discard_body)) },
        confirmButton = {
            TextButton(onClick = onDiscard) {
                Text(stringResource(R.string.scr_transcribe_discard), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onKeep) { Text(stringResource(R.string.scr_scan_review_keep)) }
        }
    )
}

/** "Open with" on a PDF goes straight to the editor, without asking its provider what it is. */
private val IncomingRequest.opensPdf: Boolean
    get() = opens && uris.isNotEmpty() && incomingKind(null, null, mimeType) == IncomingKind.PDF

private fun NavHostController.isEditorOpen(): Boolean =
    screenStack().value.any { it.destination.hasRoute(Destination.PdfStudio::class) }

/** The editor and the text scan each hold one document, so a new one takes the old one's place. */
private fun NavHostController.start(
    choice: IncomingChoice,
    request: IncomingRequest,
    vm: IncomingFilesViewModel,
    studio: PdfStudioViewModel,
    scans: UnifiedScanViewModel
) {
    when {
        choice is IncomingChoice.Tool && choice.tool.opensEditor -> {
            studio.open(request.uris.first(), if (choice.tool == PdfTool.SIGN) EditorTool.SIGNATURE else null)
            navigate(Destination.PdfStudio) { popUpTo(Destination.PdfStudio::class) { inclusive = true } }
        }
        choice == IncomingChoice.Tool(PdfTool.MARKDOWN_READER) ->
            navigate(Destination.MarkdownReader(request.uris.first().toString()))
        choice is IncomingChoice.Tool ->
            navigate(Destination.PdfTool(choice.tool.name, handoff = vm.handOver(request.uris)))
        else -> {
            scans.processImages(request.uris)
            navigate(Destination.UnifiedResults) { popUpTo(Destination.UnifiedResults::class) { inclusive = true } }
        }
    }
}
