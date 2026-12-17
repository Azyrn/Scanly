package com.skeler.scanely.core.ai.custom

import com.skeler.scanely.core.ai.AiFeature
import com.skeler.scanely.core.ai.OwnKeySlot
import com.skeler.scanely.core.billing.ProEntitlementGate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

internal data class CustomProviderConfig(
    val url: String,
    val apiKey: String,
    val model: String,
    val protocol: ProviderProtocol = ProviderProtocol.DEFAULT,
    val authStyle: AuthStyle = AuthStyle.DEFAULT,
    val customAuthHeader: String = "",
    val provider: KeyProvider = KeyProvider.CUSTOM
) {
    /** The provider's name for a preset, else the host the key was typed for. */
    fun providerName(): String = if (provider.isCustom) EndpointUrl.hostOf(url).ifBlank { url } else provider.label

    fun headers(): Map<String, String> = buildMap {
        putAll(authStyle.headersFor(apiKey, customAuthHeader))
        // Anthropic rejects native requests without this header.
        if (protocol == ProviderProtocol.ANTHROPIC) put("anthropic-version", ANTHROPIC_VERSION)
    }

    companion object {
        const val ANTHROPIC_VERSION = "2023-06-01"
    }
}

/** Where an AI request that may use the user's own endpoint goes. */
internal sealed interface EndpointChoice {
    data class Own(val config: CustomProviderConfig) : EndpointChoice
    data object Scanly : EndpointChoice

    /**
     * The user switched their own endpoint on, but Pro, which it needs, was not confirmed. Neither
     * route: Scanly would spend credits the user did not choose to spend.
     */
    data object NeedsPro : EndpointChoice
    data object NeedsConsent : EndpointChoice
    data object NeedsConfiguration : EndpointChoice
}

@Singleton
internal class CustomProviderResolver @Inject constructor(
    private val settings: EndpointSettings,
    private val proEntitlementGate: ProEntitlementGate
) {
    /**
     * Whether [feature]'s row names a key that is switched on, for copy about what it costs.
     *
     * Deliberately not the Pro check [choose] makes: a flow that blocks on the server answering would
     * leave the copy blank on every cold start. What gets *routed* is still decided by [choose] alone.
     */
    fun usesOwnKey(feature: AiFeature): Flow<Boolean> = settings.keys.map { it.activeFor(feature.slot) != null }

    suspend fun resolve(feature: AiFeature): CustomProviderConfig? = (choose(feature) as? EndpointChoice.Own)?.config

    /**
     * Where [feature] runs: the key its row names, or Scanly credits when the row names none or that
     * key is switched off (the settings screen says which). A key whose Pro is unconfirmed refuses
     * instead of spending credits the user did not choose to spend.
     */
    suspend fun choose(feature: AiFeature): EndpointChoice {
        val own = settings.keys.first()
        val assigned = own.key(own.assignments[feature.slot])
        if (assigned == null || !assigned.enabled) return EndpointChoice.Scanly
        val credentials = assigned.credentials
        if (!credentials.isComplete || !assigned.capabilities.covers(feature.slot)) {
            return EndpointChoice.NeedsConfiguration
        }
        if (!proEntitlementGate.awaitPro()) return EndpointChoice.NeedsPro
        // The account, assignment or consent may change while the Pro check waits.
        if (settings.keys.first().activeFor(feature.slot) != assigned) return EndpointChoice.NeedsConfiguration
        if (feature.slot != OwnKeySlot.SCAN_TRANSLATE && assigned.serverConsent[feature.slot] != true) {
            return EndpointChoice.NeedsConsent
        }
        return ownChoice(credentials)
    }

    private fun ownChoice(credentials: ProviderCredentials): EndpointChoice {
        val model = credentials.model.trim()
        val url = EndpointUrl.normalize(credentials.url, credentials.protocol, model)
            ?: return EndpointChoice.NeedsConfiguration
        return EndpointChoice.Own(
            CustomProviderConfig(
                url,
                credentials.apiKey.trim(),
                model,
                credentials.protocol,
                credentials.authStyle,
                credentials.customAuthHeader,
                credentials.provider
            )
        )
    }
}

/** Whether a key with these capabilities can serve [slot]. */
internal fun KeyCapabilities.covers(slot: OwnKeySlot): Boolean = when (slot) {
    OwnKeySlot.SCAN_TRANSLATE -> scan
    OwnKeySlot.AGENT -> agent == AgentSupport.YES
    OwnKeySlot.AUDIO -> audio
}
