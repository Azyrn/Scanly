package com.skeler.scanely.ui.incoming

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.skeler.scanely.R
import com.skeler.scanely.core.pdftools.PdfTool
import com.skeler.scanely.ui.pdftools.ToolTile
import kotlinx.coroutines.launch

/** "What do you want to do?" for files shared to Scanly: the likely tools, then every other that fits. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IncomingSheet(
    plan: IncomingPlan.Choose,
    name: String?,
    count: Int,
    onChoice: (IncomingChoice) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    val scope = rememberCoroutineScope()
    var showAll by remember { mutableStateOf(false) }
    val choose: (IncomingChoice) -> Unit = { choice ->
        scope.launch { sheetState.hide() }.invokeOnCompletion { onChoice(choice) }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = SHEET_PADDING)
                .padding(bottom = SHEET_PADDING)
        ) {
            Text(
                text = stringResource(R.string.incoming_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            val subject = if (count > 1) pluralStringResource(R.plurals.incoming_photos, count, count) else name
            if (subject != null) {
                Text(
                    text = subject,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.padding(top = SUBJECT_GAP)
                )
            }
            Tiles(plan.first, plan.first.size, choose, Modifier.padding(top = SECTION_GAP))
            when {
                plan.more.isEmpty() -> Unit
                showAll -> Tiles(plan.more, COLUMNS, choose)
                else -> TextButton(onClick = { showAll = true }) {
                    Text(stringResource(R.string.incoming_all_tools))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Tiles(
    choices: List<IncomingChoice>,
    columns: Int,
    onChoice: (IncomingChoice) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxWidth()) {
        choices.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { choice ->
                    ToolTile(
                        tool = choice.lookAlike,
                        locked = false,
                        container = BottomSheetDefaults.ContainerColor,
                        onClick = { onChoice(choice) },
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Reading a photo's text has the name and icon of the tool that does the same for a PDF. */
private val IncomingChoice.lookAlike: PdfTool
    get() = when (this) {
        is IncomingChoice.Tool -> tool
        IncomingChoice.ReadText -> PdfTool.EXTRACT_TEXT
    }

private const val COLUMNS = 4
private val SHEET_PADDING = 20.dp
private val SUBJECT_GAP = 4.dp
private val SECTION_GAP = 12.dp
