package ru.teaform.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.logging.Level
import java.util.logging.Logger

/** Checks that only the phone that started a VK sign-in can finish it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class VkSignInTest {
    @get:Rule val files = TemporaryFolder()
    private val server = MockWebServer()
    private lateinit var db: TeaDatabase

    @Before fun open() {
        Logger.getLogger(MockWebServer::class.java.name).level = Level.OFF
        server.start()
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), TeaDatabase::class.java).build()
    }

    @After fun close() {
        db.close()
        server.close()
    }

    @Test fun `VK sign-in sends the key behind the challenge it started with`() = runBlocking {
        withTimeout(30_000) {
            val accounts = accounts()
            val challenge = accounts.vkStartUrl().toHttpUrl().queryParameter("challenge")
            reply()
            accounts.signInWithVkCode("c0de")
            assertEquals(challenge, digest(sentVerifier()))
        }
    }

    @Test fun `VK sign-in survives the app closing while the browser is open`() = runBlocking {
        withTimeout(30_000) {
            val challenge = accounts().vkStartUrl().toHttpUrl().queryParameter("challenge")
            reply()
            accounts().signInWithVkCode("c0de")
            assertEquals(challenge, digest(sentVerifier()))
        }
    }

    @Test fun `A VK code this phone did not ask for cannot reach the server`() = runBlocking {
        withTimeout(30_000) {
            val outcome = runCatching { accounts().signInWithVkCode("stranger") }
            assertEquals(true to 0, outcome.isFailure to server.requestCount)
        }
    }

    @Test fun `A second VK code cannot reuse the key of the first`() = runBlocking {
        withTimeout(30_000) {
            val accounts = accounts()
            accounts.vkStartUrl()
            reply()
            accounts.signInWithVkCode("c0de")
            val failure = runCatching { accounts.signInWithVkCode("again") }.exceptionOrNull()
            assertEquals("vk_failed", failure?.message)
        }
    }

    private fun accounts() = AccountRepository(
        server.url("/"), OkHttpClient(), { "en" }, MemoryLogin(), SessionStore(db), VkAttempt(files.root.resolve("vk")),
    )

    private fun reply() {
        server.enqueue(MockResponse.Builder().addHeader("Set-Cookie", "jwt=vk; Max-Age=120; Path=/; HttpOnly").body("""{"ok":true}""").build())
        server.enqueue(MockResponse(body = """{"data":{"_id":"mei","email":"mei@example.com"}}"""))
    }

    private fun sentVerifier() = format.parseToJsonElement(
        checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)?.body).utf8(),
    ).jsonObject.getValue("verifier").jsonPrimitive.content

    private fun digest(verifier: String) = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
}
