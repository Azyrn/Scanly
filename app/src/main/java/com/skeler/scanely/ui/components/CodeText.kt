package com.skeler.scanely.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import com.skeler.scanely.core.text.code.CodeColors
import com.skeler.scanely.core.text.code.CodeHighlighter

/** Program text in the colours that suit its [background]. */
@Composable
internal fun codeText(code: String, language: String, background: Color): AnnotatedString {
    val isDark = background.luminance() < HALF_LIGHT
    // Later colours do not move a letter, so a long program may get them after it is on the screen.
    if (code.length <= COLOURED_AT_ONCE_CHARS) {
        return remember(
            code,
            language,
            isDark
        ) { coloured(code, language, isDark) }
    }
    return rememberBackgroundValue(Triple(code, language, isDark), AnnotatedString(code)) {
        coloured(code, language, isDark)
    }
}

private fun coloured(code: String, language: String, isDark: Boolean): AnnotatedString = buildAnnotatedString {
    append(code)
    val colors = if (isDark) CodeColors.onDark else CodeColors.onLight
    CodeHighlighter.tokens(code, language).forEach { token ->
        addStyle(SpanStyle(color = Color(OPAQUE or colors.getValue(token.kind))), token.start, token.end)
    }
}

private const val OPAQUE = 0xFF shl 24
private const val HALF_LIGHT = 0.18f
private const val COLOURED_AT_ONCE_CHARS = 2_000
