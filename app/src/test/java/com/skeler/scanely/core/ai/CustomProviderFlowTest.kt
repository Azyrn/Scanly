package com.skeler.scanely.core.ai

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import com.skeler.scanely.R
import com.skeler.scanely.auth.domain.model.AuthUser
import com.skeler.scanely.auth.domain.repository.AuthRepository
import com.skeler.scanely.core.ai.custom.AgentSupport
import com.skeler.scanely.core.ai.custom.ConnectionFailure
import com.skeler.scanely.core.ai.custom.CustomProviderResolver
import com.skeler.scanely.core.ai.custom.CustomProviderTester
import com.skeler.scanely.core.ai.custom.CustomScanner
import com.skeler.scanely.core.ai.custom.EndpointSettings
import com.skeler.scanely.core.ai.custom.EndpointChoice
import com.skeler.scanely.core.ai.custom.KeyCapabilities
import com.skeler.scanely.core.ai.custom.KeyProvider
import com.skeler.scanely.core.ai.custom.ProviderCredentials
import com.skeler.scanely.core.ai.custom.SavedKey
import com.skeler.scanely.core.billing.EntitlementRepository
import com.skeler.scanely.core.billing.ProEntitlementGate
import com.skeler.scanely.core.di.CustomProviderModule
import com.skeler.scanely.core.network.NetworkObserver
import com.skeler.scanely.core.ocr.PdfRendererHelper
import com.skeler.scanely.settings.presentation.viewmodel.CustomProviderViewModel
import com.skeler.scanely.testing.EnglishStrings
import com.skeler.scanely.testing.TestTls
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator

@OptIn(ExperimentalCoroutinesApi::class)
class CustomProviderFlowTest {
    @get:Rule val directory = TemporaryFolder()
    private val server = TestTls.server()
    private val credentials = ProviderCredentials("https://127.0.0.1:${server.address.port}/v1", "fixture", "one")
    private val success = """{"choices":[{"message":{"content":"Hello"}}]}"""
    @Volatile private var reply = success
    @Volatile private var status = 200
    @Volatile private var slow = false
    @Volatile private var badImage = false
    private var signedOut = false
    @Volatile private var calls = 0
    private val base = Lazy {
        TestTls.builder().addInterceptor { chain ->
            (if (slow) chain.withReadTimeout(100, TimeUnit.MILLISECONDS) else chain).proceed(chain.request())
        }.build()
    }
    private val online = mock(NetworkObserver::class.java) { true }
    private val context = EnglishStrings.context()
    private val gate = mock(ProEntitlementGate::class.java) {
        if (it.method.name == "isPro") MutableStateFlow(true) else true
    }
    private val backend = mock(BackendClient::class.java)
    private val executor = mock(BackendExecutor::class.java)
    private val billing = mock(EntitlementRepository::class.java)
    private val encryption = KeyGenerator.getInstance("AES").generateKey()
    private lateinit var disk: Job
    private lateinit var settings: EndpointSettings
    private lateinit var vm: CustomProviderViewModel
    private lateinit var service: GenerativeAiService
    private val slot = OwnKeySlot.SCAN_TRANSLATE

    @Before fun start() {
        Dispatchers.setMain(Dispatchers.Default)
        server.createContext("/") { exchange ->
            calls++
            exchange.use {
                val body = it.requestBody.bufferedReader().readText()
                if (slow) Thread.sleep(200)
                val (code, text) = when {
                    it.requestURI.path != "/v1/chat/completions" -> 404 to "{}"
                    it.requestHeaders.getFirst("Authorization") != "Bearer fixture" -> 401 to "{}"
                    "missing" in body -> 404 to """{"error":{"code":"model_not_found"}}"""
                    badImage && "image_url" in body -> 200 to "not JSON"
                    else -> status to reply
                }
                val bytes = text.toByteArray()
                it.sendResponseHeaders(code, bytes.size.toLong())
                it.responseBody.write(bytes)
            }
        }
        server.start()
        open()
    }

    private fun open() {
        disk = Job()
        val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(disk + Dispatchers.IO)) {
            directory.root.resolve("test.preferences_pb")
        }
        val user = MutableStateFlow(if (signedOut) null else AuthUser("account", null, null, null))
        settings = EndpointSettings(store, mock(AuthRepository::class.java) { user }) { encryption }
        val features = mock(FeatureSwitches::class.java) {
            if (it.method.name == "getDocumentAgentOffered") MutableStateFlow(false) else Unit
        }
        vm = CustomProviderViewModel(context, settings, CustomProviderTester(CustomProviderModule.provideProbeApi(base), online), gate, features)
        val scanner = CustomScanner(context, CustomProviderModule.provideCustomProviderApi(base), mock(PdfRendererHelper::class.java))
        service = GenerativeAiService(
            context, mock(PayloadFactory::class.java), backend, executor, online, CustomProviderResolver(settings, gate),
            scanner, mock(ExtractionCatalog::class.java), mock(DesignStore::class.java), billing
        )
    }

    private suspend fun close() {
        // Joined, not just cancelled: a collector still finishing would resume on Dispatchers.Main after
        // stop() resets it, and that failure surfaces in whichever runTest class runs next.
        vm.viewModelScope.coroutineContext.job.cancelAndJoin()
        disk.cancelAndJoin()
    }

    @After fun stop() {
        server.stop(0)
        runBlocking { close() }
        Dispatchers.resetMain()
        verifyNoInteractions(backend, executor, billing)
    }

    private suspend fun testForm(input: ProviderCredentials) {
        vm.state.first { it.isPro && it.isEditing }
        vm.editForm { input }
        vm.testConnection()
        vm.state.first { !it.isTesting }
    }

    private suspend fun save(input: ProviderCredentials) {
        testForm(input)
        assertTrue(vm.state.value.canSave)
        vm.save()
        vm.state.first { state -> state.own.keys.any { it.credentials == input } }
    }

    private suspend fun translate() = service.translateText("Bonjour", "English")

    @Test fun `save switch edit restart and delete a provider on disk`() = runBlocking {
        withTimeout(15000) {
            save(credentials)
            val first = vm.state.value.own.keys.single().id
            vm.openForm(null)
            save(credentials.copy(model = "two"))
            val second = vm.state.value.own.keys.last().id
            vm.assign(slot, second)
            vm.state.first { it.own.activeFor(slot)?.id == second }
            vm.openForm(second)
            save(credentials.copy(model = "three"))
            close()
            open()
            val state = vm.state.first { it.isPro && it.own.keys.size == 2 }
            assertEquals("three", state.own.activeFor(slot)?.credentials?.model)
            assertEquals(AiResult.Success("Hello"), translate())
            vm.remove(second)
            vm.state.first { it.own.key(second) == null }
            assertNull(vm.state.value.own.activeFor(slot))
            vm.remove(first)
            vm.state.first { it.own.keys.isEmpty() }
            close()
            open()
            vm.state.first { it.isEditing }
            assertTrue(vm.state.value.own.keys.isEmpty())
        }
    }

    @Test fun `signed out the screen still opens on the form and saving asks to sign in`() = runBlocking {
        withTimeout(15000) {
            close()
            signedOut = true
            open()
            testForm(credentials)
            vm.save()
            assertEquals("Sign in first.", vm.state.first { it.message != null }.message)
            assertTrue(vm.state.value.own.keys.isEmpty())
        }
    }

    @Test fun `a plain http address is refused and nothing is sent`() = runBlocking {
        withTimeout(15000) {
            testForm(credentials.copy(url = credentials.url.replace("https://", "http://")))
            assertEquals(ConnectionFailure.RequiresHttps, vm.state.value.failure)
            assertFalse(vm.state.value.canSave)
            // One saved before this rule is not used either: it waits to be fixed rather than spending credits.
            save(credentials)
            val saved = vm.state.value.own.keys.single()
            settings.update { it.put(saved.copy(credentials = saved.credentials.copy(url = "http://127.0.0.1:${server.address.port}/v1"))) }
            vm.state.first { state -> state.own.keys.single().credentials.url.startsWith("http://") }
            val before = calls
            assertEquals(context.getString(R.string.ai_err_custom_configuration), (translate() as AiResult.Error).message)
            assertEquals(before, calls)
        }
    }

    @Test fun `a provider error never displays the submitted key`() = runBlocking {
        withTimeout(15000) {
            save(credentials)
            status = 422
            reply = """{"error":{"message":"Rejected ${credentials.apiKey}"}}"""
            assertFalse((translate() as AiResult.Error).message.contains(credentials.apiKey))
        }
    }

    @Test fun `an existing provider needs permission for audio before the first handoff`() = runBlocking {
        val key = SavedKey(
            credentials = ProviderCredentials.forProvider(KeyProvider.OPENAI, "fixture", "one"),
            capabilities = KeyCapabilities(scan = true, agent = AgentSupport.YES, audio = true)
        )
        settings.update { it.put(key) }
        val resolver = CustomProviderResolver(settings, gate)
        assertEquals(EndpointChoice.NeedsConsent, resolver.choose(AiFeature.TRANSCRIBE))
        withTimeout(15000) {
            vm.state.first { it.isPro && it.own.key(key.id) != null }
            vm.setServerConsent(key, OwnKeySlot.AUDIO, false)
            val denied = vm.state.first { it.own.key(key.id)?.serverConsent?.get(OwnKeySlot.AUDIO) == false }
            assertEquals(EndpointChoice.NeedsConsent, resolver.choose(AiFeature.TRANSCRIBE))
            assertTrue(resolver.choose(AiFeature.SCAN) is EndpointChoice.Own)
            vm.setServerConsent(denied.own.keys.single(), OwnKeySlot.AUDIO, true)
            vm.state.first { it.own.key(key.id)?.serverConsent?.get(OwnKeySlot.AUDIO) == true }
            close()
            open()
            val reopened = CustomProviderResolver(settings, gate)
            assertTrue(reopened.choose(AiFeature.TRANSCRIBE) is EndpointChoice.Own)
            assertEquals(EndpointChoice.NeedsConsent, reopened.choose(AiFeature.DESIGN))
        }
    }

    @Test fun `form drops credentials after save and cancel`() = runBlocking {
        withTimeout(15000) {
            save(credentials)
            assertTrue(vm.state.value.credentials.apiKey.isEmpty())
            assertNull(vm.state.value.verifiedFor)
            vm.openForm(vm.state.value.own.keys.single().id)
            vm.closeForm()
            assertTrue(vm.state.value.credentials.apiKey.isEmpty())
        }
    }

    @Test fun `a malformed image reply does not qualify a key for scans`() = runBlocking {
        withTimeout(15000) {
            badImage = true
            testForm(credentials)
            assertFalse(vm.state.value.capabilities!!.scan)
        }
    }

    @Test fun `null content is not a successful translation or connection`() = runBlocking {
        withTimeout(15000) {
            save(credentials)
            reply = """{"choices":[{"message":{"content":null}}]}"""
            assertTrue(translate() is AiResult.Error)
            vm.openForm(null)
            testForm(credentials)
            assertFalse(vm.state.value.canSave)
        }
    }

    @Test fun `connection and translation failures are actionable and recover without Scanly spending`() = runBlocking {
        withTimeout(15000) {
            save(credentials)
            vm.openForm(null)
            for ((input, expected) in listOf(
                credentials.copy(apiKey = "wrong") to ConnectionFailure.InvalidKey(401),
                credentials.copy(url = credentials.url + "/wrong") to ConnectionFailure.WrongEndpoint,
                credentials.copy(model = "missing") to ConnectionFailure.ModelRejected("missing")
            )) {
                testForm(input)
                assertEquals(expected, vm.state.value.failure)
                assertTrue(vm.state.value.canTest)
                assertFalse(vm.state.value.canSave)
            }
            for ((code, error) in listOf(
                401 to ConnectionFailure.InvalidKey(401), 404 to ConnectionFailure.WrongEndpoint,
                400 to ConnectionFailure.ModelRejected("one"), 429 to ConnectionFailure.RateLimited,
                307 to ConnectionFailure.Redirect,
                200 to ConnectionFailure.MalformedJson, 200 to ConnectionFailure.Timeout("127.0.0.1")
            )) {
                status = code
                reply = if (code == 400) """{"error":{"code":"model_not_found"}}""" else "<html>"
                slow = error is ConnectionFailure.Timeout
                testForm(credentials)
                assertEquals(error, vm.state.value.failure)
                assertEquals(error.message, (translate() as AiResult.Error).message)
                status = 200
                reply = success
                slow = false
                assertEquals(AiResult.Success("Hello"), translate())
            }
        }
    }
}
