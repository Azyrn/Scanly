package com.skeler.scanely.core.ai

/**
 * Every AI feature, and where each one runs when the user has configured their own endpoint.
 *
 * Declared as data rather than decided inside each method of [GenerativeAiService], where a missing
 * `if` is invisible: decided per method, three of four features got it wrong. A custom scan dropped
 * extraction and page ranges, translation went to the backend and billed quota Settings promises it
 * would not, and design never consulted the setting at all.
 *
 * Taken by [GenerativeAiService.route] and pinned by `AiFeatureRoutingTest`, which fails when an
 * entry point exists that no entry in this enum covers, so a new feature has to answer the question.
 */
enum class AiFeature(val label: String, val routing: CustomRouting, val slot: OwnKeySlot) {
    SCAN("AI Scan", CustomRouting.ON_YOUR_ENDPOINT, OwnKeySlot.SCAN_TRANSLATE),
    TRANSLATE("Translate", CustomRouting.ON_YOUR_ENDPOINT, OwnKeySlot.SCAN_TRANSLATE),
    FIX_TEXT("Fix broken text", CustomRouting.ON_YOUR_ENDPOINT, OwnKeySlot.SCAN_TRANSLATE),

    /**
     * With a custom endpoint, the document assistant answers on the user's own model: the turn runs
     * on Scanly's agent server, whose proxy calls their endpoint with their key and holds no key of
     * Scanly's, so it bills no credits. Never Scanly's model or designer instead (`AgentTurns`).
     */
    DESIGN("Document Agent", CustomRouting.YOUR_MODEL_ON_SCANLYS_AGENT, OwnKeySlot.AGENT),

    /**
     * Speech to text, on a key whose provider has speech-to-text Scanly reads (xAI, OpenAI, Groq,
     * Mistral): Scanly's server calls it with the key, so transcript.ts lays the transcript out
     * exactly as on Scanly credits, and bills no credits.
     */
    TRANSCRIBE("Audio to Text", CustomRouting.YOUR_KEY_ON_SCANLYS_SERVER, OwnKeySlot.AUDIO)
}

/**
 * The rows of "What each feature uses": features that need the same thing from a key share one.
 * Scan and Translate both run on the phone against a model that must read pictures.
 */
enum class OwnKeySlot { SCAN_TRANSLATE, AGENT, AUDIO }

enum class CustomRouting {
    /** The request goes straight from the device to the user's provider. No Scanly quota. */
    ON_YOUR_ENDPOINT,

    /**
     * The user's model, called by Scanly's agent server with their key (it must be reachable from the
     * internet). No Scanly quota, but Scanly's server runs it, so its feature switch still applies.
     */
    YOUR_MODEL_ON_SCANLYS_AGENT,

    /**
     * The user's key, sent with the request to Scanly's server, which calls their provider with it
     * and keeps it no longer than the request. No Scanly credits, and Scanly's own switch for the
     * feature does not apply: nothing of Scanly's is spent.
     */
    YOUR_KEY_ON_SCANLYS_SERVER,

    /** Always Scanly's backend, whatever the user configured. */
    SCANLY_ONLY;

    val usesCustomEndpoint: Boolean get() = this != SCANLY_ONLY
}

/**
 * Marks a public entry point on [GenerativeAiService] as one whole AI feature.
 *
 * Read by `AiFeatureRoutingTest` rather than at runtime: the test enumerates the service's public
 * surface and fails on anything that is neither annotated nor listed as a deliberate non-feature.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class AiEntryPoint(val feature: AiFeature)
