@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.skeler.scanely.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.skeler.scanely.R
import com.skeler.scanely.navigation.EaseOutExpo

/** The search field, in the title's place beside the back button and as tall, so the text does not move. */
@Composable
fun ResultFindField(find: TextFindState) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(find) { if (find.wantsKeyboard) focus.requestFocus() }

    AnimatedVisibility(
        visibleState = remember { MutableTransitionState(false).apply { targetState = true } },
        enter = fadeIn(tween(FIELD_FADE_MS, easing = EaseOutExpo)),
        modifier = Modifier.height(RESULT_HEADER_HEIGHT)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            // Past the back button, which stays where it was and closes the search.
            modifier = Modifier.fillMaxWidth().padding(start = 68.dp, end = 20.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.fillMaxWidth().height(44.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp)) {
                    FindInput(find, Modifier.weight(1f).focusRequester(focus))
                    if (find.query.text.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                find.query.clearText()
                                focus.requestFocus()
                            },
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.chat_search_clear),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FindInput(find: TextFindState, modifier: Modifier) {
    val style = MaterialTheme.typography.bodyLarge.copy(
        color = MaterialTheme.colorScheme.onSurface,
        textDirection = TextDirection.Content
    )
    BasicTextField(
        state = find.query,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
        onKeyboardAction = { find.next() },
        decorator = { field ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (find.query.text.isEmpty()) {
                    Text(
                        text = stringResource(R.string.cmp_find_hint),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                field()
            }
        },
        modifier = modifier.padding(end = 8.dp)
    )
}

/** Which match is on screen and the way to the others, above the keyboard where the thumb is. */
@Composable
fun ResultFindBar(find: TextFindState) {
    ResultBarFrame {
        val count = find.count
        Text(
            text = when {
                find.query.text.isBlank() || count == null -> ""
                count == 0 -> stringResource(R.string.cmp_find_none)
                else -> stringResource(R.string.scr_transcribe_key_terms_count, find.position + 1, count)
            },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .weight(1f)
                .semantics { liveRegion = LiveRegionMode.Polite }
        )
        val hasMatches = count != null && count > 0
        BarIconButton(
            Icons.Rounded.KeyboardArrowUp,
            stringResource(R.string.cmp_find_previous),
            enabled = hasMatches,
            onClick = find::previous
        )
        BarIconButton(
            Icons.Rounded.KeyboardArrowDown,
            stringResource(R.string.cmp_find_next),
            enabled = hasMatches,
            onClick = find::next
        )
    }
}

/** The results screens' title row. */
val RESULT_HEADER_HEIGHT = 64.dp
private const val FIELD_FADE_MS = 160
