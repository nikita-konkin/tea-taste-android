package ru.teaform.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.ConnectException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

interface RealApi

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@Category(RealApi::class)
class RealApiTest {
    private lateinit var db: TeaDatabase
    private lateinit var store: SessionStore
    private lateinit var repository: AccountRepository
    private val offline = AtomicBoolean(false)
    private val id = UUID.randomUUID().toString()
    private val owner get() = phoneLogin.account!!.id

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), TeaDatabase::class.java).build()
        store = SessionStore(db)
        val connection = http.newBuilder().addInterceptor { chain ->
            if (offline.get()) throw ConnectException("offline")
            chain.proceed(chain.request())
        }.build()
        repository = AccountRepository(base, connection, { "en" }, MemoryLogin(phoneLogin), store, vk())
    }

    @After fun close() = db.close()

    private fun vk() = VkAttempt(File.createTempFile("vk-attempt", null))

    @Test fun `An offline tasting appears through the site endpoints with its descriptors`() = scenario {
        val content = tea("Mountain oolong").copy(brewings = listOf(
            Brewing(0, aromas = listOf(Aroma(1, "Цветочный"))),
            Brewing(1, description = "Round", brewingRating = 8, brewingTime = "0:0:37",
                aromas = listOf(Aroma(1, "Цветочный", "Жасмин")),
                tastes = listOf(Taste(1, "Фруктовый", "Персик"))),
        ))
        offline.set(true)
        store.save(owner, id, content)
        val waiting = repository.sync()
        val before = site.rows("my-form/$id")
        offline.set(false)
        repository.sync()
        val result = listOf(
            site.rows("my-form/$id").single().value("nameRU"),
            site.rows("my-brewings/$id").first { it.value("brewingCount") == "1" }.value("brewingTime"),
            site.rows("my-aromas/$id").first { it.value("brewingCount") == "0" }.value("aromaStage1"),
            site.rows("my-aromas/$id").first { it.value("brewingCount") == "1" }.value("aromaStage2"),
            site.rows("my-tastes/$id").single().value("tasteStage2"),
        )
        assertEquals(Triple(SyncResult.RETRY, 0, listOf("Mountain oolong", "0:0:37", "Цветочный", "Жасмин", "Персик")),
            Triple(waiting, before.size, result))
    }

    @Test fun `Site header and brewing edits reach the phone`() = scenario {
        siteCreate("Silver needle")
        repository.sync()
        siteEdit("Silver pearls")
        site.call("POST", "my-brewings/$id/brew/1", """{"brewingTime":"0:0:42","publicAccess":false}""")
        site.call("POST", "my-aromas/$id/brew/1/aroma/1", """{"aromaStage1":"Цветочный","publicAccess":false}""")
        site.call("POST", "my-tastes/$id/brew/1/taste/1", """{"tasteStage1":"Фруктовый","publicAccess":false}""")
        repository.sync()
        assertEquals(tea("Silver pearls").copy(brewings = listOf(Brewing(1, brewingTime = "0:0:42",
            aromas = listOf(Aroma(1, "Цветочный")), tastes = listOf(Taste(1, "Фруктовый"))))), store.row(owner, id)?.content())
    }

    @Test fun `A phone edit reaches the site`() = scenario {
        siteCreate("Before")
        repository.sync()
        store.save(owner, id, tea("After"))
        repository.sync()
        assertEquals("After", site.rows("my-form/$id").single().value("nameRU"))
    }

    @Test fun `Deleting a tasting on the phone removes it from the site`() = scenario {
        siteCreate("Delete from phone")
        repository.sync()
        store.save(owner, id, null)
        repository.sync()
        assertEquals(emptyList<JsonObject>(), site.rows("my-form/$id"))
    }

    @Test fun `Deleting a tasting on the site removes it from the phone`() = scenario {
        siteCreate("Delete from site")
        repository.sync()
        siteDelete()
        repository.sync()
        assertEquals(null, store.row(owner, id)?.content())
    }

    @Test fun `Concurrent edits retain both versions and keeping mine replaces the site edit`() =
        editConflict(keepMine = true)

    @Test fun `Concurrent edits retain both versions and keeping the site edit leaves the site revision untouched`() =
        editConflict(keepMine = false)

    @Test fun `Keeping my edits against a site deletion recreates the tasting`() = deletedConflict(keepMine = true)

    @Test fun `Keeping a site deletion drops the draft without recreating the tasting`() = deletedConflict(keepMine = false)

    @Test fun `A remotely revoked cookie pauses sync and preserves the draft`() = scenario {
        val credentials = signUp()
        val storage = MemoryLogin()
        val accountRepository = AccountRepository(base, http, { "en" }, storage, store, vk())
        val owner = accountRepository.signIn(credentials, password).id
        store.save(owner, id, tea("Still on the phone"))
        val revoked = http.newBuilder().cookieJar(JwtJar(base, storage.read().cookie)).build()
        TeaApi(base, revoked) { "en" }.signOut()
        val result = accountRepository.sync()
        assertEquals(Triple(SyncResult.AUTH_REQUIRED, false, tea("Still on the phone")),
            Triple(result, accountRepository.login.value.canSync, store.row(owner, id)?.content()))
    }

    @Test fun `Deleting my account removes its cookie and drafts`() = scenario {
        val email = signUp()
        val storage = MemoryLogin()
        val accountRepository = AccountRepository(base, http, { "en" }, storage, store, vk())
        val account = accountRepository.signIn(email, password)
        store.save(account.id, id, tea("Local only"))
        accountRepository.delete(password)
        assertEquals(Triple(StoredLogin(), null, null),
            Triple(storage.read(), store.row(account.id, id), store.next(account.id)))
    }

    private fun editConflict(keepMine: Boolean) = scenario {
        siteCreate("Original")
        repository.sync()
        store.save(owner, id, tea("Phone version"))
        siteEdit("Site version")
        repository.sync()
        val conflict = db.tea().operation(owner, id)
        val both = store.row(owner, id)?.content() to conflict?.conflict?.let { format.decodeFromString<RemoteSession>(it).content() }
        val prior = site.rows("my-form/$id").single().value("revision").toLong()
        store.resolve(owner, id, keepMine)
        repository.sync()
        val onSite = site.rows("my-form/$id").single()
        val name = if (keepMine) "Phone version" else "Site version"
        assertEquals(listOf(tea("Phone version") to tea("Site version"), tea(name), name, prior + if (keepMine) 1 else 0, null),
            listOf(both, store.row(owner, id)?.content(), onSite.value("nameRU"), onSite.value("revision").toLong(), db.tea().operation(owner, id)))
    }

    private fun deletedConflict(keepMine: Boolean) = scenario {
        siteCreate("Original")
        repository.sync()
        store.save(owner, id, tea("After deletion"))
        siteDelete()
        repository.sync()
        val conflict = db.tea().operation(owner, id)?.conflict?.let { format.decodeFromString<RemoteSession>(it) }
        store.resolve(owner, id, keepMine)
        repository.sync()
        val names = site.rows("my-form/$id").map { it.value("nameRU") }
        assertEquals(Triple(true, if (keepMine) listOf("After deletion") else emptyList<String>(),
            if (keepMine) tea("After deletion") else null), Triple(conflict?.deleted, names, store.row(owner, id)?.content()))
    }

    private fun scenario(block: suspend () -> Unit) = runBlocking { withTimeout(40_000) { block() } }
    private fun siteCreate(name: String) = site.call("POST", "create-form/$id", """{"nameRU":"$name","publicAccess":false}""")
    private fun siteEdit(name: String) = site.call("PATCH", "create-form/$id", """{"nameRU":"$name"}""")
    private fun siteDelete() = site.call("DELETE", "my-form/$id")

    companion object {
        private lateinit var base: HttpUrl
        private lateinit var site: Site
        private lateinit var phoneLogin: StoredLogin
        private const val password = "Testing1!"
        private val http = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).followRedirects(false).build()

        @BeforeClass @JvmStatic fun connect() = runBlocking {
            withTimeout(20_000) {
                base = checkNotNull(System.getenv("TEAFORM_INTEGRATION_URL")).toHttpUrl()
                require(base.scheme == "http" && base.host == "127.0.0.1" && base.encodedPath == "/")
                val email = signUp()
                val jar = JwtJar(base)
                val browser = http.newBuilder().cookieJar(jar).build()
                TeaApi(base, browser) { "en" }.signIn(email, password)
                site = Site(base, browser)
                var cookie: String? = null
                val phone = http.newBuilder().cookieJar(JwtJar(base, persist = { cookie = it })).build()
                val owner = TeaApi(base, phone) { "en" }.signIn(email, password)
                phoneLogin = StoredLogin(owner, checkNotNull(cookie))
            }
        }

        private fun signUp(): String {
            val email = "taster-${UUID.randomUUID()}@example.com"
            Site(base, http).call("POST", "sign-up", """{"name":"Test taster","email":"$email","password":"$password"}""")
            return email
        }
    }
}

internal class MemoryLogin(private var login: StoredLogin = StoredLogin()) : LoginStorage {
    override fun read() = login
    override fun write(login: StoredLogin) { this.login = login }
}

private class Site(private val base: HttpUrl, private val http: OkHttpClient) {
    fun call(method: String, path: String, json: String? = null): JsonObject {
        val url = checkNotNull(base.resolve(path))
        val request = Request.Builder().url(url).header("X-Locale", "en")
            .method(method, json?.toRequestBody("application/json".toMediaType())).build()
        return http.newCall(request).execute().use {
            val text = it.body.string()
            check(it.isSuccessful) { "$method $path returned ${it.code}: $text" }
            format.parseToJsonElement(text).jsonObject
        }
    }

    fun rows(path: String) = call("GET", path).getValue("data").jsonArray.map { it.jsonObject }
}

private fun JsonObject.value(key: String) = getValue(key).jsonPrimitive.content
