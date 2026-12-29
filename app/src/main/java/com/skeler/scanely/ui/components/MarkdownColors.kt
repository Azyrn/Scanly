package com.skeler.scanely.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.skeler.scanely.core.text.MarkdownParser
import com.skeler.scanely.core.text.MdAlign
import com.skeler.scanely.core.text.MdSpan

/**
 * The colours inline Markdown is drawn in, taken once from the theme so text can be styled off the main thread,
 * and the [sections] its `#links` lead to, where the whole document is on the screen.
 */
@Immutable
internal data class MarkdownColors(
    val link: Color,
    val code: Color,
    val highlight: Color,
    val sections: SectionLinks? = null
)

@Composable
internal fun rememberMarkdownColors(): MarkdownColors {
    val scheme = MaterialTheme.colorScheme
    val sections = LocalSectionLinks.current
    return remember(scheme, sections) {
        MarkdownColors(scheme.primary, scheme.surfaceContainerHigh, scheme.tertiaryContainer, sections)
    }
}

/**
 * Inline Markdown as Compose text. Only web and mail addresses open, and sections of the document itself: a scan
 * must not launch anything else.
 */
internal fun styledMarkdown(source: String, colors: MarkdownColors, drawings: DrawingWriter): StyledText {
    return drawings.styled(buildAnnotatedString { appendMarkdown(source, colors, drawings) })
}

private fun AnnotatedString.Builder.appendMarkdown(
    source: String,
    colors: MarkdownColors,
    drawings: DrawingWriter
) {
    val linked = TextLinkStyles(SpanStyle(color = colors.link, textDecoration = TextDecoration.Underline))
    MarkdownParser.parseInline(source).forEach { span ->
        if (span.math != null) {
            drawings.append(this, span.math)
            return@forEach
        }
        val target = span.link?.let { linkTo(it, linked, colors.sections) }
        val style = spanStyle(span, colors)
        val add = {
            val isDrawn = span.image != null && drawings.append(this, span.image)
            if (!isDrawn) withStyle(style) { append(span.text) }
        }
        if (target == null) add() else withLink(target) { add() }
    }
}

private fun linkTo(link: String, styles: TextLinkStyles, sections: SectionLinks?): LinkAnnotation? = when {
    OPENED.any { link.startsWith(it, ignoreCase = true) } -> LinkAnnotation.Url(link, styles)
    sections != null && sections.leadsSomewhere(link) ->
        LinkAnnotation.Clickable(link, styles) { sections.open(link) }
    else -> null
}

private fun spanStyle(span: MdSpan, colors: MarkdownColors): SpanStyle {
    val decorations = listOfNotNull(
        TextDecoration.Underline.takeIf { span.underline || span.link != null },
        TextDecoration.LineThrough.takeIf { span.strike }
    )
    val script = when {
        span.superscript -> SpanStyle(baselineShift = BaselineShift.Superscript, fontSize = SCRIPT_SIZE)
        span.subscript -> SpanStyle(baselineShift = BaselineShift.Subscript, fontSize = SCRIPT_SIZE)
        else -> SpanStyle()
    }
    return script.merge(
        SpanStyle(
            color = if (span.link != null) colors.link else Color.Unspecified,
            fontWeight = FontWeight.Bold.takeIf { span.bold },
            fontStyle = FontStyle.Italic.takeIf { span.italic },
            fontFamily = FontFamily.Monospace.takeIf { span.code },
            background = background(span, colors),
            textDecoration = decorations.takeIf { it.isNotEmpty() }?.let(TextDecoration::combine)
        )
    )
}

private fun background(span: MdSpan, colors: MarkdownColors): Color = when {
    span.highlight -> colors.highlight
    span.code -> colors.code
    else -> Color.Unspecified
}

internal fun MdAlign.textAlign(): TextAlign = when (this) {
    MdAlign.NONE -> TextAlign.Unspecified
    MdAlign.LEFT -> TextAlign.Left
    MdAlign.CENTER -> TextAlign.Center
    MdAlign.RIGHT -> TextAlign.Right
}

/**
 * A quote's bar at the start of its text, running on over the [gap] to the next block of the same quote.
 * Drawn, not laid out, so what is quoted may measure itself late.
 */
internal fun Modifier.quoteBar(color: Color, gap: Dp = 0.dp): Modifier = drawBehind {
    val width = BAR_WIDTH.toPx()
    val left = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - width
    // As far as into the next one's round end, or the join would show as a notch.
    val on = if (gap > 0.dp) gap.toPx() + width else 0f
    drawRoundRect(color, Offset(left, 0f), Size(width, size.height + on), CornerRadius(width / 2))
}.padding(start = BAR_WIDTH + BAR_GAP)

private val OPENED = listOf("https://", "http://", "mailto:")
private val SCRIPT_SIZE = 0.75.em
private val BAR_WIDTH = 3.dp
private val BAR_GAP = 10.dp
