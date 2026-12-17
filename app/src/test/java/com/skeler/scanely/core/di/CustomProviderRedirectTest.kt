package com.skeler.scanely.core.di

import com.skeler.scanely.core.ai.custom.AuthStyle
import com.skeler.scanely.core.network.BackendAuthInterceptor
import com.sun.net.httpserver.HttpServer
import dagger.Lazy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import okhttp3.Interceptor
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.mock
import retrofit2.HttpException
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

class CustomProviderRedirectTest {
    private val seen = ConcurrentHashMap.newKeySet<String>()

    private fun server(name: String, answer: (com.sun.net.httpserver.HttpExchange) -> Unit) =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                seen.add(name + exchange.requestURI.path)
                answer(exchange)
            }
            start()
        }

    private val ok: (com.sun.net.httpserver.HttpExchange) -> Unit = { exchange ->
        val body = "{}".toByteArray()
        exchange.sendResponseHeaders(200, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }
    private val elsewhere = server("other", ok)
    private val endpoint = server("endpoint") { exchange ->
        if (exchange.requestURI.path == "/v1/final") return@server ok(exchange)
        val target = if (exchange.requestURI.path == "/v1/away") {
            "http://127.0.0.1:${elsewhere.address.port}/v1/final"
        } else {
            "/v1/final"
        }
        exchange.responseHeaders.add("Location", target)
        exchange.sendResponseHeaders(307, -1)
        exchange.close()
    }

    @After fun tearDown() {
        endpoint.stop(0)
        elsewhere.stop(0)
    }

    private val api = CustomProviderModule.provideCustomProviderApi(Lazy { OkHttpClient() })
    private fun url(path: String) = "http://127.0.0.1:${endpoint.address.port}$path"

    @Test fun `a redirect never makes a second request even within the same origin`() = runBlocking {
        for (path in listOf("/v1/away", "/v1/here")) {
            for (style in AuthStyle.entries) {
                seen.clear()
                val response = api.post(url(path), style.headersFor(KEY, "X-Gateway-Token"), JsonObject(emptyMap()))
                assertEquals(style.name, 307, response.code())
                assertEquals(setOf("endpoint$path"), seen)
            }
        }
    }

    @Test fun `a transcription with a provider key stops at the first Scanly response`() = runBlocking {
        val auth = mock(BackendAuthInterceptor::class.java) {
            val chain = it.getArgument<Interceptor.Chain>(0)
            chain.proceed(chain.request().newBuilder().url(url("/v1/away")).build())
        }
        val backend = GenerativeAiModule.provideScanlyApi(Lazy { OkHttpClient() }, auth)
        val result = runCatching {
            backend.transcribe(
                MultipartBody.Part.createFormData("file", "audio"),
                listOf(MultipartBody.Part.createFormData("ownKey", "fixture")),
                "test"
            ).close()
        }
        assertEquals(307, (result.exceptionOrNull() as? HttpException)?.code())
        assertEquals(setOf("endpoint/v1/away"), seen)
    }

    private companion object {
        const val KEY = "sk-secret-123"
    }
}
