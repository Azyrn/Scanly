package com.skeler.scanely.core.ai.custom

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Builds the request body each protocol expects.
 *
 * JSON is assembled directly rather than through typed DTOs because the three shapes share almost
 * nothing, and a sealed hierarchy covering all of them would be more scaffolding than the
 * difference deserves.
 */
internal object ProviderRequest {

    private const val PROBE_TEXT = "ping"
    private const val PROBE_MAX_TOKENS = 1
    private const val SCAN_MAX_TOKENS = 8192

    /**
     * The smallest request that still exercises the key, the path, and the model.
     *
     * [completionTokens] names the output limit `max_completion_tokens`: OpenAI's reasoning models
     * refuse `max_tokens`, which most other OpenAI-compatible servers still expect.
     */
    fun probe(
        protocol: ProviderProtocol,
        model: String,
        completionTokens: Boolean = false
    ): JsonObject = when (protocol) {
        ProviderProtocol.OPENAI -> buildJsonObject {
            put("model", model)
            putJsonArray("messages") {
                add(
                    buildJsonObject {
                        put("role", "user")
                        put("content", PROBE_TEXT)
                    }
                )
            }
            put(if (completionTokens) "max_completion_tokens" else "max_tokens", PROBE_MAX_TOKENS)
            put("stream", false)
        }
        ProviderProtocol.ANTHROPIC -> buildJsonObject {
            put("model", model)
            put("max_tokens", PROBE_MAX_TOKENS)
            putJsonArray("messages") {
                add(
                    buildJsonObject {
                        put("role", "user")
                        put("content", PROBE_TEXT)
                    }
                )
            }
        }
        // The model is already in the URL for Gemini, so it is absent from the body by design.
        ProviderProtocol.GEMINI -> buildJsonObject {
            putJsonArray("contents") {
                add(
                    buildJsonObject {
                        put("role", "user")
                        putJsonArray("parts") { add(buildJsonObject { put("text", PROBE_TEXT) }) }
                    }
                )
            }
        }
    }

    fun completion(
        protocol: ProviderProtocol,
        model: String,
        systemInstruction: String,
        prompt: String,
        imagesBase64: List<String>
    ): JsonObject = when (protocol) {
        ProviderProtocol.OPENAI -> openAiCompletion(model, systemInstruction, prompt, imagesBase64)
        ProviderProtocol.ANTHROPIC -> anthropicCompletion(model, systemInstruction, prompt, imagesBase64)
        ProviderProtocol.GEMINI -> geminiCompletion(systemInstruction, prompt, imagesBase64)
    }

    private fun openAiCompletion(model: String, systemInstruction: String, prompt: String, images: List<String>) =
        buildJsonObject {
            put("model", model)
            put("temperature", 1.0)
            put("stream", false)
            putJsonArray("messages") {
                add(
                    buildJsonObject {
                        put("role", "system")
                        put("content", systemInstruction)
                    }
                )
                add(
                    buildJsonObject {
                        put("role", "user")
                        put("content", openAiContent(prompt, images))
                    }
                )
            }
        }

    private fun anthropicCompletion(model: String, systemInstruction: String, prompt: String, images: List<String>) =
        buildJsonObject {
            put("model", model)
            put("max_tokens", SCAN_MAX_TOKENS)
            put("system", systemInstruction)
            putJsonArray("messages") {
                add(
                    buildJsonObject {
                        put("role", "user")
                        put("content", anthropicContent(prompt, images))
                    }
                )
            }
        }

    private fun geminiCompletion(systemInstruction: String, prompt: String, images: List<String>) =
        buildJsonObject {
            putJsonObject("systemInstruction") {
                putJsonArray("parts") { add(buildJsonObject { put("text", systemInstruction) }) }
            }
            putJsonArray("contents") {
                add(
                    buildJsonObject {
                        put("role", "user")
                        put("parts", geminiParts(prompt, images))
                    }
                )
            }
        }

    private fun openAiContent(prompt: String, images: List<String>): JsonArray = buildJsonArray {
        add(
            buildJsonObject {
                put("type", "text")
                put("text", prompt)
            }
        )
        images.forEach { image ->
            add(
                buildJsonObject {
                    put("type", "image_url")
                    putJsonObject("image_url") { put("url", "data:image/jpeg;base64,$image") }
                }
            )
        }
    }

    private fun anthropicContent(prompt: String, images: List<String>): JsonArray = buildJsonArray {
        add(
            buildJsonObject {
                put("type", "text")
                put("text", prompt)
            }
        )
        images.forEach { image ->
            add(
                buildJsonObject {
                    put("type", "image")
                    putJsonObject("source") {
                        put("type", "base64")
                        put("media_type", "image/jpeg")
                        put("data", image)
                    }
                }
            )
        }
    }

    private fun geminiParts(prompt: String, images: List<String>): JsonArray = buildJsonArray {
        add(buildJsonObject { put("text", prompt) })
        images.forEach { image ->
            add(
                buildJsonObject {
                    putJsonObject("inline_data") {
                        put("mime_type", "image/jpeg")
                        put("data", image)
                    }
                }
            )
        }
    }
}

/** Pulls the generated text out of whichever envelope came back. */
internal object ProviderResponse {

    private fun JsonObject.text(name: String): String? =
        (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content

    fun extractText(protocol: ProviderProtocol, root: JsonObject): String? = when (protocol) {
        ProviderProtocol.OPENAI -> {
            val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
            val message = choice?.get("message") as? JsonObject
            message?.text("content")
                ?: (choice?.get("delta") as? JsonObject)?.text("content")
        }
        ProviderProtocol.ANTHROPIC -> (root["content"] as? JsonArray)
            ?.filterIsInstance<JsonObject>()
            ?.filter { (it["type"] as? JsonPrimitive)?.content == "text" }
            ?.mapNotNull { it.text("text") }
            ?.joinToString("")
        ProviderProtocol.GEMINI -> {
            val candidate = (root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
            (candidate?.get("content") as? JsonObject)
                ?.let { it["parts"] as? JsonArray }
                ?.filterIsInstance<JsonObject>()
                // Thinking models emit reasoning parts that are not the transcription.
                ?.filter { (it["thought"] as? JsonPrimitive)?.content != "true" }
                ?.mapNotNull { it.text("text") }
                ?.joinToString("")
        }
    }

    /** True when the model stopped at its output limit rather than finishing: what it wrote is incomplete. */
    fun wasCutOff(protocol: ProviderProtocol, root: JsonObject): Boolean = when (protocol) {
        ProviderProtocol.OPENAI ->
            (((root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("finish_reason") as? JsonPrimitive)
                ?.content == "length"
        ProviderProtocol.ANTHROPIC -> (root["stop_reason"] as? JsonPrimitive)?.content == "max_tokens"
        ProviderProtocol.GEMINI ->
            (((root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("finishReason") as? JsonPrimitive)
                ?.content == "MAX_TOKENS"
    }

    fun matchesSchema(protocol: ProviderProtocol, root: JsonObject): Boolean =
        !extractText(protocol, root).isNullOrBlank()
}
