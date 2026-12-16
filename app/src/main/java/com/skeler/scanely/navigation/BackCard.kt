package com.skeler.scanely.navigation

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/*
 * The Claude app's back swipe, measured frame by frame on the S25 (2026-12-11) from scripted,
 * constant-speed swipes, and the app's taps built from the same poses so that every navigation
 * travels one path: a screen leaves to the right (Aside) and comes back from there, and the screen
 * beneath waits as a rounded card left of centre. Claude's card is see-through (a third opaque at
 * first); here it is opaque, at the user's request (2026-12-12): over the window colour a see-through
 * screen read as a dark, washed-out flash. Figures are shares of the screen width W;
 * d is how far the finger has travelled from the edge it started at, over W.
 *
 * Back swipe:
 * - Peek, before the threshold: the screen being left follows the finger at about half its speed,
 *   shrinks a hair. Nothing is drawn under it but the window colour (Claude also darkens it; on a
 *   light theme that read as a grey flash, so it does not here).
 * - Past ENTER_AT it steps aside on the navigation spring while the screen beneath arrives as the
 *   card. Back under LEAVE_AT the two trade places again.
 * - With the finger still down the card drifts toward centre and shrinks slightly. Lifting it past
 *   the threshold grows the card to full screen.
 * Taps: opening a screen is that swipe played backwards (the new screen comes in from Aside while the
 * old one shrinks into the card); the back arrow plays it forwards.
 */
private const val ENTER_AT = 0.074f
private const val LEAVE_AT = 0.06f

private const val PEEK_FOLLOW = 0.57f
private const val PEEK_START = 0.026f
private const val PEEK_SHRINK = 0.108f

private const val CARD_SHIFT = -0.105f
private const val CARD_SHIFT_FOLLOW = 0.095f
private const val CARD_SCALE = 0.933f
private const val CARD_SCALE_FOLLOW = -0.032f

/** How far the screen beneath has come out from behind the one leaving when it is fully opaque. */
private const val BENEATH_OPAQUE_AT = 0.02f

/**
 * When along its move a screen fades. One arriving is opaque after the first quarter and slides in
 * solid; one leaving is the same played backwards: it slides off solid and fades only near the end.
 * Faded across the whole move, the screen leaving lay over the one beneath as a ghost (text over
 * text); faded at the start, it vanished in a frame or two and a back read as a cut (user, 2026-12-12).
 */
private const val FADE_IN_SPAN = 0.25f
private const val FADE_OUT_FROM = 0.65f
private const val FADE_OUT_TO = 0.95f

/** Opacity of a screen arriving (or [leaving]), [t] of the way along its move. */
private fun fade(t: Float, leaving: Boolean = false) = if (leaving) {
    ((FADE_OUT_TO - t) / (FADE_OUT_TO - FADE_OUT_FROM)).coerceIn(0f, 1f)
} else {
    (t / FADE_IN_SPAN).coerceIn(0f, 1f)
}

/** A tap's or release's progress past which a screen counts as arrived and draws untouched. */
private const val SETTLED = 0.995f

/**
 * An opacity under which a screen leaving counts as gone and stops taking touches. Its spring's padded
 * span (NavTransitions.kt) runs a quarter second past the point where it looks gone, and the screen
 * a pop leaves sits above the one it uncovers: until the very end it swallowed every tap meant for that
 * screen, which looked like a freeze after each back.
 */
private const val GONE_ALPHA = 0.02f

/** The card's corners before it is scaled; on screen they measured 95 px (36 dp) at 0.92. */
private val CARD_CORNER = 40.dp

/** Where a screen sits: its shift (in widths), scale and opacity. */
internal data class Pose(val shift: Float, val scale: Float, val alpha: Float)

private val Identity = Pose(0f, 1f, 1f)
private val Aside = Pose(0.5f, 0.92f, 0f)
private val CardStart = Pose(-0.13f, 0.95f, 0f)

private fun card(d: Float) = Pose(CARD_SHIFT + CARD_SHIFT_FOLLOW * d, CARD_SCALE + CARD_SCALE_FOLLOW * d, 1f)

private fun peek(d: Float): Pose {
    val past = (d - PEEK_START).coerceAtLeast(0f)
    return Pose(PEEK_FOLLOW * past, 1f - PEEK_SHRINK * past, 1f)
}

private fun lerp(a: Pose, b: Pose, t: Float) =
    Pose(lerp(a.shift, b.shift, t), lerp(a.scale, b.scale, t), lerp(a.alpha, b.alpha, t))

/** What a screen is doing. */
private enum class Motion { Still, SwipeLeaving, SwipeBeneath, PushNew, PushOld, PopOld, PopRevealed }

/** The screen's part in the host's transition, read from its enter/exit states. */
private enum class HostRole { None, Leaving, Arriving }

// A screen also arrives from PostExit: a back tapped before a push settles lets the push finish, and
// the pop then brings the screen it covered back from there, still composed.
private fun hostRole(current: EnterExitState, target: EnterExitState): HostRole = when {
    target == EnterExitState.PostExit -> HostRole.Leaving
    target == EnterExitState.Visible && current != EnterExitState.Visible -> HostRole.Arriving
    else -> HostRole.None
}

/**
 * A back swipe moves the top of the stack and the screen just below it, nothing else: the host keeps
 * a screen that has already left composed until its transition ends, and a second swipe begun by then
 * must not take that one up again.
 */
// The screen beneath goes by the stack alone: a swipe begun while the last one unwinds finds it
// already Visible.
private fun swipeRole(step: Step): HostRole = when {
    step.role == HostRole.Leaving && step.top -> HostRole.Leaving
    step.target == EnterExitState.Visible && !step.top && step.inStack -> HostRole.Arriving
    else -> HostRole.None
}

/**
 * Lets a tap's two screens start together. The screen arriving can take several slow frames to
 * compose; the one leaving waits for its first frame, or its card would shrink, or step aside, over
 * an empty window first.
 */
internal class TapSync {
    /** When a screen arriving last drew its first frame, System.nanoTime(). */
    var lastArrival by mutableLongStateOf(0L)
        private set

    fun arrived() {
        lastArrival = System.nanoTime()
    }
}

/** How long the screen leaving waits for the one arriving before it moves anyway. */
private const val SYNC_WAIT_MS = 300L

// An arrival this recent counts: on a back the screen returning is already composed and can draw
// before the one leaving starts to wait; waiting for a later one held every back 300 ms.
private const val SYNC_RECENT_NANOS = 34_000_000L

private val NoGesture = MutableStateFlow<NavigationEventTransitionState>(NavigationEventTransitionState.Idle)

// Held through a stall like the old tap transitions: the frame that starts a push composes the whole
// new screen, and the frame the finger lifts on pops the back stack; a spring timed from before such
// a frame would open most of the way done.
private val navSpring = stallTolerant(spring<Float>(NAV_DAMPING, NAV_STIFFNESS, visibilityThreshold = 0.0005f))

/**
 * Draws [content] through every navigation: the Claude back swipe, and taps along the same path.
 * The host's own transitions take no time (see NavTransitions.kt); this reads the live back gesture
 * and the host's enter/exit states and moves the screen itself while it is composed, and hands its
 * picture to [departures] to finish the move once the host has let it go. [popping] tells a tap's
 * back arrow from a push; [key] is the screen's back stack entry id.
 */
@Composable
internal fun AnimatedContentScope.BackCard(
    popping: () -> Boolean,
    sync: TapSync,
    top: State<Boolean>,
    inStack: State<Boolean>,
    key: String,
    departures: Departures,
    content: @Composable () -> Unit
) {
    val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
    val gestures = remember(dispatcher) { dispatcher?.transitionState ?: NoGesture }
    // As snapshot state: snapshotFlow below only sees changes to state it read.
    val gesture = gestures.collectAsState()
    // A screen composed to arrive starts on its path from its first frame; left until the effect below
    // ran, it would flash in place for the frames a heavy screen takes to compose.
    val motion = remember {
        NavMotion(
            when {
                transition.currentState != EnterExitState.PreEnter -> Motion.Still
                gesture.value is NavigationEventTransitionState.InProgress -> Motion.SwipeBeneath
                popping() -> Motion.PopRevealed
                else -> Motion.PushNew
            },
            // Returning while its picture still shrinks into the card: it carries on from there.
            departures.coveredProgress(key)?.let { 1f - it } ?: 0f
        )
    }

    // Every frame of the screen is recorded here, untransformed: a picture of it can be taken before
    // a navigation lets the host drop it.
    val picture = rememberGraphicsLayer()
    DisposableEffect(key) {
        departures.register(key, picture) { motion.pose().first }
        onDispose {
            departures.unregister(key, picture)
            val (pose, _) = motion.pose()
            departures.handOff(
                key,
                pose,
                swipe = motion.swiping,
                covered = inStack.value && !top.value,
                stack = inStack.value
            )
        }
    }
    // Drawn live now: any picture of this screen still in flight goes.
    LaunchedEffect(Unit) {
        withFrameNanos { }
        departures.arrived(key)
    }
    // A back gesture pops (or cancels) without asking the app first: both screens' pictures are taken
    // as it begins.
    LaunchedEffect(motion) {
        snapshotFlow { motion.motion.isSwipe }.filter { it }.collect {
            withFrameNanos { }
            departures.capture(key)
        }
    }

    LaunchedEffect(motion) { motion.startArrival(sync, this) }

    LaunchedEffect(gesture) {
        snapshotFlow {
            val event = (gesture.value as? NavigationEventTransitionState.InProgress)?.latestEvent
            val role = hostRole(transition.currentState, transition.targetState)
            Step(event, role, transition.currentState, transition.targetState, top.value, inStack.value, motion.width)
        }.collect { step -> motion.follow(step, popping(), sync, this) }
    }

    // The screen has arrived once nothing moves it.
    val arrived = remember(motion) {
        derivedStateOf { motion.motion == Motion.Still && transition.targetState == EnterExitState.Visible }
    }
    val shape = remember { RoundedCornerShape(CARD_CORNER) }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    motion.width = size.width
                    val (pose, rounded) = motion.pose()
                    alpha = pose.alpha
                    // A layer's transform moves where the screen takes touches as well as where it is
                    // drawn; see drawWithCache below for the screen arriving.
                    if (motion.motion.inPlace) return@graphicsLayer
                    if (motion.motion.leaves && pose.alpha <= GONE_ALPHA) {
                        // Gone from view but composed until the host drops it: off the screen, or it
                        // would still catch the taps meant for the screen it uncovered.
                        translationX = size.width * 2
                        return@graphicsLayer
                    }
                    translationX = pose.shift * size.width
                    scaleX = pose.scale
                    scaleY = pose.scale
                    clip = rounded
                    this.shape = shape
                }
                .pointerInput(motion) {
                    // A screen on its way out takes no touches: a fast second tap meant for the
                    // screen arriving would otherwise land on it (Home's cards open pickers).
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (motion.motion.leaves) event.changes.forEach { it.consume() }
                        }
                    }
                }
                .drawWithCache {
                    val card = Path().apply {
                        addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache))
                    }
                    onDrawWithContent {
                        val screen = this
                        picture.record { screen.drawContent() }
                        if (motion.motion.inPlace) {
                            // The screen arriving is only drawn on its path: its touches stay where it
                            // comes to rest, so a back arrow tapped as the screen returns is hit, not
                            // missed while the card still holds it a tenth of the width to the left.
                            val (pose, rounded) = motion.pose()
                            withTransform({
                                translate(left = pose.shift * size.width)
                                scale(pose.scale, pose.scale, center)
                            }) {
                                if (rounded) clipPath(card) { drawLayer(picture) } else drawLayer(picture)
                            }
                        } else {
                            drawLayer(picture)
                        }
                    }
                }
        ) { CompositionLocalProvider(LocalScreenArrived provides arrived) { content() } }
    }
}

private data class Step(
    val event: NavigationEvent?,
    val role: HostRole,
    val current: EnterExitState,
    val target: EnterExitState,
    val top: Boolean,
    val inStack: Boolean,
    val width: Float
)

private class NavMotion(initial: Motion, private var startFrom: Float) {
    /** What is drawn. It follows [intent] once the values for the new motion are reset, never before. */
    var motion by mutableStateOf(initial)
        private set

    /** What the screen is doing now, for the decisions below; [motion] catches up a frame later. */
    private var intent = initial
    var width by mutableStateOf(0f)

    /** Finger travel, how far the screen has stepped aside, and the card's growth on release. */
    private val travel = Animatable(0f)
    private val aside = Animatable(0f)
    private val release = Animatable(0f)

    /** A tap's progress along its path. */
    private val tap = Animatable(0f)

    private var fingerDown = false
    private var tapStarted = false
    private var tapJob: Job? = null

    /** Switches to [next] once [reset] has put its values where [next] starts. */
    private fun show(next: Motion, scope: CoroutineScope, reset: suspend () -> Unit) {
        intent = next
        scope.launch {
            reset()
            motion = next
        }
    }

    private fun settle(from: Motion) {
        if (intent != from) return
        intent = Motion.Still
        motion = Motion.Still
    }
    private var past = false

    /** After the finger lifts: whether the host went on with the pop, once known. */
    private var committed: Boolean? = null

    fun follow(step: Step, popping: Boolean, sync: TapSync, scope: CoroutineScope) {
        val event = step.event
        if (event != null) {
            // Every new gesture starts from the host's present transition: a swipe begun while the
            // last one is still settling must not keep that one's part.
            if (!fingerDown || !intent.isSwipe) {
                if (!startSwipe(step, scope)) return
            }
            fingerDown = true
            move(fingerTravel(event, step.width), scope)
            return
        }
        fingerDown = false
        when {
            // The host shows this screen and nothing else: whatever it was doing has been undone (a
            // back tapped before a push settled turns the transition round before the screen ever
            // left), so it goes back to rest rather than stay a card.
            step.current == EnterExitState.Visible && step.target == EnterExitState.Visible -> rest(step, sync, scope)
            intent.isSwipe -> lift(step, scope)
            !followStack(step, sync, scope) -> followTap(step, popping, sync, scope)
        }
    }

    /**
     * The stack leads, not the host: the host reports a change to the stack a frame or more after it
     * happened (with the old 900 ms holds, ~300 ms), and a screen still on top in its eyes took the
     * next back tap. True if this started a path.
     */
    private fun followStack(step: Step, sync: TapSync, scope: CoroutineScope): Boolean {
        when {
            !step.inStack && (intent == Motion.Still || intent == Motion.PushNew) ->
                startTap(Motion.PopOld, if (intent == Motion.PushNew) 1f - tap.value else 0f, sync, scope)
            step.top && intent == Motion.PushOld -> startTap(Motion.PopRevealed, 1f - tap.value, sync, scope)
            else -> return false
        }
        return true
    }

    private fun rest(step: Step, sync: TapSync, scope: CoroutineScope) {
        val back = intent.wayBack()
        // Popped for good: the host reports a screen it is about to cut away as shown, which is no undo.
        if (back == Motion.PushNew && !step.inStack) return
        if (back != null) {
            startTap(back, 1f - tap.value, sync, scope)
            return
        }
        // A swipe's card finishes only once the pop has happened: one revealed by a second swipe is
        // Visible all along. Arriving taps settle by themselves; a still screen has nothing to undo.
        if (intent == Motion.SwipeBeneath && step.top && committed != true) {
            committed = true
            goOn(beneath = true, scope)
        } else if (intent == Motion.SwipeLeaving && committed != false) {
            committed = false
            turnBack(scope)
        }
    }

    private fun startSwipe(step: Step, scope: CoroutineScope): Boolean {
        val next = when (swipeRole(step)) {
            // A sheet or an editor handling the swipe itself leaves the screen alone.
            HostRole.None -> return false
            HostRole.Leaving -> Motion.SwipeLeaving
            HostRole.Arriving -> Motion.SwipeBeneath
        }
        if (step.width <= 0f) return false
        // A tap's job still running would draw its path over the swipe's once it resumed.
        tapJob?.cancel()
        past = false
        committed = null
        show(next, scope) {
            travel.snapTo(0f)
            aside.snapTo(0f)
            release.snapTo(0f)
        }
        return true
    }

    private fun move(d: Float, scope: CoroutineScope) {
        scope.launch { travel.snapTo(d) }
        val nowPast = if (past) d >= LEAVE_AT else d >= ENTER_AT
        if (nowPast == past) return
        past = nowPast
        scope.launch { aside.animateTo(if (nowPast) 1f else 0f, navSpring) }
    }

    /**
     * The finger is up. Until the host acts the screen holds still: a pop makes the screen beneath
     * the top of the stack, a cancel turns the host's transition round. Only then does each go on.
     */
    private fun lift(step: Step, scope: CoroutineScope) {
        val beneath = intent == Motion.SwipeBeneath
        val goesOn = hostDecision(step, beneath) ?: return
        if (goesOn == committed) return
        committed = goesOn
        if (goesOn) goOn(beneath, scope) else turnBack(scope)
    }

    private fun goOn(beneath: Boolean, scope: CoroutineScope) {
        scope.launch { aside.animateTo(1f, navSpring) }
        if (!beneath) return
        scope.launch {
            release.animateTo(1f, navSpring) { if (value >= SETTLED) settle(Motion.SwipeBeneath) }
            settle(Motion.SwipeBeneath)
        }
    }

    private fun turnBack(scope: CoroutineScope) {
        scope.launch { aside.animateTo(0f, navSpring) }
        scope.launch {
            travel.animateTo(0f, navSpring)
            settle(Motion.SwipeLeaving)
        }
    }

    /** A tap's transition: which path this screen takes, and turning round if the tap is undone mid-way. */
    private fun followTap(step: Step, popping: Boolean, sync: TapSync, scope: CoroutineScope) {
        val wanted = tapPath(step, popping) ?: return
        if (wanted == intent && tapStarted) return
        // Arrived already: the host can still report it as entering after it looks settled, and any
        // change to the stack then (a fast next tap) would replay the arrival from its first,
        // invisible pose; the screen beneath flashed through.
        if (wanted.arrives && intent == Motion.Still && tapStarted) return
        // Each path is another one reversed, so a screen turned round mid-way carries on from where it is.
        startTap(wanted, if (intent.reverses(wanted)) 1f - tap.value else startFrom, sync, scope)
    }

    /**
     * Sets a screen composed to arrive on its path. The host's transitions take no time, so by the
     * time it reports the screen at all it may already call it shown.
     */
    fun startArrival(sync: TapSync, scope: CoroutineScope) {
        if (intent.arrives && !tapStarted) startTap(intent, startFrom, sync, scope)
    }

    /** Whether a back gesture is moving this screen. */
    val swiping: Boolean get() = intent.isSwipe

    private fun startTap(wanted: Motion, from: Float, sync: TapSync, scope: CoroutineScope) {
        tapStarted = true
        startFrom = 0f
        val since = System.nanoTime() - SYNC_RECENT_NANOS
        intent = wanted
        // One job per tap path, the last one cancelled first: as two coroutines (reset, then animate)
        // a screen turned round mid-push kept drawing the push to its end, still on top.
        tapJob?.cancel()
        tapJob = scope.launch {
            tap.snapTo(from)
            motion = wanted
            if (wanted.arrives) {
                // Drawn once in its first pose: now both can go.
                withFrameNanos { }
                sync.arrived()
            } else if (from == 0f) {
                withTimeoutOrNull(SYNC_WAIT_MS) { snapshotFlow { sync.lastArrival }.first { it >= since } }
            }
            tap.animateTo(1f, navSpring) {
                // The spring is drawn done at SETTLED, but its padded span (NavTransitions.kt) runs a
                // quarter second on; the screen has arrived when it looks arrived.
                if (wanted.arrives && value >= SETTLED) settle(wanted)
            }
            if (wanted.arrives) settle(wanted)
        }
    }

    /** The pose to draw, and whether it is a rounded card. */
    fun pose(): Pair<Pose, Boolean> {
        val d = travel.value
        val p = tap.value
        return when (motion) {
            Motion.Still -> Identity to false
            Motion.SwipeLeaving ->
                lerp(peek(d), Aside, aside.value).copy(alpha = fade(aside.value, leaving = true)) to true
            Motion.SwipeBeneath -> {
                // Nothing beneath during the peek; past the threshold the screen comes out opaque
                // almost at once, rather than fading up through the step aside.
                val card = lerp(CardStart, card(d), aside.value)
                    .copy(alpha = (aside.value / BENEATH_OPAQUE_AT).coerceIn(0f, 1f))
                arriving(lerp(card, Identity, release.value), release.value)
            }
            Motion.PushNew -> lerp(Aside, Identity, p).copy(alpha = fade(p)) to (p < SETTLED)
            Motion.PushOld -> lerp(Identity, card(0f), p) to true
            Motion.PopOld -> lerp(Identity, Aside, p).copy(alpha = fade(p, leaving = true)) to true
            Motion.PopRevealed -> arriving(lerp(card(0f), Identity, p), p)
        }
    }
}

/** True once the host has popped, false once it has cancelled, null while it has not yet acted. */
private fun hostDecision(step: Step, beneath: Boolean): Boolean? = when {
    beneath && step.top -> true
    beneath && step.target == EnterExitState.PostExit -> false
    beneath -> null
    !step.top -> true
    step.target == EnterExitState.Visible -> false
    else -> null
}

// The host lags the stack (see follow): a role it still reports from a transition the stack has
// already moved past is ignored. The top of the stack is never being covered, and a screen gone
// from it never arrives.
private fun tapPath(step: Step, popping: Boolean): Motion? = when (step.role) {
    HostRole.None -> null
    HostRole.Leaving -> leavingPath(step)
    HostRole.Arriving -> if (step.inStack) arrivingPath(popping) else null
}

// Still on the stack: pushed over. Gone from it: popped, and it stays on that path.
private fun leavingPath(step: Step): Motion? = when {
    step.top -> null
    step.inStack -> Motion.PushOld
    else -> Motion.PopOld
}

private fun arrivingPath(popping: Boolean) = if (popping) Motion.PopRevealed else Motion.PushNew

private val Motion.arrives get() = this == Motion.PushNew || this == Motion.PopRevealed

/** Drawn on its path but touched where it will rest: every screen on its way in. */
private val Motion.inPlace get() = arrives || this == Motion.SwipeBeneath

private val Motion.leaves get() = this == Motion.PushOld || this == Motion.PopOld || this == Motion.SwipeLeaving

private fun Motion.reverses(other: Motion) =
    (this == Motion.PushOld && other == Motion.PopRevealed) ||
        (this == Motion.PopRevealed && other == Motion.PushOld) ||
        (this == Motion.PushNew && other == Motion.PopOld) ||
        (this == Motion.PopOld && other == Motion.PushNew)

private fun fingerTravel(event: NavigationEvent, width: Float): Float = when (event.swipeEdge) {
    NavigationEvent.EDGE_LEFT -> event.touchX / width
    NavigationEvent.EDGE_RIGHT -> (width - event.touchX) / width
    // No finger (a key or a button driving the gesture): the progress is all there is.
    else -> event.progress
}.coerceIn(0f, 1f)

// The card loses its rounded corners once it has arrived.
private fun arriving(pose: Pose, done: Float) =
    if (done >= SETTLED) Identity to false else pose to true

private val Motion.isSwipe get() = this == Motion.SwipeLeaving || this == Motion.SwipeBeneath

/** The path that undoes a leaving tap: pushed over comes back as revealed, popped comes back as new. */
private fun Motion.wayBack(): Motion? = when (this) {
    Motion.PushOld -> Motion.PopRevealed
    Motion.PopOld -> Motion.PushNew
    else -> null
}

/**
 * Screens the host has already let go of, still finishing their move as pictures: the screen a push
 * covers shrinking into the card beneath the new one, the screen a back leaves stepping aside above
 * the one it uncovers. The host's transitions take no time, so it is never caught mid-transition by
 * the next tap (NavHost 2.10.2 then composed screens it had already destroyed and crashed); what the
 * host once held on screen for most of a second is drawn here instead, and takes no touches.
 */
internal class Departures(private val sync: TapSync) {
    /** Where flights run: the host's scope, outliving the screens that hand pictures over. */
    var scope: CoroutineScope? = null

    private val layers = HashMap<String, GraphicsLayer>()
    private val poses = HashMap<String, () -> Pose>()
    private val pictures = HashMap<String, ImageBitmap>()
    private var navStart = 0L

    var under by mutableStateOf<Flight?>(null)
        private set
    var over by mutableStateOf<Flight?>(null)
        private set

    fun register(key: String, layer: GraphicsLayer, pose: () -> Pose) {
        layers[key] = layer
        poses[key] = pose
    }

    fun unregister(key: String, layer: GraphicsLayer) {
        if (layers[key] !== layer) return
        layers.remove(key)
        poses.remove(key)
    }

    /**
     * A tap has just moved the stack away from the screen [key] ([popped] off it, or covered). Its
     * picture takes over now, in the same frame, drawn where the screen is: left until the host drops
     * the screen, it came a frame late and the screen beneath showed through alone for that frame.
     */
    fun departed(key: String, popped: Boolean) {
        val from = poses[key]?.invoke() ?: Identity
        fly(key, from, swipe = false, covered = !popped, stack = !popped)
    }

    /** A tap is about to navigate from the screen [key]: the moment its counterpart's arrival is timed from. */
    fun navigating() {
        navStart = System.nanoTime()
    }

    /** Takes a picture of the screen [key] as last drawn, for [handOff]. */
    suspend fun capture(key: String) {
        val layer = layers[key] ?: return
        if (layer.size == IntSize.Zero) return
        runCatching { layer.toImageBitmap() }.onSuccess { pictures[key] = it }
    }

    /** How far the picture of [key] has shrunk into the card, while it still does. */
    fun coveredProgress(key: String): Float? = under?.takeIf { it.key == key }?.t?.value

    /** The screen [key] draws live again. */
    fun arrived(key: String) {
        if (under?.key == key) under = null
        if (over?.key == key) over = null
        pictures.remove(key)
    }

    /**
     * The host has let the screen [key] go, drawn last at [from]: covered by a push, popped, or the
     * screen beneath a cancelled back gesture. Its picture finishes the move.
     */
    fun handOff(key: String, from: Pose, swipe: Boolean, covered: Boolean, stack: Boolean) {
        // A tap's picture is already in flight (departed).
        if (under?.key == key || over?.key == key) return
        fly(key, from, swipe, covered, stack)
    }

    private fun fly(key: String, from: Pose, swipe: Boolean, covered: Boolean, stack: Boolean) {
        val image = pictures.remove(key) ?: return
        val to = destination(swipe, covered, stack) ?: return
        val flight = Flight(key, image, from, to)
        if (covered) under = flight else over = flight
        // A tap's picture waits, like the live screen did, for the screen arriving to draw first.
        launch(flight, since = if (swipe) null else navStart)
    }

    private fun launch(flight: Flight, since: Long?) {
        val scope = scope ?: return
        scope.launch {
            if (since != null) {
                withTimeoutOrNull(SYNC_WAIT_MS) { snapshotFlow { sync.lastArrival }.first { it >= since } }
            }
            flight.t.animateTo(1f, navSpring) { if (value >= SETTLED) land(flight) }
            land(flight)
        }
    }

    /** Where a screen let go of ends up: back under as the card, or off to the side. */
    private fun destination(swipe: Boolean, covered: Boolean, stack: Boolean): Pose? = when {
        covered && swipe -> CardStart
        covered -> card(0f)
        !stack -> Aside
        else -> null
    }

    private fun land(flight: Flight) {
        if (under === flight) under = null
        if (over === flight) over = null
    }

    class Flight internal constructor(val key: String, val image: ImageBitmap, val from: Pose, val to: Pose) {
        val t = Animatable(0f)
    }
}

/** Draws the [Departures] picture in flight under (or [over]) the host. */
@Composable
internal fun DepartureLayer(departures: Departures, over: Boolean, modifier: Modifier = Modifier) {
    val shape = remember { RoundedCornerShape(CARD_CORNER) }
    Canvas(modifier.fillMaxSize()) {
        // Read while drawing, not composing: a flight handed over as the host drops a screen is drawn
        // in that same frame rather than the next.
        val flight = (if (over) departures.over else departures.under) ?: return@Canvas
        val t = flight.t.value
        val pose = lerp(flight.from, flight.to, t).let {
            // Off to the side, it fades near the end like a live screen leaving.
            if (flight.to === Aside) it.copy(alpha = flight.from.alpha * fade(t, leaving = true)) else it
        }
        if (pose.alpha <= 0f) return@Canvas
        val outline = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@Canvas)) }
        withTransform({
            translate(left = pose.shift * size.width)
            scale(pose.scale, pose.scale, center)
        }) {
            clipPath(outline) {
                drawImage(
                    flight.image,
                    dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                    alpha = pose.alpha.coerceAtMost(1f)
                )
            }
        }
    }
}
