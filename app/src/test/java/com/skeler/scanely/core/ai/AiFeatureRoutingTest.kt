package com.skeler.scanely.core.ai

import com.skeler.scanely.core.ai.custom.AgentSupport
import com.skeler.scanely.core.ai.custom.CustomProviderConfig
import com.skeler.scanely.core.ai.custom.KeyCapabilities
import com.skeler.scanely.core.ai.custom.KeyProvider
import com.skeler.scanely.core.ai.custom.OwnSttDto
import com.skeler.scanely.core.ai.custom.SpeechApi
import com.skeler.scanely.core.ai.custom.covers
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the bug class that produced three separate defects at once: an AI feature that quietly
 * ignores the user's own endpoint.
 *
 * None of the three was visible in review. Extraction and page ranges were dropped because a custom
 * scan called a method that took neither; translation went to the backend because nobody wrote the
 * `if`; design skipped the resolver on purpose but said so only in a comment. An omission has no
 * shape, so nothing catches it by reading.
 *
 * This does, by refusing to let the service's public surface and [AiFeature] drift apart. A fifth
 * entry point fails [everyPublicEntryPointIsAccountedFor] until it is either annotated — which
 * forces a routing decision — or listed below as a deliberate non-feature, which forces someone to
 * write down why.
 */
class AiFeatureRoutingTest {

    /**
     * Public members that are not AI features. Anything added here should be a genuine utility;
     * an actual feature parked here to silence the test is the failure this test exists to catch.
     */
    private val notFeatures = setOf(
        // Reads the setting rather than acting on it: the paywall asks before offering an upgrade.
        "usesCustomProvider"
    )

    private fun publicApi(): List<Method> = GenerativeAiService::class.java.declaredMethods
        .filter { Modifier.isPublic(it.modifiers) }
        .filterNot { it.isSynthetic || it.isBridge }
        // Kotlin emits `name$default` bridges for default arguments and `access$x` for private
        // members reached from a lambda. Neither is part of the surface a caller sees.
        .filterNot { it.name.contains('$') }

    @Test
    fun everyPublicEntryPointIsAccountedFor() {
        val unaccounted = publicApi()
            .filter { it.getAnnotation(AiEntryPoint::class.java) == null }
            .map { it.name }
            .toSet() - notFeatures

        assertEquals(
            "These are public on GenerativeAiService but declare no AiFeature. Annotate each with " +
                "@AiEntryPoint — which is where you decide whether it runs on the user's own " +
                "endpoint — or add it to `notFeatures` with a reason.",
            emptySet<String>(),
            unaccounted
        )
    }

    @Test
    fun everyFeatureHasExactlyOneEntryPoint() {
        val covered = publicApi()
            .mapNotNull { it.getAnnotation(AiEntryPoint::class.java)?.feature }

        assertEquals(
            "Every AiFeature needs an entry point, and no two may share one.",
            AiFeature.entries.toSet(),
            covered.toSet()
        )
        assertEquals(AiFeature.entries.size, covered.size)
    }

    /**
     * The promise on the custom-endpoint settings screen, as a test. Translation used to break it:
     * it reserved and settled quota pages on `/v1/translate` while the screen said it would not.
     */
    @Test
    fun scanTranslateAndBuildDocumentsRunOnTheUsersOwnModel() {
        val onEndpoint = AiFeature.entries
            .filter { it.routing.usesCustomEndpoint }
            .map { it.label }

        assertEquals(
            "\"What each feature uses\" offers a key for scans, translation and text fixes, Document Agent and " +
                "Audio to Text. Change those rows before changing this list.",
            listOf(AiFeature.SCAN.label, AiFeature.TRANSLATE.label, AiFeature.FIX_TEXT.label, AiFeature.DESIGN.label, AiFeature.TRANSCRIBE.label),
            onEndpoint
        )
    }

    @Test
    fun buildDocumentsRunsOnTheUsersModelThroughScanlysAgent() {
        assertEquals(CustomRouting.YOUR_MODEL_ON_SCANLYS_AGENT, AiFeature.DESIGN.routing)
        assertEquals(CustomRouting.YOUR_KEY_ON_SCANLYS_SERVER, AiFeature.TRANSCRIBE.routing)
    }

    /**
     * "What this key runs" has one row per slot. A feature in the wrong slot would run on a key
     * that was never checked for what it needs: a scan on a model that cannot read pictures.
     */
    @Test
    fun everyFeatureSitsInTheSlotItsKeyIsCheckedFor() {
        assertEquals(
            mapOf(
                AiFeature.SCAN to OwnKeySlot.SCAN_TRANSLATE,
                AiFeature.TRANSLATE to OwnKeySlot.SCAN_TRANSLATE,
                AiFeature.FIX_TEXT to OwnKeySlot.SCAN_TRANSLATE,
                AiFeature.DESIGN to OwnKeySlot.AGENT,
                AiFeature.TRANSCRIBE to OwnKeySlot.AUDIO
            ),
            AiFeature.entries.associateWith { it.slot }
        )
        assertEquals(OwnKeySlot.entries.toSet(), AiFeature.entries.map { it.slot }.toSet())
    }

    @Test
    fun aKeyServesOnlyTheSlotsItsCheckProved() {
        val none = KeyCapabilities()
        assertTrue(OwnKeySlot.entries.none { none.covers(it) })

        val scanOnly = KeyCapabilities(scan = true, agent = AgentSupport.NOT_PUBLIC)
        assertEquals(setOf(OwnKeySlot.SCAN_TRANSLATE), OwnKeySlot.entries.filter { scanOnly.covers(it) }.toSet())

        val agent = KeyCapabilities(scan = false, agent = AgentSupport.YES)
        assertEquals(setOf(OwnKeySlot.AGENT), OwnKeySlot.entries.filter { agent.covers(it) }.toSet())
        assertTrue(!KeyCapabilities(agent = AgentSupport.NO_TOOLS).covers(OwnKeySlot.AGENT))

        val audio = KeyCapabilities(audio = true)
        assertEquals(setOf(OwnKeySlot.AUDIO), OwnKeySlot.entries.filter { audio.covers(it) }.toSet())
    }

    /**
     * Audio to Text on a key goes to the provider's speech-to-text through Scanly's server. Only the
     * providers whose answer worker/src/own-stt.ts reads have one, each with a model the docs give
     * word timestamps for, at an https address the Worker will call.
     */
    @Test
    fun onlyProvidersWithReadableSpeechToTextOfferAudio() {
        val withSpeech = KeyProvider.entries.filter { it.speech != null }.toSet()
        assertEquals(setOf(KeyProvider.XAI, KeyProvider.OPENAI, KeyProvider.GROQ, KeyProvider.MISTRAL), withSpeech)
        withSpeech.forEach { provider ->
            val speech = provider.speech!!
            assertTrue(provider.name, speech.url.startsWith("https://"))
            assertTrue(provider.name, speech.api in setOf(SpeechApi.XAI, SpeechApi.WHISPER, SpeechApi.MISTRAL))
        }
        assertEquals("whisper-1", KeyProvider.OPENAI.speech?.model)
        assertEquals("https://api.x.ai/v1/stt", KeyProvider.XAI.speech?.url)

        val config = CustomProviderConfig("https://api.x.ai/v1/chat/completions", "xai-k", "grok", provider = KeyProvider.XAI)
        assertEquals(OwnSttDto("xai", "https://api.x.ai/v1/stt", "grok-voice-transcribe-2.0", "xai-k"), OwnSttDto.from(config))
        assertEquals(null, OwnSttDto.from(config.copy(provider = KeyProvider.ANTHROPIC)))
    }

    @Test
    fun customRoutingKnowsWhichModesUseTheEndpoint() {
        assertTrue(CustomRouting.ON_YOUR_ENDPOINT.usesCustomEndpoint)
        assertTrue(!CustomRouting.SCANLY_ONLY.usesCustomEndpoint)
    }
}
