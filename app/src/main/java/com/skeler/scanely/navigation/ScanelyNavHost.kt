package com.skeler.scanely.navigation

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.skeler.scanely.auth.presentation.screen.AuthScreen
import com.skeler.scanely.core.idcard.IdDocumentKind
import com.skeler.scanely.core.lookup.LookupOrchestrator
import com.skeler.scanely.core.pdftools.PdfTool
import com.skeler.scanely.core.scan.ScanMode
import com.skeler.scanely.docchat.presentation.screen.DocChatScreen
import com.skeler.scanely.docchat.presentation.screen.OPEN_CHAT_RESULT
import com.skeler.scanely.history.presentation.screen.HistoryScreen
import com.skeler.scanely.settings.presentation.screen.CustomProviderScreen
import com.skeler.scanely.settings.presentation.screen.LookAndFeelScreen
import com.skeler.scanely.settings.presentation.screen.SettingsScreen
import com.skeler.scanely.settings.presentation.screen.TextRecognitionScreen
import com.skeler.scanely.ui.incoming.IncomingFilesHost
import com.skeler.scanely.ui.pdfeditor.PageEditorScreen
import com.skeler.scanely.ui.pdfeditor.PdfStudioScreen
import com.skeler.scanely.ui.pdftools.PdfToolScreen
import com.skeler.scanely.ui.pdftools.PdfToolsScreen
import com.skeler.scanely.ui.pdftools.markdown.MarkdownReaderScreen
import com.skeler.scanely.ui.scan.Handoff
import com.skeler.scanely.ui.scan.ScanCameraScreen
import com.skeler.scanely.ui.scan.ScanCropScreen
import com.skeler.scanely.ui.screens.BarcodeScannerScreen
import com.skeler.scanely.ui.screens.HomeScreen
import com.skeler.scanely.ui.screens.IdCardScreen
import com.skeler.scanely.ui.screens.ResultsScreen
import com.skeler.scanely.ui.screens.ScanReviewScreen
import com.skeler.scanely.ui.screens.TextComposeScreen
import com.skeler.scanely.ui.screens.TranscribeScreen
import com.skeler.scanely.ui.screens.TranscriptScreen
import com.skeler.scanely.ui.screens.UnifiedResultsScreen
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull

/**
 * @param restoredAfterProcessDeath the activity is being rebuilt in a fresh process, so the back
 *   stack has been restored but nothing the ViewModels held has been. See
 *   [trimInMemoryScreens].
 */
@Composable
fun ScanelyNavHost(
    navController: NavHostController = rememberNavController(),
    restoredAfterProcessDeath: Boolean = false,
    /** A chat a notification asked to open; cleared once it is open. */
    chatToOpen: MutableStateFlow<String?> = MutableStateFlow(null),
    /** Debug builds only: a screen `adb shell am start` asked for (MainActivity's scan_debug_route). */
    debugRoute: Destination? = null
) {
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        if (!restoredAfterProcessDeath) return@LaunchedEffect
        trimInMemoryScreens(
            // getBackStackEntry throws for a route that is not on the stack.
            isOnStack = { route -> runCatching { navController.getBackStackEntry(route) }.isSuccess },
            popInclusive = { route -> navController.popBackStack(route, inclusive = true) }
        )
    }

    LaunchedEffect(debugRoute) { debugRoute?.let { navController.navigate(it) } }

    // From a "your document is ready" notification. The chat on top takes it as a result, so
    // there is never a second chat screen stacked on the first.
    LaunchedEffect(chatToOpen) {
        chatToOpen.filterNotNull().collect { chatId ->
            val top = navController.currentBackStackEntry
            if (top?.destination?.hasRoute(Destination.DocChat::class) == true) {
                top.savedStateHandle[OPEN_CHAT_RESULT] = chatId
            } else {
                navController.navigate(Destination.DocChat(chatId))
            }
            chatToOpen.value = null
        }
    }

    // A tap's transition takes the back swipe's path forwards or backwards; the stack tells which. Each
    // screen feeds it (see Screen): the composable navigator's stack can only be read once NavHost has
    // attached it, which is after this point on the first composition.
    val direction = remember { NavDirection() }

    val tapSync = remember { TapSync() }
    val departures = remember { Departures(tapSync) }
    departures.scope = rememberCoroutineScope()
    departures.graphics = LocalGraphicsContext.current

    val visitedEntry = rememberSaveable { mutableStateOf<String?>(null) }
    val activity = LocalActivity.current as? ComponentActivity
    val visit = remember(activity) { OutsideVisit(visitedEntry, activity) }

    CompositionLocalProvider(
        LocalNavDirection provides direction,
        LocalOutsideVisit provides visit,
        LocalTapSync provides tapSync,
        LocalDepartures provides departures
    ) {
        // The window colour around a screen drawn as a card (BackCard.kt). Painted here, under every
        // screen, not by the screen beneath: NavHost stacks the screen being returned to above the
        // one on top when a back gesture starts with no progress yet (a finger resting on the edge,
        // Samsung reports 0 until it has moved 44 px), and a backdrop painted by that screen hid the
        // one on top entirely.
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer)) {
            DepartureLayer(departures, over = false)
            NavHost(
                navController = navController,
                startDestination = Destination.Home,
                enterTransition = { navEnter() },
                exitTransition = { navExit() },
                popEnterTransition = { navEnter() },
                popExitTransition = { navExit() },
                predictivePopEnterTransition = { navEnter() },
                predictivePopExitTransition = { navExit() }
            ) {
                composable<Destination.Home> { Screen(navController, it) { HomeScreen() } }

                composable<Destination.Settings> { Screen(navController, it) { SettingsScreen() } }

                composable<Destination.LookAndFeel> { Screen(navController, it) { LookAndFeelScreen() } }

                composable<Destination.TextRecognition> {
                    Screen(navController, it) { TextRecognitionScreen() }
                }

                composable<Destination.CustomProvider> {
                    Screen(navController, it) { CustomProviderScreen() }
                }

                composable<Destination.History> { Screen(navController, it) { HistoryScreen() } }

                composable<Destination.Transcribe> { Screen(navController, it) { TranscribeScreen() } }

                composable<Destination.Transcript> { Screen(navController, it) { TranscriptScreen() } }

                composable<Destination.Auth> { Screen(navController, it) { AuthScreen() } }

                composable<Destination.ScanReview> { Screen(navController, it) { ScanReviewScreen() } }

                composable<Destination.ScanCamera> { entry ->
                    val route = entry.toRoute<Destination.ScanCamera>()
                    Screen(navController, entry) {
                        ScanCameraScreen(
                            sessionKey = entry.id,
                            mode = ScanMode.entries.firstOrNull { it.name == route.mode },
                            kind = IdDocumentKind.entries.firstOrNull { it.name == route.kind },
                            replaceSide = route.replaceSide,
                            handoff = route.handoff?.let { Handoff(it, route.maxPages ?: 1) }
                        )
                    }
                }

                composable<Destination.ScanCrop> { Screen(navController, it) { ScanCropScreen() } }

                composable<Destination.IdCard> { Screen(navController, it) { IdCardScreen() } }

                composable<Destination.TextCompose> { Screen(navController, it) { TextComposeScreen() } }

                composable<Destination.DocChat> { Screen(navController, it) { DocChatScreen() } }

                composable<Destination.Results> { Screen(navController, it) { ResultsScreen() } }

                composable<Destination.UnifiedResults> {
                    Screen(navController, it) { UnifiedResultsScreen() }
                }

                composable<Destination.BarcodeScanner> {
                    // Fetched here, not when the nav host is first composed: its engines and their
                    // OkHttpClient are needed only by this screen, and the host composes before Home's
                    // first frame.
                    val lookupOrchestrator = remember {
                        EntryPointAccessors.fromApplication(
                            context.applicationContext,
                            LookupOrchestratorEntryPoint::class.java
                        ).lookupOrchestrator()
                    }
                    Screen(navController, it) {
                        BarcodeScannerScreen(lookupOrchestrator = lookupOrchestrator)
                    }
                }

                composable<Destination.PdfStudio> { Screen(navController, it) { PdfStudioScreen() } }

                composable<Destination.PageEditor> { entry ->
                    val route = entry.toRoute<Destination.PageEditor>()
                    Screen(navController, entry) { PageEditorScreen(startIndex = route.pageIndex) }
                }

                composable<Destination.PdfTools> { Screen(navController, it) { PdfToolsScreen() } }

                composable<Destination.PdfTool> { entry ->
                    val route = entry.toRoute<Destination.PdfTool>()
                    Screen(navController, entry) { PdfToolScreen(tool = PdfTool.valueOf(route.tool)) }
                }

                composable<Destination.MarkdownReader> { Screen(navController, it) { MarkdownReaderScreen() } }
            }
            DepartureLayer(departures, over = true)
        }
        // After NavHost, so its effects find a back stack that is attached and already trimmed.
        if (activity != null) IncomingFilesHost(navController, departures, visit, activity)
    }
}

/** The screens on the back stack, bottom first: the composable navigator's own, public, list. */
internal fun NavController.screenStack(): StateFlow<List<NavBackStackEntry>> =
    navigatorProvider.getNavigator<ComposeNavigator>("composable").backStack

/** Whether the back stack last shrank: a pop, rather than a push or a replacement. */
internal class NavDirection {
    private var size = -1
    var popping = false
        private set

    fun update(newSize: Int) {
        if (size >= 0 && newSize != size) popping = newSize < size
        size = newSize
    }
}

internal val LocalNavDirection = staticCompositionLocalOf { NavDirection() }

internal val LocalTapSync = staticCompositionLocalOf { TapSync() }

internal val LocalDepartures = staticCompositionLocalOf { Departures(TapSync()) }

/**
 * Whether the current screen has finished sliding in: false only during its enter transition.
 *
 * The first frame of a push composes the whole incoming screen, and NavHost starts the slide on
 * that frame, so anything costly composed then stalls the motion's start. A screen can hold such
 * parts back until this turns true, when a stall lands on a still screen instead. Outside a NavHost
 * (previews, tests) nothing is arriving, so it is true.
 */
val LocalScreenArrived = staticCompositionLocalOf<State<Boolean>> { ARRIVED }

private val ARRIVED: State<Boolean> = derivedStateOf { true }

/**
 * Every destination is opaque and swallows its own touches.
 *
 * Two screens are on screen together for the whole of a predictive-back gesture, which is as long
 * as the user holds a finger down. A screen that paints no background of its own — relying on the
 * single Surface behind the host — lets the screen underneath read
 * straight through it for that entire time, and a screen that does not consume pointer input
 * hands taps to whatever is behind it mid-transition. Enforcing both here rather than screen by
 * screen means a new screen cannot get it wrong.
 *
 * Internal rather than private so tests exercise the real wrapper instead of a copy of it.
 */
@Composable
internal fun AnimatedContentScope.Screen(
    navController: NavHostController,
    entry: NavBackStackEntry,
    content: @Composable () -> Unit
) {
    val departures = LocalDepartures.current
    val scope = rememberCoroutineScope()
    val visit = LocalOutsideVisit.current
    val navigator = remember(entry, visit) { Navigator(navController, entry, departures, scope, visit) }
    CompositionLocalProvider(LocalNavigator provides navigator) {
        val stack = navController.screenStack().collectAsState()
        val direction = LocalNavDirection.current
        direction.update(stack.value.size)
        val top = remember(entry) { derivedStateOf { stack.value.lastOrNull()?.id == entry.id } }
        val inStack = remember(entry) { derivedStateOf { stack.value.any { it.id == entry.id } } }
        BackCard(
            popping = direction::popping,
            sync = LocalTapSync.current,
            top = top,
            inStack = inStack,
            key = entry.id,
            departures = departures
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background
            ) {
                // Before the content, whose own back handling comes first.
                BackHandler(enabled = visit?.isAt(entry.id) == true && top.value) { navigator.back() }
                content()
            }
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface LookupOrchestratorEntryPoint {
    fun lookupOrchestrator(): LookupOrchestrator
}
