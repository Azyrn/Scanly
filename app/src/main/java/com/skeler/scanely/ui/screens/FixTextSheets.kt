package com.skeler.scanely.ui.screens

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.skeler.scanely.ui.ScanViewModel
import com.skeler.scanely.ui.components.PaywallSheet
import com.skeler.scanely.ui.components.SignInRequiredSheet
import com.skeler.scanely.ui.viewmodel.FixTextViewModel
import com.skeler.scanely.ui.viewmodel.PaywallViewModel

/** What "Fix broken text" may need on a screen with no other AI on it: signing in, or a bigger plan. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FixTextSheets(fixer: FixTextViewModel, scanViewModel: ScanViewModel, onSignIn: () -> Unit) {
    val activity = LocalActivity.current as ComponentActivity
    val showSignIn by scanViewModel.showSignInPrompt.collectAsStateWithLifecycle()
    val upgrade by fixer.upgrade.collectAsStateWithLifecycle()

    if (showSignIn) {
        SignInRequiredSheet(
            onDismiss = { scanViewModel.dismissSignInPrompt() },
            onSignIn = {
                scanViewModel.dismissSignInPrompt()
                onSignIn()
            }
        )
    }

    upgrade?.let { refusal ->
        val paywall: PaywallViewModel = hiltViewModel(activity)
        val state by paywall.state.collectAsStateWithLifecycle()
        PaywallSheet(
            state = state,
            reason = refusal.message,
            isFeatureLock = refusal.isFeatureLock,
            onDismiss = {
                paywall.consumeMessage()
                fixer.consumeUpgrade()
            },
            onRedeem = paywall::redeem,
            onRestore = paywall::restorePurchase,
            onConfirmEmail = paywall::confirmEmail,
            onRetry = paywall::refresh,
            canWatchAd = state.canWatchAd,
            onWatchAd = { paywall.watchAd(activity) }
        )
    }
}
