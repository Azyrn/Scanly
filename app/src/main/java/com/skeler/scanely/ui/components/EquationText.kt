package com.skeler.scanely.ui.components

import android.content.Context
import android.util.LruCache
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLocaleList
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import com.skeler.scanely.core.pdf.MathPainter
import com.skeler.scanely.core.text.MarkdownParser
import com.skeler.scanely.core.text.MdBlock
import com.skeler.scanely.core.text.MdPictures
import com.skeler.scanely.core.text.math.MathEquation
import com.skeler.scanely.core.text.math.MathPicture
import com.skeler.scanely.core.text.unwrapped
import kotlin.math.max

/** Text with equations and pictures in it. What they spell is in [text], so it can be searched, selected and read aloud. */
@Immutable
internal class StyledText(
    val text: AnnotatedString,
    val drawings: Map<String, InlineDrawing> = emptyMap(),
    /** The letters of [text] that the drawings stand for. */
    val places: List<IntRange> = emptyList(),
    /** How many letters any line of it has at least, about. */
    val lineLetters: Int = SHORTEST_LINE
)

private const val SHORTEST_LINE = 8

/** What is drawn in a line of text in place of the letters that name it. Its measures are in ems. */
internal interface InlineDrawing {
    val width: Float

    /** How far over and under the [middle] of the line it reaches at most. */
    fun half(middle: Float): Float
}

/** An equation laid out for its place, [scale] times as large as the letters around it. */
@Immutable
internal class DrawnEquation(val picture: MathPicture, val scale: Float) : InlineDrawing {
    override val width: Float get() = picture.width * scale
    override fun half(middle: Float): Float =
        max(picture.ascent * scale - middle, picture.descent * scale + middle)
}

/** Equation letters are this much larger than the text's, whose small letters are taller for their size. */
private const val INLINE_SCALE = 1.08f

/** An equation in a line longer than this, in ems, may go on in the next line. */
private const val WHOLE_EMS = 9f

/** The pictures there are for a text whose letters are [em] high, in page pixels. */
@Immutable
internal data class InlinePictures(val pictures: MdPictures, val em: Float)

/** Puts the equations and pictures of a text into it. [widest] is the room there is for one, in ems. */
internal class DrawingWriter(
    private val context: Context,
    private val widest: Float,
    private val pictures: InlinePictures? = null
) {
    private val drawn = LinkedHashMap<String, InlineDrawing>()
    private val places = mutableListOf<IntRange>()

    fun styled(text: AnnotatedString) = StyledText(text, drawn, places, max(SHORTEST_LINE, widest.toInt()))

    fun append(builder: AnnotatedString.Builder, equation: MathEquation) {
        laidOut(equation, context).forEachIndexed { index, (text, picture) ->
            if (index > 0) builder.append(' ')
            if (text.isEmpty() || picture.width <= 0f) return@forEachIndexed
            // One fraction can be wider than the screen, and a line of text does not scroll.
            put(builder, text, DrawnEquation(picture, minOf(INLINE_SCALE, widest / picture.width)))
        }
    }

    /** False when [image] is not at hand. */
    fun append(builder: AnnotatedString.Builder, image: MdBlock.Image): Boolean {
        val picture = pictures?.pictures?.get(image.url) ?: return false
        put(builder, image.label, DrawnPicture(picture, picture.sizeIn(image).scaled(1 / pictures.em).within(widest)))
        return true
    }

    private fun put(builder: AnnotatedString.Builder, text: String, drawing: InlineDrawing) {
        val id = "$PREFIX${drawn.size}"
        drawn[id] = drawing
        places += builder.length until builder.length + text.length
        builder.appendInlineContent(id, text)
    }

    private companion object {
        const val PREFIX = "drawing"
    }
}

/** The pieces of [equation] with what each spells. A text names the same few letters again and again. */
private fun laidOut(equation: MathEquation, context: Context): List<Pair<String, MathPicture>> =
    laidOutEquations[equation] ?: MathPainter.of(context).let { painter ->
        equation.pieces(painter, WHOLE_EMS)
            .map { it.text to it.picture(painter, isDisplay = false) }
            .also { laidOutEquations.put(equation, it) }
    }

private const val KEPT_EQUATIONS = 400
private val laidOutEquations = LruCache<MathEquation, List<Pair<String, MathPicture>>>(KEPT_EQUATIONS)

/** An equation by itself, as a text that is nothing but it. */
internal fun displayEquation(latex: String, context: Context): StyledText {
    val equation = MathEquation.read(latex)
    val picture = equation.picture(MathPainter.of(context), isDisplay = true)
    if (equation.text.isEmpty() || picture.width <= 0f) return StyledText(AnnotatedString(latex.trim()))
    // A new line would cut the place of the drawing in two.
    val text = buildAnnotatedString { appendInlineContent(DISPLAYED, equation.text.replace('\n', ' ')) }
    return StyledText(text, mapOf(DISPLAYED to DrawnEquation(picture, 1f)), listOf(text.indices))
}

/** Reads and lays out the equations [blocks] begin with, off the main thread, so that showing them only draws. */
internal fun prepareEquations(blocks: List<MdBlock>, context: Context) {
    blocks.take(PREPARED_BLOCKS).map(MdBlock::unwrapped).forEach { block ->
        if (block is MdBlock.Equation) displayEquation(block.latex, context)
        inlineTexts(block).filter { '$' in it || '\\' in it }.flatMap(MarkdownParser::parseInline)
            .forEach { span -> span.math?.let { laidOut(it, context) } }
    }
}

private fun inlineTexts(block: MdBlock): List<String> = when (block) {
    is MdBlock.Heading -> listOf(block.text)
    is MdBlock.Paragraph -> listOf(block.text)
    is MdBlock.Bullet -> listOf(block.text)
    is MdBlock.Numbered -> listOf(block.text)
    is MdBlock.Quote -> listOf(block.text)
    is MdBlock.Table -> block.header + block.rows.take(PREPARED_BLOCKS).flatten()
    else -> emptyList()
}

/** What is on the first screens. The rest is read as the reader comes to it. */
private const val PREPARED_BLOCKS = 32

private const val DISPLAYED = "equation"

/** A text with drawings as it is handed to Compose: with room for them, and what is drawn there. */
@Immutable
internal class FittedText(val text: AnnotatedString, val style: TextStyle, val drawings: DrawingLayer? = null)

@Composable
internal fun fitted(text: StyledText, style: TextStyle, color: Color): FittedText {
    if (text.drawings.isEmpty()) return FittedText(text.text, style)
    val context = LocalContext.current
    val line = lineOf(style)
    return remember(text, style, color, line, context) {
        val layer = DrawingLayer(text.drawings, text.places, line, color, context)
        val isTall = text.drawings.values.any { 2 * it.half(line.middle) > line.height }
        if (isTall) growing(text, style, line, layer) else FittedText(text.text, style, layer)
    }
}

/**
 * The equations and pictures of one text. Compose only keeps the places of equations free: a view for each would
 * take longer than the text.
 */
@Immutable
internal class DrawingLayer(
    drawings: Map<String, InlineDrawing>,
    private val places: List<IntRange>,
    private val line: LineMetrics,
    private val color: Color,
    private val context: Context
) {
    private val drawn = drawings.values.toList()

    /**
     * A placeholder can stand around the middle of a line but not on the baseline, so an equation gets room both
     * ways from that middle and is drawn where its baseline belongs.
     */
    val content: Map<String, InlineTextContent> = drawings.mapValues { (_, drawing) ->
        InlineTextContent(
            Placeholder(drawing.width.em, (2 * drawing.half(line.middle)).em, PlaceholderVerticalAlign.TextCenter)
        ) { if (drawing is DrawnPicture) PictureImage(drawing.picture) }
    }

    /** [range] with the whole of every drawing it touches: a part of one has no place of its own. */
    fun whole(range: IntRange): IntRange {
        val touched = places.filter { it.first <= range.last && it.last >= range.first }
        if (touched.isEmpty()) return range
        return minOf(range.first, touched.first().first)..maxOf(range.last, touched.last().last)
    }

    /** Draws them where [layout] has kept their places. */
    fun DrawScope.draw(layout: TextLayoutResult) {
        val painter = MathPainter.of(context)
        drawIntoCanvas { canvas ->
            layout.placeholderRects.forEachIndexed { index, place ->
                val equation = drawn.getOrNull(index) as? DrawnEquation
                if (place != null && equation != null) {
                    painter.draw(
                        canvas.nativeCanvas,
                        equation.picture,
                        x = place.left,
                        baseline = place.center.y + line.middle * line.emPx,
                        em = line.emPx * equation.scale,
                        color = color.toArgb()
                    )
                }
            }
        }
    }
}

/** Draws the equations of [drawings] behind the text whose [layout] this is. */
internal fun Modifier.equations(drawings: DrawingLayer?, layout: State<TextLayoutResult?>): Modifier =
    if (drawings == null) {
        this
    } else {
        drawBehind { layout.value?.let { with(drawings) { draw(it) } } }
    }

/**
 * Compose gives all lines the height that suits the first, and a fraction further down would run into the next
 * line. Without a set height each line is as tall as what is in it, so some spaces, a little larger than the
 * letters, hold the ordinary lines as far apart as they are in every other text. One in every line will do,
 * and each takes time to lay out.
 */
private fun growing(
    text: StyledText,
    style: TextStyle,
    line: LineMetrics,
    layer: DrawingLayer
): FittedText {
    val larger = SpanStyle(fontSize = (line.height / line.natural).em)
    val spaced = buildAnnotatedString {
        append(text.text)
        var place = 0
        var next = 0
        val last = text.text.lastIndexOf(' ')
        text.text.forEachIndexed { index, char ->
            while (place < text.places.size && text.places[place].last < index) place++
            val isDrawn = place < text.places.size && index in text.places[place]
            val isDue = index >= next || index == last
            if (char == ' ' && isDue && !isDrawn) {
                addStyle(larger, index, index + 1)
                next = index + text.lineLetters
            }
        }
    }
    return FittedText(spaced, style.copy(lineHeight = TextUnit.Unspecified, lineHeightStyle = null), layer)
}

/** A line of text, in ems: how far its [middle] is over the baseline, its set and its letters' own height. */
internal data class LineMetrics(val middle: Float, val height: Float, val natural: Float, val emPx: Float)

@Composable
private fun lineOf(style: TextStyle): LineMetrics {
    val density = LocalDensity.current
    val fonts = LocalFontFamilyResolver.current
    val locales = LocalLocaleList.current
    return remember(style, density, fonts, locales) {
        val key = style to density
        measuredLines[key] ?: measureLine(style, density, fonts, locales).also { measuredLines.put(key, it) }
    }
}

/** A page has hundreds of texts, in a handful of styles. */
private val measuredLines = LruCache<Pair<TextStyle, Density>, LineMetrics>(MEASURED_STYLES)
private const val MEASURED_STYLES = 32

private fun measureLine(
    style: TextStyle,
    density: Density,
    fonts: FontFamily.Resolver,
    locales: LocaleList
): LineMetrics {
    val natural = style.copy(lineHeight = TextUnit.Unspecified, lineHeightStyle = null)
    val line = TextMeasurer(fonts, locales, density, LayoutDirection.Ltr, cacheSize = 0).measure("x", natural)
    return with(density) {
        val em = style.fontSize.toPx()
        val height = line.size.height / em
        val set = if (style.lineHeight.isSp) style.lineHeight.toPx() / em else height
        LineMetrics((line.firstBaseline - line.size.height / 2f) / em, max(set, height), height, em)
    }
}

/** Text with its equations, where nothing is searched for in it. */
@Composable
internal fun EquationText(text: StyledText, style: TextStyle, modifier: Modifier = Modifier) {
    val fitted = fitted(text, style, style.color)
    val layout = remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = fitted.text,
        style = fitted.style,
        inlineContent = fitted.drawings?.content.orEmpty(),
        onTextLayout = { layout.value = it },
        modifier = modifier.equations(fitted.drawings, layout)
    )
}

/** How many ems of [style] fit into [width]. */
@Composable
internal fun emsIn(width: Dp, style: TextStyle): Float =
    with(LocalDensity.current) { width.toPx() / style.fontSize.toPx() }
