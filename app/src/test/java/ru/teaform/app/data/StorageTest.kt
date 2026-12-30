package ru.teaform.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ru.teaform.app.BuildConfig
import java.util.concurrent.TimeUnit
import java.util.logging.Level
import java.util.logging.Logger
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class StorageTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun `Room migrates the exported schema and refreshes the old sync cursor`() = runBlocking {
        withTimeout(30_000) {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val exported = checkNotNull(javaClass.getResourceAsStream("/ru.teaform.app.data.TeaDatabase/1.json"))
                .bufferedReader().use { format.parseToJsonElement(it.readText()).jsonObject.getValue("database").jsonObject }
            context.openOrCreateDatabase("exported-v1.db", Context.MODE_PRIVATE, null).use { sqlite ->
                exported.getValue("entities").jsonArray.forEach { entity ->
                    val values = entity.jsonObject
                    val sql = values.getValue("createSql").jsonPrimitive.content
                    val table = values.getValue("tableName").jsonPrimitive.content
                    sqlite.execSQL(sql.replace("\${TABLE_NAME}", table))
                    values["indices"]?.jsonArray.orEmpty().forEach {
                        sqlite.execSQL(it.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                    }
                }
                exported.getValue("setupQueries").jsonArray.forEach { sqlite.execSQL(it.jsonPrimitive.content) }
                sqlite.version = exported.getValue("version").jsonPrimitive.int
                sqlite.execSQL("INSERT INTO sync_state (owner, cursor, lastSync) VALUES ('taster', 'resume', 20)")
                sqlite.execSQL("INSERT INTO sessions VALUES ('taster', 'draft', '{}', 0, 10, 0)")
                sqlite.execSQL("INSERT INTO outbox (owner, id, generation, conflictRevision) VALUES ('taster', 'draft', 1, 0)")
            }
            val database = TeaDatabase.open(context, "exported-v1.db")
            val migrated = try {
                val dao = database.tea()
                listOf(dao.state("taster"), dao.session("taster", "draft"), dao.operation("taster", "draft"))
            } finally {
                database.close()
            }
            assertEquals(listOf(
                SyncState("taster", lastSync = 20),
                SessionRow("taster", "draft", "{}", updatedAt = 10, localCreatedAt = 10),
                OutboxRow("taster", "draft"),
            ), migrated)
        }
    }

    @Test fun `A restarted client sends the renewed cookie in the selected locale`() = runBlocking {
        withTimeout(30_000) {
            Logger.getLogger(MockWebServer::class.java.name).level = Level.OFF
            MockWebServer().use { server ->
                server.start()
                val base = server.url("/")
                val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
                val file = files.root.resolve("login.aes")
                val disk = EncryptedLoginStorage(file) { key }
                disk.write(StoredLogin(Account("owner", "taster@example.com"), "jwt=initial; Max-Age=120; Path=/"))
                fun api(storage: EncryptedLoginStorage): TeaApi {
                    val login = storage.read()
                    val jar = JwtJar(base, login.cookie) { storage.write(login.copy(cookie = it)) }
                    val http = OkHttpClient.Builder().cookieJar(jar).callTimeout(2, TimeUnit.SECONDS).build()
                    return TeaApi(base, http) { "zh" }
                }

                server.enqueue(MockResponse.Builder()
                    .addHeader("Set-Cookie", "jwt=renewed; Max-Age=120; Path=/; HttpOnly")
                    .body("""{"sessions":[],"cursor":"c"}""").build())
                api(disk).bootstrap(null)
                server.enqueue(MockResponse(body = """{"changes":[],"cursor":"next"}"""))
                api(EncryptedLoginStorage(file) { key }).changes("c")
                server.takeRequest(2, TimeUnit.SECONDS)
                val restarted = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                assertEquals(listOf("jwt=renewed", "zh", false), listOf(
                    restarted.headers["Cookie"], restarted.headers["X-Locale"],
                    file.readBytes().decodeToString().contains("renewed"),
                ))
            }
        }
    }

    @Test fun `A request names the app version so the server can refuse old installs`() = runBlocking {
        withTimeout(30_000) {
            Logger.getLogger(MockWebServer::class.java.name).level = Level.OFF
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(body = """{"changes":[],"cursor":"next"}"""))
                TeaApi(server.url("/"), OkHttpClient()) { "en" }.changes("c")
                assertEquals(BuildConfig.VERSION_CODE.toString(),
                    server.takeRequest(2, TimeUnit.SECONDS)?.headers?.get("X-App-Version"))
            }
        }
    }
}
