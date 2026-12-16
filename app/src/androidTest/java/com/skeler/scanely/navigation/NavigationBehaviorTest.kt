package com.skeler.scanely.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the navigation layer itself — the guard in [Navigator], the [OnScreenExit] contract
 * and the in-memory-destination predicate — on a graph of stub screens, so the assertions are
 * about navigation behaviour and not about any one screen's content.
 */
@RunWith(AndroidJUnit4::class)
class NavigationBehaviorTest {

    @get:Rule
    val rule = createComposeRule()

    private lateinit var navController: NavHostController

    private fun setGraph(
        onHomeExit: () -> Unit = {},
        onSettingsExit: () -> Unit = {}
    ) {
        rule.setContent {
            navController = rememberNavController()
            NavHost(navController = navController, startDestination = Destination.Home) {
                composable<Destination.Home> {
                    Screen(navController, it) {
                        OnScreenExit(onHomeExit)
                        StubScreen("home")
                    }
                }
                composable<Destination.Settings> {
                    Screen(navController, it) {
                        OnScreenExit(onSettingsExit)
                        StubScreen("settings")
                    }
                }
                composable<Destination.Results> {
                    Screen(navController, it) { StubScreen("results") }
                }
            }
        }
    }

    private fun routedEntries() = navController.screenStack().value.size

    /** The real host's transitions ([navEnter], [navExit]) on a graph of stub screens. */
    private fun setHostGraph(enter: EnterTransition = navEnter()) {
        rule.setContent {
            navController = rememberNavController()
            NavHost(
                navController = navController,
                startDestination = Destination.Home,
                enterTransition = { enter },
                exitTransition = { navExit() },
                popEnterTransition = { navEnter() },
                popExitTransition = { navExit() }
            ) {
                composable<Destination.Home> { Screen(navController, it) { StubScreen("home") } }
                composable<Destination.Settings> { Screen(navController, it) { StubScreen("settings") } }
            }
        }
    }

    /**
     * NavHost 2.10.2 crashed when a back landed while it was still mid-transition (NavTransitions.kt):
     * its transitions must be over within a few frames of a tap, the next tap must never catch it.
     */
    @Test
    fun theHostSettlesWithinAFewFramesOfATap() {
        setHostGraph()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("home-go").performClick()
        var frames = 0
        while (navController.currentBackStackEntry?.lifecycle?.currentState != Lifecycle.State.RESUMED ||
            !navController.currentDestination!!.hasRoute(Destination.Settings::class)
        ) {
            rule.mainClock.advanceTimeByFrame()
            assertTrue("host still mid-transition after $frames frames", ++frames < MAX_SETTLE_FRAMES)
        }
        rule.mainClock.autoAdvance = true
    }

    @Test
    fun backWaitsForSettingsEvenWhenThePushTakesOver400ms() {
        setHostGraph(enter = fadeIn(tween(1000)))
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("home-go").performClick()
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithTag("settings-back").performClick()
        rule.mainClock.advanceTimeBy(500)
        rule.runOnIdle {
            assertTrue(navController.currentDestination!!.hasRoute(Destination.Settings::class))
            assertEquals(Lifecycle.State.STARTED, navController.currentBackStackEntry!!.lifecycle.currentState)
        }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertTrue(navController.currentDestination!!.hasRoute(Destination.Home::class))
    }

    @Test
    fun aBackTappedWhileAPushLandsReturnsHome() {
        setHostGraph()
        repeat(5) {
            rule.mainClock.autoAdvance = false
            rule.onNodeWithTag("home-go").performClick()
            repeat(2) { rule.mainClock.advanceTimeByFrame() }
            rule.onNodeWithTag("settings-back").performClick()
            rule.mainClock.autoAdvance = true
            rule.waitForIdle()
            assertTrue(navController.currentDestination!!.hasRoute(Destination.Home::class))
        }
    }

    /** A popped screen must stop taking touches as soon as the screen it uncovered has arrived. */
    @Test
    fun aTapLandsAsSoonAsTheScreenReturnedToHasArrived() {
        lateinit var homeArrived: State<Boolean>
        rule.setContent {
            navController = rememberNavController()
            NavHost(
                navController = navController,
                startDestination = Destination.Home,
                enterTransition = { navEnter() },
                exitTransition = { navExit() },
                popEnterTransition = { navEnter() },
                popExitTransition = { navExit() }
            ) {
                composable<Destination.Home> {
                    Screen(navController, it) {
                        homeArrived = LocalScreenArrived.current
                        val navigator = LocalNavigator.current
                        // Full width like Home's cards: the screen a pop leaves lingers on the right.
                        Box(
                            Modifier
                                .fillMaxSize()
                                .testTag("home-area")
                                .clickable { navigator.go(Destination.Settings) }
                        )
                    }
                }
                composable<Destination.Settings> { Screen(navController, it) { StubScreen("settings") } }
            }
        }
        rule.onNodeWithTag("home-area").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("settings-back").performClick()

        rule.mainClock.autoAdvance = false
        var frames = 0
        while (!homeArrived.value && frames++ < 120) rule.mainClock.advanceTimeByFrame()
        assertTrue("Home never arrived", homeArrived.value)
        rule.onNodeWithTag("home-area").performTouchInput { click(Offset(width * 0.85f, centerY)) }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()

        assertTrue(navController.currentDestination!!.hasRoute(Destination.Settings::class))
    }

    @Test
    fun twoClicksInOneFrameNavigateOnce() {
        setGraph()

        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("home-go").performClick()
        rule.onNodeWithTag("home-go").performClick()
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()

        assertEquals(2, routedEntries())
        assertTrue(navController.currentDestination!!.hasRoute(Destination.Settings::class))
    }

    @Test
    fun twoBackClicksInOneFramePopOnce() {
        setGraph()
        rule.onNodeWithTag("home-go").performClick()
        rule.waitForIdle()

        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("settings-back").performClick()
        rule.onNodeWithTag("settings-back").performClick()
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()

        assertEquals(1, routedEntries())
        assertTrue(navController.currentDestination!!.hasRoute(Destination.Home::class))
    }

    /** A screen that is no longer on top has lost its right to move the stack. */
    @Test
    fun navigatorFromAnUnderlyingScreenIsInert() {
        lateinit var homeNavigator: Navigator
        rule.setContent {
            navController = rememberNavController()
            NavHost(navController = navController, startDestination = Destination.Home) {
                composable<Destination.Home> {
                    Screen(navController, it) {
                        homeNavigator = LocalNavigator.current
                        StubScreen("home")
                    }
                }
                composable<Destination.Settings> {
                    Screen(navController, it) { StubScreen("settings") }
                }
                composable<Destination.Results> {
                    Screen(navController, it) { StubScreen("results") }
                }
            }
        }

        rule.onNodeWithTag("home-go").performClick()
        rule.waitForIdle()

        rule.runOnUiThread { homeNavigator.go(Destination.Results) }
        rule.waitForIdle()

        assertEquals(2, routedEntries())
        assertTrue(navController.currentDestination!!.hasRoute(Destination.Settings::class))
    }

    @Test
    fun screenExitRunsOnceWhenPopped() {
        var exits = 0
        setGraph(onSettingsExit = { exits++ })

        rule.onNodeWithTag("home-go").performClick()
        rule.waitForIdle()
        assertEquals(0, exits)

        rule.onNodeWithTag("settings-back").performClick()
        rule.waitForIdle()

        assertEquals(1, exits)
    }

    /** Navigating deeper is not an exit: the screen is still on the stack, holding its state. */
    @Test
    fun screenExitDoesNotRunWhenCoveredByAnotherScreen() {
        var exits = 0
        setGraph(onHomeExit = { exits++ })

        rule.onNodeWithTag("home-go").performClick()
        rule.waitForIdle()

        assertEquals(0, exits)
    }

    @Test
    fun screenExitRunsWhenTheStackIsTrimmedPastTheScreen() {
        var exits = 0
        setGraph(onSettingsExit = { exits++ })

        rule.onNodeWithTag("home-go").performClick()
        rule.waitForIdle()
        rule.runOnUiThread {
            navController.popBackStack(Destination.Home, inclusive = false)
        }
        rule.waitForIdle()

        assertEquals(1, exits)
        assertEquals(1, routedEntries())
    }

    @Test
    fun trimmingAfterProcessDeathRemovesEveryInMemoryScreen() {
        setGraph()

        // Home -> Results (in memory only) -> Settings (loads itself): Back from Settings must not
        // land on an empty Results, so the trim goes back below Results.
        rule.runOnUiThread {
            navController.navigate(Destination.Results)
            navController.navigate(Destination.Settings)
        }
        rule.waitForIdle()
        rule.runOnUiThread { trimNavController() }
        rule.waitForIdle()
        assertTrue(navController.currentDestination!!.hasRoute(Destination.Home::class))

        // A self-loading screen with nothing in memory under it stays.
        rule.runOnUiThread { navController.navigate(Destination.Settings) }
        rule.waitForIdle()
        rule.runOnUiThread { trimNavController() }
        rule.waitForIdle()
        assertTrue(navController.currentDestination!!.hasRoute(Destination.Settings::class))
    }

    /** What ScanelyNavHost runs when restoredAfterProcessDeath. */
    private fun trimNavController() = trimInMemoryScreens(
        isOnStack = { route -> runCatching { navController.getBackStackEntry(route) }.isSuccess },
        popInclusive = { route -> navController.popBackStack(route, inclusive = true) }
    )
}

@Composable
private fun StubScreen(name: String) {
    val navigator = LocalNavigator.current
    Column {
        Text(
            text = name,
            modifier = Modifier
                .testTag("$name-go")
                .clickable { navigator.go(Destination.Settings) }
        )
        Text(
            text = "back",
            modifier = Modifier
                .testTag("$name-back")
                .clickable { navigator.back() }
        )
    }
}

private const val MAX_SETTLE_FRAMES = 10
