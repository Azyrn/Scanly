package com.skeler.scanely.navigation

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleDestroyedException
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.withResumed
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlin.reflect.KClass

/**
 * The only way a screen may move the back stack.
 *
 * Each instance is bound to the entry of the screen that reads it, and every call is dropped
 * unless that entry is still the top of the stack. That single rule is what makes navigation
 * single-shot: the second of a double tap, a tap that lands after a transition has already
 * started, and a tap delivered to a screen that has been popped all find that the stack has moved
 * on, and do nothing. Screens therefore need no re-entrancy flags of their own.
 *
 * The check is deliberately "is top", not "is RESUMED". Activity results — every picker in this
 * app — are dispatched before the host reaches RESUMED, so a lifecycle-based guard would swallow
 * exactly the navigations that carry the user's chosen file into the app.
 */
class Navigator internal constructor(
    private val controller: NavController,
    private val entry: NavBackStackEntry,
    private val departures: Departures,
    private val scope: CoroutineScope,
    private val visit: OutsideVisit? = null
) {
    internal val screenLifecycle: Lifecycle get() = entry.lifecycle

    /** False once this screen has been popped, including while its exit transition still runs. */
    internal val isOnBackStack: Boolean
        get() = controller.screenStack().value.any { it.id == entry.id }

    private val isTop: Boolean
        get() = controller.currentBackStackEntry?.id == entry.id

    /** A navigation from this screen has been asked for and not yet made: a second one is dropped. */
    private var moving = false

    /**
     * Makes [move] once this screen has a picture to leave as, and once the host has settled on it.
     * The host settles within a frame or two of the previous navigation (NavTransitions.kt); a tap
     * inside that window waits for it instead of catching the host mid-transition, which crashed it.
     */
    private fun leave(move: () -> Unit) {
        if (!isTop || moving) return
        moving = true
        departures.navigating()
        scope.launch {
            try {
                screenLifecycle.withResumed {
                    if (!isTop) return@withResumed
                    departures.capture(entry.id)
                    move()
                    if (!isTop) departures.departed(entry.id, popped = !isOnBackStack)
                }
            } finally {
                moving = false
            }
        }
    }

    fun go(destination: Destination) {
        leave { controller.navigate(destination) }
    }

    fun back() {
        if (isTop && !moving && visit?.end(entry.id, controller) == true) return
        leave { controller.popBackStack() }
    }

    /** Opens [destination] in place of the newest [replacing] and everything above it: a finished flow. */
    fun goInPlaceOf(destination: Destination, replacing: KClass<out Destination>) {
        leave { controller.navigate(destination) { popUpTo(replacing) { inclusive = true } } }
    }

    /** Goes back past the newest [destination], to the screen that opened it. */
    fun backPast(destination: KClass<out Destination>) {
        leave { controller.popBackStack(destination, inclusive = true) }
    }

    /** Goes back and hands [value] to the screen underneath, which reads it with [result]. */
    fun backWithResult(key: String, value: String) {
        leave {
            controller.previousBackStackEntry?.savedStateHandle?.set(key, value)
            controller.popBackStack()
        }
    }

    /** A value a screen above this one left on the way back; null once [clearResult] took it. */
    fun <T> result(key: String): StateFlow<T?> = entry.savedStateHandle.getStateFlow(key, null)

    fun clearResult(key: String) {
        entry.savedStateHandle.remove<Any>(key)
    }

    /**
     * Leaves once the screen is settled, for exits driven by something other than a tap — a
     * sign-in completing, a save finishing. Such an event can land while the host is still only
     * STARTED, mid-transition, or mid-back-gesture; waiting for RESUMED means the exit survives
     * all three instead of being dropped with no second chance.
     */
    suspend fun backWhenSettled() {
        if (screenLifecycle.currentState == Lifecycle.State.DESTROYED) return
        screenLifecycle.withResumed { back() }
    }
}

/**
 * Makes [move] for something that belongs to no screen, such as a file another app sent, with the same
 * care [Navigator] takes: from a settled screen, which leaves with its picture. Waits for one if need be.
 */
internal suspend fun NavController.moveWhenSettled(departures: Departures, move: () -> Unit) {
    var moved = false
    while (!moved) {
        val top = currentBackStackEntryFlow.first()
        try {
            top.lifecycle.withResumed {
                if (currentBackStackEntry?.id != top.id) return@withResumed
                departures.navigating()
                departures.capture(top.id)
                move()
                moved = true
                val popped = screenStack().value.none { it.id == top.id }
                if (currentBackStackEntry?.id != top.id) departures.departed(top.id, popped)
            }
        } catch (_: LifecycleDestroyedException) {
            // That screen was popped while this waited: go from the one now on top.
            yield()
        }
    }
}

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("No Navigator provided") }

/**
 * Runs [onExit] once, when this screen leaves the back stack for good.
 *
 * Not on a configuration change, and not when a predictive-back gesture is started and then
 * cancelled — neither of those pops the entry. Teardown belongs here rather than in the back
 * button's onClick or a [androidx.activity.compose.BackHandler], both of which cover only one of
 * the several ways out of a screen and so drift apart from each other.
 */
@Composable
fun OnScreenExit(onExit: () -> Unit) {
    val navigator = LocalNavigator.current
    val activity = LocalActivity.current
    val currentOnExit by rememberUpdatedState(onExit)

    DisposableEffect(navigator) {
        var fired = false
        fun fire() {
            // A configuration change (language, theme, font size) destroys the activity and with it every
            // entry's lifecycle, then restores the same entries: the screen did not leave. Seen on the
            // scan crop screen, whose photo was dropped by a language switch.
            if (activity?.isChangingConfigurations == true) return
            if (!fired) {
                fired = true
                currentOnExit()
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) fire()
        }
        navigator.screenLifecycle.addObserver(observer)

        onDispose {
            navigator.screenLifecycle.removeObserver(observer)
            // Whether ON_DESTROY beats this disposal is not ordered by the navigation library,
            // so leaving the stack is checked directly as well; fire() dedupes the two.
            if (!navigator.isOnBackStack) fire()
        }
    }
}
