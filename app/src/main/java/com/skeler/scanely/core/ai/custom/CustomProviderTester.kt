package com.skeler.scanely.core.ai.custom

import com.skeler.scanely.core.di.ProviderProbe
import com.skeler.scanely.core.network.CustomProviderApi
import com.skeler.scanely.core.network.LenientJson
import com.skeler.scanely.core.network.NetworkObserver
import com.skeler.scanely.core.network.TolerantJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ConnectionTestResult {
    data class Success(val capabilities: KeyCapabilities = KeyCapabilities()) : ConnectionTestResult
    data class Failure(val failure: ConnectionFailure) : ConnectionTestResult
}

sealed interface ModelListResult {
    data class Success(val models: List<ModelOption>) : ModelListResult
    data class Failure(val failure: ConnectionFailure) : ModelListResult
}

/**
 * Tests a key against its provider: whether it answers at all, then what its model can do for each
 * feature. All of it runs on this phone, straight to the provider; nothing passes through Scanly.
 */
@Singleton
class CustomProviderTester @Inject internal constructor(
    @param:ProviderProbe private val api: CustomProviderApi,
    private val networkObserver: NetworkObserver
) {
    /**
     * The provider's chat models for [credentials]' key, best first for a scan. This is also the
     * cheapest proof the key is real: listing models costs nothing on any provider here.
     */
    suspend fun listModels(credentials: ProviderCredentials): ModelListResult = withContext(Dispatchers.IO) {
        val provider = credentials.provider
        val url = provider.modelsUrl ?: return@withContext ModelListResult.Success(emptyList())
        if (credentials.apiKey.isBlank()) return@withContext ModelListResult.Failure(ConnectionFailure.EmptyKey)
        if (!networkObserver.isCurrentlyOnline()) return@withContext ModelListResult.Failure(ConnectionFailure.Offline)

        try {
            fetchModels(provider, url, configOf(credentials, url).headers())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ModelListResult.Failure(ConnectionDiagnosis.fromException(e, EndpointUrl.hostOf(url)))
        }
    }

    private suspend fun fetchModels(provider: KeyProvider, url: String, headers: Map<String, String>): ModelListResult {
        val response = api.get(url, headers)
        val body = if (response.isSuccessful) response.body()?.string() else response.errorBody()?.string()
        if (!response.isSuccessful) {
            return ModelListResult.Failure(ConnectionDiagnosis.fromHttpStatus(response.code(), body, ""))
        }
        val root = try {
            body?.let { LenientJson.parseToJsonElement(it) }
        } catch (_: SerializationException) {
            null
        }
        return root?.let { ModelListResult.Success(ModelCatalog.parse(provider, it)) }
            ?: ModelListResult.Failure(ConnectionFailure.MalformedJson)
    }

    /**
     * Whether the key and model answer (a failure here is the key's or the model's), then what
     * the model can do: read a picture (Scan, Translate) and call a tool from Scanly's server (the
     * Document Agent). A model that answers text but nothing more still passes, with those off.
     */
    suspend fun test(credentials: ProviderCredentials): ConnectionTestResult = withContext(Dispatchers.IO) {
        val protocol = credentials.protocol
        ConnectionDiagnosis.validate(
            credentials.url,
            credentials.apiKey,
            credentials.model,
            protocol,
            credentials.authStyle,
            credentials.customAuthHeader
        )?.let { return@withContext ConnectionTestResult.Failure(it) }

        if (!networkObserver.isCurrentlyOnline()) {
            return@withContext ConnectionTestResult.Failure(ConnectionFailure.Offline)
        }

        val model = credentials.model.trim()
        val url = EndpointUrl.normalize(credentials.url, protocol, model)
            ?: return@withContext ConnectionTestResult.Failure(ConnectionFailure.MalformedUrl(credentials.url.trim()))
        val config = configOf(credentials, url)
        val host = EndpointUrl.hostOf(url)

        val text = probeOnce(url, config, host) { tokens -> ProviderRequest.probe(protocol, model, tokens) }
        when (text) {
            is Probed.Unreachable -> return@withContext ConnectionTestResult.Failure(text.failure)
            is Probed.Answer -> text.failure(
                model,
                protocol
            )?.let { return@withContext ConnectionTestResult.Failure(it) }
        }

        val readsImages = probeOnce(url, config, host) { ProbeRequest.imageProbe(protocol, model, it) }
            .let { it is Probed.Answer && it.failure(model, protocol) == null }
        ConnectionTestResult.Success(
            KeyCapabilities(
                scan = readsImages,
                agent = agentSupport(config, host),
                audio = speechSupport(credentials)
            )
        )
    }

    private suspend fun agentSupport(config: CustomProviderConfig, host: String): AgentSupport {
        val endpoint = AgentEndpoint.from(config) as? AgentEndpoint.Result.Usable ?: return AgentSupport.NOT_PUBLIC
        val dto = endpoint.model
        // The agent's own address and header: for Gemini that is its OpenAI-compatible route.
        val toolConfig = config.copy(url = dto.url)
        val toolProtocol = if (dto.protocol == "anthropic") ProviderProtocol.ANTHROPIC else ProviderProtocol.OPENAI
        val headers = buildMap {
            putAll(dto.headers)
            if (toolProtocol == ProviderProtocol.ANTHROPIC) {
                put("anthropic-version", CustomProviderConfig.ANTHROPIC_VERSION)
            }
        }
        val answer = probeOnce(dto.url, toolConfig, host, headers) { tokens ->
            ProbeRequest.toolProbe(toolProtocol, config.model, tokens)
        }
        val accepted = answer is Probed.Answer && answer.acceptsTools(toolProtocol)
        return if (accepted) AgentSupport.YES else AgentSupport.NO_TOOLS
    }

    /**
     * Half a second of silence to the provider's speech-to-text, sent straight from this phone: the
     * key is the person's and so is the bill (a fraction of a cent). Silence answers 200 with empty
     * text on xAI and Mistral (live, 2026-12-07); a key without audio access is refused.
     */
    private suspend fun speechSupport(credentials: ProviderCredentials): Boolean {
        val speech = credentials.provider.speech ?: return false
        val parts = listOf(
            MultipartBody.Part.createFormData("model", speech.model),
            MultipartBody.Part.createFormData("file", "probe.wav", ProbeRequest.silentWav().toRequestBody(WAV))
        )
        val auth = mapOf("Authorization" to "Bearer ${credentials.apiKey.trim()}")
        return try {
            val response = api.postForm(speech.url, auth, parts)
            if (!response.isSuccessful) {
                response.errorBody()?.close()
                return false
            }
            val root = TolerantJson.parseToJsonElement(response.body()?.string() ?: return false) as? JsonObject
            root != null && "error" !in root && (root["text"] as? JsonPrimitive)?.isString == true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /** One probe, asked again when an OpenAI reasoning model refuses `max_tokens` and names the field it takes. */
    private suspend fun probeOnce(
        url: String,
        config: CustomProviderConfig,
        host: String,
        headers: Map<String, String> = config.headers(),
        body: (completionTokens: Boolean) -> JsonObject
    ): Probed {
        val first = probe(url, headers, body(false), host)
        val again = first is Probed.Answer && first.wantsCompletionTokens &&
            config.protocol != ProviderProtocol.ANTHROPIC
        return if (again) probe(url, headers, body(true), host) else first
    }

    private suspend fun probe(url: String, headers: Map<String, String>, body: JsonObject, host: String): Probed = try {
        val response = api.post(url, headers, body)
        val text = if (response.isSuccessful) response.body()?.string() else response.errorBody()?.string()
        Probed.Answer(response.code(), text)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Probed.Unreachable(ConnectionDiagnosis.fromException(e, host))
    }

    private fun configOf(credentials: ProviderCredentials, url: String) = CustomProviderConfig(
        url = url,
        apiKey = credentials.apiKey.trim(),
        model = credentials.model.trim(),
        protocol = credentials.protocol,
        authStyle = credentials.authStyle,
        customAuthHeader = credentials.customAuthHeader
    )

    private sealed interface Probed {
        data class Unreachable(val failure: ConnectionFailure) : Probed

        data class Answer(val status: Int, val body: String?) : Probed {
            // A valid tool response may have no text.
            fun acceptsTools(protocol: ProviderProtocol): Boolean {
                if (status !in HTTP_OK_RANGE || body.isNullOrBlank()) return false
                val root = try {
                    TolerantJson.parseToJsonElement(body) as? JsonObject ?: return false
                } catch (_: SerializationException) {
                    return false
                }
                if ("error" in root) return false
                if (ProviderResponse.matchesSchema(protocol, root)) return true
                if (protocol == ProviderProtocol.ANTHROPIC) {
                    return (root["content"] as? JsonArray)?.any {
                        (it as? JsonObject)?.get("type") == JsonPrimitive("tool_use")
                    } == true
                }
                val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
                val message = choice?.get("message") as? JsonObject
                return (message?.get("tool_calls") as? JsonArray)?.firstOrNull() is JsonObject
            }

            val wantsCompletionTokens: Boolean
                get() = status == HTTP_BAD_REQUEST && body?.contains("max_completion_tokens") == true

            fun failure(model: String, protocol: ProviderProtocol): ConnectionFailure? = if (status in HTTP_OK_RANGE) {
                ConnectionDiagnosis.fromSuccessBody(body, model, protocol)
            } else {
                ConnectionDiagnosis.fromHttpStatus(status, body, model)
            }
        }
    }

    private companion object {
        const val HTTP_BAD_REQUEST = 400
        val WAV = "audio/wav".toMediaType()
        val HTTP_OK_RANGE = 200..299
    }
}
