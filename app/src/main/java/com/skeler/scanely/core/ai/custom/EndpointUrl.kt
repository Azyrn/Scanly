package com.skeler.scanely.core.ai.custom

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Retrofit resolves a scheme-less `@Url` against its base URL, so an endpoint typed as
 * "my-host/v1/chat/completions" would POST the user's key to the base host instead. Only an
 * absolute http(s) URL may ever reach the client — that is the one rule here that is not a
 * convenience.
 */
internal object EndpointUrl {

    /**
     * Null when [raw] cannot be made into an absolute https URL. Keys only ever travel over TLS.
     *
     * [model] is only consulted for [ProviderProtocol.GEMINI], whose native API addresses the
     * model in the path rather than the body.
     */
    fun normalize(
        raw: String,
        protocol: ProviderProtocol = ProviderProtocol.DEFAULT,
        model: String = ""
    ): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null

        val url = parseUrl(trimmed) ?: return null
        return when (protocol) {
            ProviderProtocol.OPENAI -> v1Url(url, "chat/completions")
            ProviderProtocol.ANTHROPIC -> v1Url(url, "messages")
            ProviderProtocol.GEMINI -> geminiUrl(url, model)
        }.toString()
    }

    private fun parseUrl(trimmed: String): HttpUrl? {
        val absolute = if (HAS_SCHEME.containsMatchIn(trimmed)) trimmed else "https://$trimmed"
        val url = absolute.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null) return null

        return url
    }

    private fun v1Url(url: HttpUrl, route: String): HttpUrl {
        val path = url.encodedPath.trimEnd('/')
        return if (path.endsWith("/v1")) url.newBuilder().encodedPath("$path/$route").build() else url
    }

    private val geminiSuffix = Regex("/(v1beta|v1)(?:/models(?:/[^/]+:generateContent)?)?$")

    private fun geminiUrl(url: HttpUrl, model: String): HttpUrl {
        if (model.isBlank()) return url
        val path = url.encodedPath.trimEnd('/')
        val suffix = geminiSuffix.find(path)
        val base = path.removeSuffix(suffix?.value.orEmpty())
        val version = suffix?.groupValues?.get(1) ?: "v1beta"
        return url.newBuilder().encodedPath("$base/$version/models").addPathSegment("$model:generateContent").build()
    }

    fun geminiAssistantUrl(url: HttpUrl): String {
        val path = url.encodedPath.trimEnd('/')
        val base = path.replace(geminiSuffix, "")
        return url.newBuilder().encodedPath("$base/v1beta/openai/chat/completions").build().toString()
    }

    fun isPlainHttp(raw: String): Boolean = raw.trim().startsWith("http://", ignoreCase = true)

    fun hostOf(url: String): String = url.toHttpUrlOrNull()?.host.orEmpty()

    /** Cloudflare Workers AI bakes the account id into the path, so the URL alone identifies it. */
    fun looksLikeCloudflare(raw: String): Boolean =
        raw.contains("api.cloudflare.com", ignoreCase = true)

    fun looksLocal(raw: String): Boolean {
        val value = raw.trim()
        val absolute = if (HAS_SCHEME.containsMatchIn(value)) value else "http://$value"
        val host = absolute.toHttpUrlOrNull()?.host?.trimEnd('.') ?: return false
        if (host == "localhost" || LOCAL_SUFFIXES.any(host::endsWith)) return true
        if (':' in host) return host == "::" || host == "::1" || LOCAL_IPV6_PREFIXES.any(host::startsWith)
        return PRIVATE_IP.matches(host)
    }

    private val HAS_SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")

    private val LOCAL_SUFFIXES = listOf(".localhost", ".local", ".internal")
    private val LOCAL_IPV6_PREFIXES = listOf("fc", "fd", "fe8", "fe9", "fea", "feb")
    private val PRIVATE_IP = Regex(
        "^(127\\.\\d+\\.\\d+\\.\\d+" +
            "|10\\.\\d+\\.\\d+\\.\\d+" +
            "|169\\.254\\.\\d+\\.\\d+" +
            "|192\\.168\\.\\d+\\.\\d+" +
            "|172\\.(1[6-9]|2\\d|3[01])\\.\\d+\\.\\d+)$"
    )
}
