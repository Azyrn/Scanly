package com.skeler.scanely.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorizedFiniteAnimationSpec
import androidx.compose.animation.core.spring
import kotlin.math.pow

val EaseOutExpo = Easing { fraction ->
    if (fraction == 1f) 1f else 1f - 2f.pow(-10f * fraction)
}

/*
 * Every navigation motion is drawn by BackCard.kt: the Claude app's back swipe, measured on the S25
 * (2026-12-11), and taps along the same path. One spring drives all of it (fitted from Claude's
 * recordings); it starts from rest, so a move eases in and settles without overshoot.
 */
internal const val NAV_DAMPING = 0.9f
internal const val NAV_STIFFNESS = 1200f

/*
 * NavHost's own transitions take no time: the host settles on the new screen within a frame or two,
 * and the screen it lets go of finishes its move as a picture (Departures, BackCard.kt). They used to
 * be 900 ms holds that kept both screens composed, but NavHost 2.10.2 mishandles a back that lands
 * while it is still mid-transition: it takes its predictive-back cancel path, which composes every
 * screen it holds from the raw entry, and after a few fast taps that included one it had already
 * destroyed (IllegalStateException: "You cannot access the NavBackStackEntry's ViewModels after the
 * NavBackStackEntry is destroyed"; two crashes in two minutes of fast taps, 2026-12-12). During a back
 * gesture the host still seeks between both screens, so both stay composed while the finger is down.
 */
fun navEnter(): EnterTransition = EnterTransition.None

fun navExit(): ExitTransition = ExitTransition.None

/*
 * After a back swipe lifts, both screens finish on a spring stiffer the faster the finger flicked: a
 * quick flick lands quickly (user, 2026-12-16), a slow drag keeps the tap's pace. Speeds are widths a
 * second toward the far edge; at FLICK_FULL and above the move takes half as long (stiffness x4). Only
 * stiffer, never springier: the screens settle without overshoot either way.
 */
private const val FLICK_FROM = 0.5f
private const val FLICK_FULL = 3.5f
private const val FLICK_MAX = 2f

/** The spring a back swipe finishes on, for a finger lifting at [speed]. */
internal fun flickSpring(speed: Float): FiniteAnimationSpec<Float> {
    val f = 1f + (FLICK_MAX - 1f) * ((speed - FLICK_FROM) / (FLICK_FULL - FLICK_FROM)).coerceIn(0f, 1f)
    return stallTolerant(spring(NAV_DAMPING, NAV_STIFFNESS * f * f, visibilityThreshold = 0.0005f))
}

/** Share of its move over which a screen a back swipe popped fades out (BackCard.kt). */
private const val THROWN_FADE_TO = 0.4f

/** Opacity of a screen a back swipe popped, [t] of its way out, handed over at opacity [from]. */
internal fun thrownAlpha(from: Float, t: Float): Float =
    from * (1f - FastOutSlowInEasing.transform((t / THROWN_FADE_TO).coerceIn(0f, 1f)))

/*
 * NavHost starts the transition clock on the frame that first composes and measures the incoming
 * screen, 30-60 ms on this app's screens (Settings: a 40 ms frame, 30 ms of it measuring the
 * list). The frame after it lands that far into the motion, so it visibly starts part of the way
 * through: measured over 12 taps at 0.7x animator scale, 8 showed their first frame already
 * 86-96 % of the way there, because this ease-out curve front-loads its motion.
 *
 * This spec holds every step of the clock to at most one 60 Hz frame while the motion is in its
 * first stretch, so a stall there delays the curve instead of skipping it. Later dropped frames
 * advance the clock as usual. The declared duration covers the largest total delay so the
 * transition does not end, and snap, before the delayed curve does.
 */
private const val MAX_STEP_MS = 17L
private const val HOLD_WINDOW_MS = 120L

// Play time runs at 1/animator-scale of wall time, so at 0.7x a 141 ms first frame (Results, debug
// build, 2026-12-06) is a 202 ms step: a 150 ms cap would still show the push 76 % done.
private const val MAX_DELAY_MS = 250L

/** [spec], with its first stretch held back through a stall instead of skipped; see above. */
fun <T> stallTolerant(spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> = StallTolerant(spec)

private class StallTolerant<T>(private val inner: FiniteAnimationSpec<T>) : FiniteAnimationSpec<T> {
    override fun <V : AnimationVector> vectorize(
        converter: TwoWayConverter<T, V>
    ): VectorizedFiniteAnimationSpec<V> = VectorizedStallTolerant(inner.vectorize(converter))

    override fun equals(other: Any?): Boolean = other is StallTolerant<*> && other.inner == inner

    override fun hashCode(): Int = inner.hashCode()
}

private class VectorizedStallTolerant<V : AnimationVector>(
    private val inner: VectorizedFiniteAnimationSpec<V>
) : VectorizedFiniteAnimationSpec<V> {
    private var lastPlayTimeNanos = 0L
    private var delayNanos = 0L

    private fun delayed(playTimeNanos: Long): Long {
        if (playTimeNanos < lastPlayTimeNanos) {
            // A restart or a seek backwards: nothing held so far applies to it.
            lastPlayTimeNanos = 0L
            delayNanos = 0L
        }
        val step = playTimeNanos - lastPlayTimeNanos
        // The window is judged by where the clock stood before this step: judged after it, a first
        // frame longer than the window itself was never held, and the motion appeared finished.
        if (step > MAX_STEP_NANOS && lastPlayTimeNanos - delayNanos < HOLD_WINDOW_NANOS) {
            delayNanos = (delayNanos + step - MAX_STEP_NANOS).coerceAtMost(MAX_DELAY_NANOS)
        }
        lastPlayTimeNanos = playTimeNanos
        return (playTimeNanos - delayNanos).coerceAtLeast(0L)
    }

    override fun getValueFromNanos(
        playTimeNanos: Long,
        initialValue: V,
        targetValue: V,
        initialVelocity: V
    ): V = inner.getValueFromNanos(delayed(playTimeNanos), initialValue, targetValue, initialVelocity)

    override fun getVelocityFromNanos(
        playTimeNanos: Long,
        initialValue: V,
        targetValue: V,
        initialVelocity: V
    ): V = inner.getVelocityFromNanos(
        delayed(playTimeNanos),
        initialValue,
        targetValue,
        initialVelocity
    )

    override fun getDurationNanos(initialValue: V, targetValue: V, initialVelocity: V): Long =
        inner.getDurationNanos(initialValue, targetValue, initialVelocity) + MAX_DELAY_NANOS

    private companion object {
        const val NANOS_PER_MS = 1_000_000L
        const val MAX_STEP_NANOS = MAX_STEP_MS * NANOS_PER_MS
        const val HOLD_WINDOW_NANOS = HOLD_WINDOW_MS * NANOS_PER_MS
        const val MAX_DELAY_NANOS = MAX_DELAY_MS * NANOS_PER_MS
    }
}
