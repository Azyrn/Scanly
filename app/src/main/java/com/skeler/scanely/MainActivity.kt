package com.skeler.scanely

import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.Choreographer
import android.view.animation.DecelerateInterpolator
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.annotation.StyleRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.core.content.res.ResourcesCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.splashscreen.SplashScreenViewProvider
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.skeler.scanely.core.ads.RewardedAdManager
import com.skeler.scanely.core.billing.EntitlementRepository
import com.skeler.scanely.core.billing.ProEntitlementGate
import com.skeler.scanely.core.common.AppLanguage
import com.skeler.scanely.core.common.CompositionLocals
import com.skeler.scanely.core.incoming.IncomingFiles
import com.skeler.scanely.core.license.LicenseRepository
import com.skeler.scanely.core.reports.FailureReporter
import com.skeler.scanely.core.update.PlayUpdateDebug
import com.skeler.scanely.navigation.Destination
import com.skeler.scanely.navigation.ScanelyNavHost
import com.skeler.scanely.settings.presentation.viewmodel.SettingsViewModel
import com.skeler.scanely.ui.theme.ScanelyTheme
import com.skeler.scanely.ui.theme.applySystemBarIcons
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val settingsViewModel: SettingsViewModel by viewModels()

    @Inject lateinit var failureReporter: FailureReporter

    @Inject lateinit var licenseRepository: LicenseRepository

    @Inject lateinit var entitlementRepository: EntitlementRepository

    @Inject lateinit var rewardedAdManager: RewardedAdManager

    @Inject lateinit var proEntitlementGate: ProEntitlementGate

    @Inject lateinit var incomingFiles: IncomingFiles

    /** A chat a notification asked to open; the nav host opens it and clears this. */
    private val chatToOpen = MutableStateFlow<String?>(null)

    /** Starts ads only after entitlement is known to be non-Pro. */
    private fun startAdsIfNotPro() {
        lifecycleScope.launch {
            combine(
                entitlementRepository.entitlement,
                proEntitlementGate.isPro
            ) { entitlement, isPro -> entitlement != null && !isPro }
                .first { it }

            rewardedAdManager.initialize(this@MainActivity)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // A configuration change also arrives with saved state, but only in a process that has
        // already hosted this activity. A fresh process plus saved state means the app was killed
        // in the background: the back stack survives, everything the ViewModels held does not.
        val restoredAfterProcessDeath = savedInstanceState != null && !processHasHostedActivity
        processHasHostedActivity = true

        // Avoid a blank first frame while settings load.
        installSplashScreen().apply {
            // A PDF opened from another app goes to the editor; Home must not flash by on the way.
            setKeepOnScreenCondition {
                settingsViewModel.settingsUiState.value == null || incomingFiles.request.value?.opens == true
            }
            setOnExitAnimationListener(::fadeOutSplash)
        }
        super.onCreate(savedInstanceState)
        // Not on a recreation: the chat was opened then, and rotating must not open it again.
        if (savedInstanceState == null) chatToOpen.value = intent.chatToOpen()
        val debugRoute = if (BuildConfig.DEBUG && savedInstanceState == null) intent.scanDebugRoute() else null
        // Debug builds: `adb shell am start -n com.skeler.scanely.debug/com.skeler.scanely.MainActivity
        // --ez fake_update true [--es fake_update_notes_repo owner/repo]`.
        if (BuildConfig.DEBUG && intent.getBooleanExtra("fake_update", false)) {
            PlayUpdateDebug.simulate = true
            PlayUpdateDebug.notesRepo = intent.getStringExtra("fake_update_notes_repo")
        }
        enableEdgeToEdge()
        startAdsIfNotPro()
        matchSplashToAppTheme()
        setContent {
            CompositionLocals {
                ScanelyTheme {
                    Surface(
                        // Test tags show as resource-id in uiautomator dumps (scripts/verify_scan_ui.py).
                        modifier = Modifier.fillMaxSize().semantics { testTagsAsResourceId = true },
                        color = MaterialTheme.colorScheme.background
                    ) {
                        ScanelyNavHost(
                            navController = rememberReportingNavController(),
                            restoredAfterProcessDeath = restoredAfterProcessDeath,
                            chatToOpen = chatToOpen,
                            debugRoute = debugRoute
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun rememberReportingNavController(): NavHostController {
        val controller = rememberNavController()
        LaunchedEffect(controller) {
            controller.currentBackStackEntryFlow.collect {
                failureReporter.onScreenChanged(it.destination.route)
            }
        }
        return controller
    }

    /**
     * The system draws the splash before the app runs, in the system's night mode, so an app theme that
     * overrides it opened as a dark splash flipping to a light Home (or the reverse). The system stores
     * the theme given here and uses it from the next cold start. Before Android 12 there is no such call.
     */
    private fun matchSplashToAppTheme() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val themeModes = settingsViewModel.settingsUiState.filterNotNull().map { it.themeMode }.distinctUntilChanged()
        lifecycleScope.launch {
            themeModes.first()
            // After the first frame and off the main thread: with the call to the system server made during
            // that frame the cold start measured ~11 ms slower, made after it ~5 ms.
            window.decorView.doOnPreDraw { view ->
                view.post {
                    lifecycleScope.launch(Dispatchers.Default) {
                        themeModes.collect { splashScreen.setSplashScreenTheme(splashThemeFor(it)) }
                    }
                }
            }
        }
    }

    /**
     * The splash fades away over the first frame instead of cutting to it. The app is already drawn
     * underneath, so this adds no wait: it only replaces a hard cut with a decelerating fade.
     */
    private fun fadeOutSplash(splash: SplashScreenViewProvider) {
        val interpolator = DecelerateInterpolator()
        // From Android 12 the icon is its own surface, so the splash's alpha does not reach it.
        splash.iconView.animate().alpha(0f).setDuration(SPLASH_FADE_MS).setInterpolator(interpolator)
        splash.view.animate().alpha(0f).setDuration(SPLASH_FADE_MS).setInterpolator(interpolator)
            .withEndAction {
                splash.remove()
                // remove() resets the bar icons to the window theme's; put back the ones ScanelyTheme
                // chose for the background it painted on the decor view.
                (window.decorView.background as? ColorDrawable)?.let {
                    applySystemBarIcons(window, Color(it.color))
                }
            }
    }

    /**
     * Android can lose the frame Compose asks for as the activity comes back from another one, such as a file
     * picker: the request stays queued with no vsync scheduled for it, and the screen stands still until it is
     * touched (Galaxy, Android 16, 2026-12-29). Any later request brings the queued one along.
     */
    private fun releaseLostFrame() {
        lifecycleScope.launch {
            repeat(FRAME_REQUESTS) {
                delay(FRAME_REQUEST_GAP_MS)
                Choreographer.getInstance().postFrameCallback { }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.chatToOpen()?.let { chatToOpen.value = it }
    }

    /** Refreshes entitlement after a license may have changed while the app was backgrounded. */
    override fun onResume() {
        super.onResume()
        releaseLostFrame()
        licenseRepository.refresh()
    }

    companion object {
        private const val FRAME_REQUESTS = 5
        private const val FRAME_REQUEST_GAP_MS = 100L

        @JvmStatic
        private var processHasHostedActivity = false

        private const val SPLASH_FADE_MS = 200L

        const val ACTION_OPEN_CHAT = "com.skeler.scanely.action.OPEN_CHAT"
        const val EXTRA_CHAT_ID = "chatId"

        /**
         * Opens the chat [chatId], bringing the running app forward (its own instance, via
         * onNewIntent) rather than starting a second one on top.
         */
        fun openChatIntent(context: Context, chatId: String): Intent =
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN_CHAT)
                .putExtra(EXTRA_CHAT_ID, chatId)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
    }
}

/** The splash theme for a THEME_MODE; ID_NULL is the manifest's, which follows the system. */
@StyleRes
internal fun splashThemeFor(themeMode: Int): Int = when (themeMode) {
    AppCompatDelegate.MODE_NIGHT_YES -> R.style.Theme_Scanely_Splash_Dark
    AppCompatDelegate.MODE_NIGHT_NO -> R.style.Theme_Scanely_Splash_Light
    else -> ResourcesCompat.ID_NULL
}

/** Debug builds: `adb shell am start -n com.skeler.scanely/.MainActivity --es scan_debug_route camera`. */
private fun Intent.scanDebugRoute(): Destination? = when (getStringExtra("scan_debug_route")) {
    "camera" -> Destination.ScanCamera()
    else -> null
}

private fun Intent.chatToOpen(): String? =
    getStringExtra(MainActivity.EXTRA_CHAT_ID)?.takeIf { action == MainActivity.ACTION_OPEN_CHAT }
