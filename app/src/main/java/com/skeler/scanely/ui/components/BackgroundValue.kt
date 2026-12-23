package com.skeler.scanely.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reset on input changes so copy and export never see a previous document's parsed text. */
@Composable
internal fun <T> rememberBackgroundValue(input: Any?, initial: T, parse: () -> T): T = key(input) {
    produceState(initial) { value = computeForDisplay(parse) }.value
}

/**
 * For what is only looked at: the last value stays until the one for the new [input] is ready, so a
 * change of view swaps in one frame instead of going blank. Null [parse] means not known yet.
 */
@Composable
internal fun <T : Any> rememberLatestValue(input: Any?, parse: (() -> T)?): T? {
    var latest by remember { mutableStateOf<T?>(null) }
    LaunchedEffect(input) { if (parse != null) latest = computeForDisplay(parse) }
    return latest
}

internal suspend fun <T> computeForDisplay(parse: () -> T): T = withContext(Dispatchers.Default) { parse() }
