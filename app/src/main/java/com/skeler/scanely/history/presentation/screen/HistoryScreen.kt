@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.skeler.scanely.history.presentation.screen

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.skeler.scanely.R
import com.skeler.scanely.core.presentation.components.svg.DynamicColorImageVectors
import com.skeler.scanely.core.presentation.components.svg.vectors.noSearchResult
import com.skeler.scanely.history.data.HistoryItem
import com.skeler.scanely.history.presentation.HistoryViewModel
import com.skeler.scanely.navigation.Destination
import com.skeler.scanely.navigation.LocalNavigator
import com.skeler.scanely.ui.ScanViewModel
import java.text.SimpleDateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen() {
    val activity = LocalActivity.current as ComponentActivity
    val scanViewModel: ScanViewModel = hiltViewModel(activity)
    val historyViewModel: HistoryViewModel = hiltViewModel()
    val navigator = LocalNavigator.current

    val historyItems by historyViewModel.historyItems.collectAsState()

    val topBarScrollBehavior =
        TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val listState = rememberLazyListState()
    var lastScrollOffset by remember { mutableIntStateOf(0) }
    val isFabExpanded by remember {
        derivedStateOf {
            listState.shouldFabExpand(lastScrollOffset) {
                lastScrollOffset = it
            }
        }
    }

    var showClearConfirmDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            LargeTopAppBar(
                scrollBehavior = topBarScrollBehavior,
                title = {
                    val collapsedFraction = topBarScrollBehavior.state.collapsedFraction
                    val expandedFontSize = 33.sp
                    val collapsedFontSize = 20.sp

                    val fontSize = lerp(expandedFontSize, collapsedFontSize, collapsedFraction)
                    Text(
                        modifier = Modifier.basicMarquee(),
                        text = stringResource(R.string.set_history_title),
                        maxLines = 1,
                        fontSize = fontSize,
                        letterSpacing = 0.05.em
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { navigator.back() }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.pdf_tools_back)
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            if (historyItems.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    modifier = Modifier.padding(bottom = 10.dp),
                    elevation = FloatingActionButtonDefaults.elevation(
                        defaultElevation = 0.dp,
                        pressedElevation = 0.dp,
                        focusedElevation = 0.dp,
                        hoveredElevation = 0.dp
                    ),
                    expanded = isFabExpanded,
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.set_history_clear)
                        )
                    },
                    text = {
                        Text(stringResource(R.string.set_history_clear_all))
                    },
                    onClick = {
                        showClearConfirmDialog = true
                    }
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        if (historyItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(40.dp)
            ) {
                NoHistoryUi(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 65.dp)
                        .align(Alignment.Center)
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .nestedScroll(topBarScrollBehavior.nestedScrollConnection),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(16.dp)
            ) {
                items(historyItems, key = { it.id }) { item ->
                    SwipeToDeleteRow(
                        onDelete = { historyViewModel.deleteItem(item.id) },
                        background = { progress -> DeleteBackground(progress) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem()
                    ) {
                        HistoryItemCard(
                            item = item,
                            onClick = {
                                scanViewModel.setHistoryText(item.text, item.id)
                                navigator.go(Destination.Results)
                            }
                        )
                    }
                }
            }
        }
    }

    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            title = { Text(stringResource(R.string.set_history_clear)) },
            text = { Text(stringResource(R.string.set_history_clear_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        historyViewModel.clearHistory()
                        showClearConfirmDialog = false
                    }
                ) {
                    Text(stringResource(R.string.set_history_delete_all), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmDialog = false }) {
                    Text(stringResource(R.string.settings_language_cancel))
                }
            }
        )
    }
}

private const val PREVIEW_CHARS = 400

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryItemCard(
    modifier: Modifier = Modifier,
    item: HistoryItem,
    onClick: () -> Unit
) {
    val locale = LocalLocale.current.platformLocale
    val formatter = remember(locale) { SimpleDateFormat("MMM dd, yyyy • HH:mm", locale) }
    val timestamp = remember(formatter, item.timestamp) { formatter.format(Date(item.timestamp)) }
    // Two lines are shown, but Text measures all it is given, and a scan can be a hundred pages.
    val preview = remember(item.text) { item.text.take(PREVIEW_CHARS) }

    Card(
        onClick = onClick,
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                text = preview,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = timestamp,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun NoHistoryUi(modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Image(
            imageVector = DynamicColorImageVectors.noSearchResult(),
            contentDescription = null,
        )

        Text(
            text = stringResource(R.string.set_history_empty),
            style = MaterialTheme.typography.bodyMediumEmphasized,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 20.dp)
        )
    }
}

private fun LazyListState.shouldFabExpand(
    lastScrollOffset: Int,
    onScrollOffsetChanged: (Int) -> Unit
): Boolean {
    val currentOffset = firstVisibleItemIndex * 1000 + firstVisibleItemScrollOffset
    val isScrollingUp = currentOffset < lastScrollOffset
    onScrollOffsetChanged(currentOffset)

    val atTop = firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0
    // Expanded at the top, when everything fits, and while scrolling up; collapsed otherwise.
    return atTop || fitsOnScreen() || isScrollingUp
}

private fun LazyListState.fitsOnScreen(): Boolean {
    val info = layoutInfo
    val visible = info.visibleItemsInfo
    val lastVisible = visible.lastOrNull()

    if (info.totalItemsCount == 0 || lastVisible == null) return true
    val allItemsVisible = info.totalItemsCount == visible.size
    val lastBottom = lastVisible.offset + lastVisible.size
    return allItemsVisible && lastBottom <= info.viewportEndOffset
}

/** Revealed behind a swiped row; the icon grows into place as the row nears the delete point. */
@Composable
private fun DeleteBackground(progress: () -> Float) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.errorContainer, MaterialTheme.shapes.medium)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.CenterEnd
    ) {
        Icon(
            imageVector = Icons.Rounded.Delete,
            contentDescription = stringResource(R.string.chat_delete_confirm),
            tint = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.graphicsLayer {
                val shown = progress()
                alpha = shown
                val scale = DELETE_ICON_MIN_SCALE + (1f - DELETE_ICON_MIN_SCALE) * shown
                scaleX = scale
                scaleY = scale
            }
        )
    }
}

/** The delete icon starts this small and reaches full size at the delete point. */
private const val DELETE_ICON_MIN_SCALE = 0.6f
