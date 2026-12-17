package com.skeler.scanely.billing

import android.content.Context
import com.skeler.scanely.auth.domain.model.AuthUser
import com.skeler.scanely.auth.domain.repository.AuthRepository
import com.skeler.scanely.auth.presentation.viewmodel.AuthViewModel
import com.skeler.scanely.core.ads.RewardedAdManager
import com.skeler.scanely.core.ai.AiFeature
import com.skeler.scanely.core.ai.custom.CustomProviderResolver
import com.skeler.scanely.core.billing.EntitlementRepository
import com.skeler.scanely.core.license.DeviceId
import com.skeler.scanely.core.license.LicenseRepository
import com.skeler.scanely.core.license.LicenseStore
import com.skeler.scanely.core.network.LocalWorker
import com.skeler.scanely.testing.EnglishStrings
import com.skeler.scanely.ui.viewmodel.PaywallState
import com.skeler.scanely.ui.viewmodel.PaywallViewModel
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/**
 * The app's side of the refund-abuse controls (worker/src/refund-guard.ts), through the production
 * ViewModels, repositories, Retrofit and OkHttp to a local stand-in for the Worker: the sign-in
 * terms checkbox, the terms prompt for a paid account, and the support address when buying is
 * blocked. Only sign-in itself (Firebase) and the ad SDK are fakes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TermsAndPurchaseBlockTest {

    private val worker = LocalWorker()
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    @Before fun setUp() = Dispatchers.setMain(main)

    @After fun tearDown() {
        Dispatchers.resetMain()
        main.close()
        worker.close()
    }

    private class FakeAuth : AuthRepository {
        val signIns = mutableListOf<String>()
        private val user: AuthUser = mock(AuthUser::class.java).also { `when`(it.uid).thenReturn("reader") }
        override val currentUser = MutableStateFlow<AuthUser?>(null)
        override val isSignedIn: Boolean get() = currentUser.value != null
        private fun signIn(how: String): Result<AuthUser> {
            signIns += how
            currentUser.value = user
            return Result.success(user)
        }
        override suspend fun signInWithEmail(email: String, password: String) = signIn("email")
        override suspend fun signUpWithEmail(email: String, password: String) = signIn("signup")
        override suspend fun signInWithGoogle(activityContext: Context) = signIn("google")
        override suspend fun sendPasswordReset(email: String) = Result.success(Unit)
        override suspend fun sendEmailVerification() = Result.success(Unit)
        override suspend fun refreshSession() = Result.success(Unit)
        override suspend fun deleteAccount(activityContext: Context) = Result.success(Unit)
        override suspend fun signOut(activityContext: Context) { currentUser.value = null }
    }

    private fun me(tier: String, termsAccepted: Boolean, purchaseBlocked: Boolean = false) = 200 to """
        {"tier":"$tier","pagesRemainingMonth":600,"pagesRemainingDay":100,"pagesPerMonth":700,
         "maxPagesPerDoc":300,"maxUploadBytes":10000000,"allowsOffice":true,"allowsTranslation":true,
         "periodResetsAt":1790000000000,"termsVersion":"2026-12-03","termsAccepted":$termsAccepted,
         "purchaseBlocked":$purchaseBlocked,"supportEmail":"help@example.test"}
    """.trimIndent()

    private fun termsPosts() = worker.bodies.filter { it.first == "POST /v1/me/terms" }.map { it.second }

    private fun <T> await(flow: StateFlow<T>, what: String, test: (T) -> Boolean): T = runBlocking {
        try {
            // Polled, not collected: a StateFlow skips a value equal to the last one seen, and sign-in ends
            // in the state it started from, so a watcher that missed the loading state waited forever.
            withTimeout(10_000) {
                var value = flow.value
                while (!test(value)) {
                    delay(10)
                    value = flow.value
                }
                value
            }
        } catch (e: Exception) {
            throw AssertionError("$what never happened; last value ${flow.value}; requests ${worker.log}", e)
        }
    }

    @Test fun `signing in under the notice records the acceptance`() {
        worker.route("/v1/me") { me("free", termsAccepted = true) }
        worker.route("/v1/me/terms") { 200 to """{"version":"2026-12-03","accepted":true}""" }
        val auth = FakeAuth()
        val entitlements = EntitlementRepository(EnglishStrings.context(), worker.api(), auth)
        val viewModel = AuthViewModel(EnglishStrings.context(), auth, entitlements)
        // Google rather than email: the email check is android.util.Patterns, a null stub on the JVM.
        viewModel.signInWithGoogle(EnglishStrings.context())
        await(viewModel.uiState, "sign-in finishing") { !it.isLoading && auth.signIns.isNotEmpty() }
        worker.awaitQuiet()
        assertEquals(listOf("google"), auth.signIns)
        // The site's live terms were linked, so no version is named: the server records its current one.
        assertEquals(listOf("{}"), termsPosts())
    }

    private fun paywall(auth: AuthRepository): Pair<PaywallViewModel, EntitlementRepository> = runBlocking {
        val store = mock(LicenseStore::class.java)
        `when`(store.key).thenReturn(flowOf(null))
        val deviceId = mock(DeviceId::class.java)
        `when`(deviceId.get()).thenReturn("device-1")
        val ads = mock(RewardedAdManager::class.java)
        `when`(ads.isAdAvailable).thenReturn(MutableStateFlow(false))
        `when`(ads.isPrivacyOptionsRequired).thenReturn(MutableStateFlow(false))
        val resolver = mock(CustomProviderResolver::class.java)
        `when`(resolver.usesOwnKey(AiFeature.DESIGN)).thenReturn(flowOf(false))
        val api = worker.api()
        val entitlements = EntitlementRepository(EnglishStrings.context(), api, auth)
        val license = LicenseRepository(EnglishStrings.context(), api, store, deviceId, auth, entitlements)
        PaywallViewModel(EnglishStrings.context(), license, entitlements, ads, resolver, auth) to entitlements
    }

    private fun signedIn() = FakeAuth().also { runBlocking { it.signInWithEmail("reader@example.test", "pw") } }

    private fun collect(viewModel: PaywallViewModel) = runBlocking {
        // stateIn(WhileSubscribed) only maps the account while someone watches, as the screen does.
        kotlinx.coroutines.CoroutineScope(main).launch { viewModel.state.collect {} }
    }

    @Test fun `a paid account without the current terms is asked, and accepting sends the version shown`() {
        var accepted = false
        worker.route("/v1/me") { me("pro", termsAccepted = accepted) }
        worker.route("/v1/me/terms") { accepted = true; 200 to """{"version":"2026-12-03","accepted":true}""" }
        val (viewModel, _) = paywall(signedIn())
        val watcher = collect(viewModel)
        try {
            val asking = await(viewModel.state, "the terms prompt") { it.termsRequired }
            assertEquals("2026-12-03", asking.termsVersion)
            viewModel.acceptTerms()
            await(viewModel.state, "the prompt closing") { !it.termsRequired }
            worker.awaitQuiet()
            assertEquals(listOf("""{"version":"2026-12-03"}"""), termsPosts())
            assertFalse("the server's answer keeps it closed", viewModel.state.value.termsRequired)
        } finally { watcher.cancel() }
    }

    @Test fun `a free account is not asked for terms, only paid actions need them`() {
        worker.route("/v1/me") { me("free", termsAccepted = false) }
        val (viewModel, _) = paywall(signedIn())
        val watcher = collect(viewModel)
        try {
            val state = await(viewModel.state, "the plan loading") { !it.isLoading }
            assertFalse(state.termsRequired)
        } finally { watcher.cancel() }
    }

    @Test fun `a blocked account is shown the support address instead of where to buy`() {
        worker.route("/v1/me") { me("free", termsAccepted = true, purchaseBlocked = true) }
        val (viewModel, _) = paywall(signedIn())
        val watcher = collect(viewModel)
        try {
            val state: PaywallState = await(viewModel.state, "the block arriving") { it.purchaseBlocked }
            assertEquals("help@example.test", state.supportEmail)
        } finally { watcher.cancel() }
        worker.route("/v1/me") { me("free", termsAccepted = true) }
        val (open, _) = paywall(signedIn())
        val second = collect(open)
        try {
            assertFalse(await(open.state, "the plan loading") { !it.isLoading }.purchaseBlocked)
        } finally { second.cancel() }
    }
}
