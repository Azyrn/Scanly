package com.skeler.scanely.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.navigation.NavController

/**
 * The screen that opened for a file from another app, if one is open.
 *
 * Back from it returns to that app, as Back does after opening a file anywhere else on the phone, and not
 * to a Scanly screen the user never visited.
 */
internal class OutsideVisit(private val entryId: MutableState<String?>, private val activity: ComponentActivity?) {

    fun begin(id: String) {
        entryId.value = id
    }

    fun isAt(id: String): Boolean = entryId.value == id

    /**
     * Shows the other app and closes the visited screen behind it. False when the screen [id] is not a visit,
     * or Android would not leave: it is still there then, to be closed the usual way.
     *
     * The screen goes only once Scanly is out of sight: closing it first would flash the screen beneath.
     */
    fun end(id: String, controller: NavController): Boolean {
        if (!isAt(id)) return false
        entryId.value = null
        val activity = activity ?: return false
        if (!returnToCaller(activity)) return false
        activity.lifecycle.addObserver(object : LifecycleEventObserver {
            private var leaving = false

            override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> leaving = true
                    Lifecycle.Event.ON_STOP -> {
                        source.lifecycle.removeObserver(this)
                        if (controller.currentBackStackEntry?.id == id) controller.popBackStack()
                    }
                    // Brought back before it was ever hidden: the user is looking at the screen, so it stays.
                    // The first ON_RESUME is only the lifecycle telling a new observer where it stands.
                    Lifecycle.Event.ON_RESUME -> if (leaving) source.lifecycle.removeObserver(this)
                    Lifecycle.Event.ON_DESTROY -> source.lifecycle.removeObserver(this)
                    else -> Unit
                }
            }
        })
        return true
    }
}

/** The app that sent the files is the one behind this task. False when Android would not leave. */
internal fun returnToCaller(activity: ComponentActivity): Boolean = activity.moveTaskToBack(true)

internal val LocalOutsideVisit = staticCompositionLocalOf<OutsideVisit?> { null }
