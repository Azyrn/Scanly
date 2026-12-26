package com.skeler.scanely.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.skeler.scanely.settings.domain.model.HomeBackdropStyle
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random

/** Near flakes are detailed, those further off thin stars, the ones out of focus soft dots. */
internal enum class FlakeKind(val count: Int, val sizeDp: ClosedFloatingPointRange<Float>, val fallDp: Float) {
    Detailed(count = 10, sizeDp = 12f..16f, fallDp = 26f),
    Star(count = 13, sizeDp = 6f..8.5f, fallDp = 17f),
    Dot(count = 9, sizeDp = 6f..8f, fallDp = 21f)
}

/** One flake: where it starts ([x], [y], shares of the stage), how fast it falls, sways and turns. */
internal data class Flake(
    val kind: FlakeKind,
    val x: Double,
    val y: Double,
    val sizeDp: Float,
    val fallDp: Double,
    val swayDp: Double,
    val swaySeconds: Double,
    val turnSeconds: Double,
    val phase: Double
) {
    /** The flake's centre at [seconds] on a stage of [width] x [height] px, [unit] px to a dp. */
    fun at(seconds: Double, width: Float, height: Float, unit: Float): Offset {
        val size = sizeDp * unit
        // One lap is the stage plus the flake itself, so it comes in from above and leaves whole below.
        val lap = height + size
        val fallen = y * lap + fallDp * unit * seconds
        val laps = floor(fallen / lap)
        // Each lap falls down another column; the golden ratio spreads them without repeating.
        val column = (x + laps * GOLDEN).let { it - floor(it) }
        val sway = swayDp * unit * sin(TAU * seconds / swaySeconds + phase)
        return Offset((column * width + sway).toFloat(), (fallen - laps * lap - size / 2).toFloat())
    }

    fun degreesAt(seconds: Double): Float = (seconds / turnSeconds % 1 * FULL_TURN + phase * DEGREES).toFloat()
}

private const val TAU = 2 * PI
private const val GOLDEN = 0.6180339887498949
private const val FULL_TURN = 360
private const val DEGREES = 180 / PI

/** The same snowfall every time: nothing reshuffles when home is reopened. */
internal val FLAKES: List<Flake> = Random(seed = 24).run {
    FlakeKind.entries.flatMap { kind ->
        List(kind.count) { i ->
            val (small, large) = kind.sizeDp.start to kind.sizeDp.endInclusive
            Flake(
                kind = kind,
                x = nextDouble(),
                // Spread down the stage rather than left to chance, which leaves bare bands.
                y = (i + nextDouble()) / kind.count,
                sizeDp = small + (large - small) * nextFloat(),
                fallDp = kind.fallDp * nextDouble(0.8, 1.2),
                swayDp = nextDouble(5.0, 12.0),
                swaySeconds = nextDouble(5.0, 9.0),
                turnSeconds = nextDouble(14.0, 26.0) * if (nextBoolean()) 1 else -1,
                phase = nextDouble(TAU)
            )
        }
    }
}

/**
 * Snow drifting down behind the content. Each kind of flake is drawn once into a small bitmap and a frame only
 * places those, all on one canvas: thirty drifting layers would each cost the render thread their own.
 *
 * To scale, a settings [preview] would show specks, so it has fewer and larger flakes.
 */
@Composable
internal fun Snowfall(unit: Float, seconds: State<Double>, scheme: ColorScheme, preview: Boolean = false) {
    val enlarged = if (preview) PREVIEW_FLAKE_SCALE else 1f
    val flakes = if (preview) PREVIEW_FLAKES else FLAKES
    val sprites = remember(unit, enlarged) { FlakeKind.entries.associateWith { sprite(it, unit * enlarged) } }
    val dark = scheme.background.luminance() < 0.5f
    // White snow does not show on a light background, so there it takes the palette's colour.
    val tint = remember(scheme) { ColorFilter.tint(if (dark) scheme.onSurface else scheme.primary) }
    // Its own layer: a frame of snow redraws nothing else.
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        val now = seconds.value
        flakes.forEach { flake ->
            val centre = flake.at(now, size.width, size.height, unit)
            val image = sprites.getValue(flake.kind)
            val scale = flake.sizeDp / (flake.kind.sizeDp.endInclusive * enlarged)
            withTransform({
                translate(centre.x, centre.y)
                rotate(flake.degreesAt(now), Offset.Zero)
                scale(scale, scale, Offset.Zero)
            }) {
                drawImage(
                    image,
                    topLeft = Offset(-image.width / 2f, -image.height / 2f),
                    alpha = if (dark) flake.kind.darkAlpha else flake.kind.lightAlpha,
                    colorFilter = tint
                )
            }
        }
    }
}

private const val PREVIEW_FLAKE_SCALE = 2.4f
private val PREVIEW_FLAKES = FLAKES
    .filterIndexed { i, _ -> i % 2 == 0 }
    .map { it.copy(sizeDp = it.sizeDp * PREVIEW_FLAKE_SCALE) }

/** Below the text's own brightness, so a flake passing behind a title does not hide its letters. */
private val FlakeKind.darkAlpha get() = when (this) {
    FlakeKind.Detailed -> 0.62f
    FlakeKind.Star -> 0.45f
    FlakeKind.Dot -> 0.45f
}

private val FlakeKind.lightAlpha get() = when (this) {
    FlakeKind.Detailed -> 0.5f
    FlakeKind.Star -> 0.4f
    FlakeKind.Dot -> 0.3f
}

private fun sprite(kind: FlakeKind, unit: Float): ImageBitmap {
    val side = ceil(kind.sizeDp.endInclusive * unit).toInt().coerceAtLeast(1)
    val image = ImageBitmap(side, side)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(side.toFloat(), side.toFloat())) {
        when (kind) {
            FlakeKind.Detailed ->
                arms(stroke = 0.055f, Branch(along = 0.42f, length = 0.2f), Branch(along = 0.68f, length = 0.16f))
            FlakeKind.Star -> arms(stroke = 0.06f, Branch(along = 0.62f, length = 0.17f))
            FlakeKind.Dot -> drawCircle(
                Brush.radialGradient(
                    0f to Color.White,
                    DOT_CORE to Color.White.copy(alpha = 0.7f),
                    1f to Color.Transparent
                )
            )
        }
    }
    return image
}

/** How far out a dot stays bright, as a share of its radius. */
private const val DOT_CORE = 0.35f

/** A pair of branches: how far [along] the arm it forks, and its [length] as a share of the flake's size. */
private class Branch(val along: Float, val length: Float)

/** Six arms, each with the pairs of [branches]; [stroke] is a share of the flake's size. */
private fun DrawScope.arms(stroke: Float, vararg branches: Branch) {
    val width = stroke * size.minDimension
    val reach = size.minDimension / 2 - width / 2
    repeat(ARMS) { arm ->
        rotate(FULL_TURN.toFloat() / ARMS * arm) {
            drawLine(Color.White, center, center - Offset(0f, reach), width, StrokeCap.Round)
            branches.forEach { branch ->
                val fork = center - Offset(0f, reach * branch.along)
                val rise = branch.length * size.minDimension
                // 60 degrees off the arm, as in a real crystal.
                val tip = Offset(rise * SIN_60, -rise / 2)
                drawLine(Color.White, fork, fork + tip, width, StrokeCap.Round)
                drawLine(Color.White, fork, fork + tip.copy(x = -tip.x), width, StrokeCap.Round)
            }
        }
    }
}

private const val ARMS = 6
private const val SIN_60 = 0.8660254f

/**
 * The fill of a card lying over the home background [style]: [opaque], except over Snow, where it is see-through so
 * the flakes pass behind it, dimmed, and the text on top stays clear. [over] is the scheme's next step up, which
 * see-through looks about like [opaque].
 */
@Composable
@ReadOnlyComposable
internal fun cardFill(
    style: HomeBackdropStyle,
    opaque: Color = MaterialTheme.colorScheme.surfaceContainer,
    over: Color = MaterialTheme.colorScheme.surfaceContainerHigh
): Color = if (style == HomeBackdropStyle.Snow) over.copy(alpha = SNOW_CARD_ALPHA) else opaque

private const val SNOW_CARD_ALPHA = 0.65f
