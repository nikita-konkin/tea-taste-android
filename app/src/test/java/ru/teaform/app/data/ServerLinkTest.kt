package ru.teaform.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Checks what the app concludes from the fate of its requests. */
class ServerLinkTest {
    private fun concluded(vararg replies: MockResponse, host: String? = null) = runBlocking {
        withTimeout(20_000) {
            MockWebServer().use { server ->
                server.start()
                replies.forEach(server::enqueue)
                val link = ServerLink(host ?: server.hostName)
                val client = OkHttpClient.Builder().eventListenerFactory(link).callTimeout(700, TimeUnit.MILLISECONDS)
                    .retryOnConnectionFailure(false).build()
                repeat(replies.size) { runCatching { TeaApi(server.url("/"), client) { "en" }.isRegistrationOpen() } }
                link.answering.value
            }
        }
    }

    @Test fun `Nothing is known before the first reply`() {
        assertEquals("The link was guessed", null, concluded())
    }

    @Test fun `A reply cannot leave the server silent`() {
        assertEquals("The reply was missed", true, concluded(MockResponse(body = "{}")))
    }

    @Test fun `A refusal cannot pass for silence`() {
        assertEquals("The refusal was missed", true, concluded(MockResponse(code = 401)))
    }

    @Test fun `A gateway page cannot pass for the server`() {
        assertEquals("The gateway was trusted", false, concluded(MockResponse(code = 502)))
    }

    @Test fun `A late reply cannot pass for an answer`() {
        val late = MockResponse.Builder().headersDelay(3, TimeUnit.SECONDS).build()
        assertEquals("The timeout was missed", false, concluded(late))
    }

    @Test fun `A broken connection cannot pass for an answer`() {
        val broken = MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build()
        assertEquals("The break was missed", false, concluded(broken))
    }

    @Test fun `A reply after silence cannot be missed`() {
        assertEquals("The recovery was missed", true, concluded(MockResponse(code = 503), MockResponse(body = "{}")))
    }

    @Test fun `Another host cannot speak for the server`() {
        assertEquals("A stranger was heard", null, concluded(MockResponse(body = "{}"), host = "other.example"))
    }

    @Test fun `An abandoned request cannot pass for silence`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().headersDelay(3, TimeUnit.SECONDS).build())
            val link = ServerLink(server.hostName)
            val client = OkHttpClient.Builder().eventListenerFactory(link).build()
            val request = launch(Dispatchers.IO) { TeaApi(server.url("/"), client) { "en" }.isRegistrationOpen() }
            withContext(Dispatchers.IO) { checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "No request was sent" } }
            request.cancelAndJoin()
            withTimeout(5_000) { while (client.dispatcher.runningCallsCount() > 0) delay(10) }
            assertEquals("The cancellation was blamed on the server", null, link.answering.value)
        }
    }

    @Test fun `An old failure cannot hide a newer answer`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().headersDelay(3, TimeUnit.SECONDS).build())
            server.enqueue(MockResponse(body = "{}"))
            val link = ServerLink(server.hostName)
            val client = OkHttpClient.Builder().eventListenerFactory(link).build()
            val slow = client.newBuilder().callTimeout(900, TimeUnit.MILLISECONDS).build()
            val old = launch(Dispatchers.IO) { runCatching { TeaApi(server.url("/"), slow) { "en" }.isRegistrationOpen() } }
            withContext(Dispatchers.IO) { checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "No request was sent" } }
            TeaApi(server.url("/"), client) { "en" }.isRegistrationOpen()
            old.join()
            assertEquals("The old failure won", true, link.answering.value)
        }
    }

    @Test fun `A body cut in half cannot pass for silence`() {
        val cut = MockResponse.Builder().body("x".repeat(500_000)).onResponseBody(SocketEffect.CloseSocket()).build()
        assertEquals("The answer was forgotten", true, concluded(cut))
    }

    @Test fun `A silent server cannot be forgotten`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            listOf(503, 503, 200).forEach { server.enqueue(MockResponse(code = it, body = "{}")) }
            val link = ServerLink(server.hostName)
            val api = TeaApi(server.url("/"), OkHttpClient.Builder().eventListenerFactory(link).build()) { "en" }
            withTimeoutOrNull(3_000) { link.watch(50) { runCatching { api.isRegistrationOpen() } } }
            assertEquals("The checks did not stop at the first answer", 3, server.requestCount)
        }
    }
}
