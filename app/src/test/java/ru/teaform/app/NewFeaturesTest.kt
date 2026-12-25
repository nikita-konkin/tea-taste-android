package ru.teaform.app

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ru.teaform.app.data.Acknowledgement
import ru.teaform.app.data.Bootstrap
import ru.teaform.app.data.Changes
import ru.teaform.app.data.ExtractedBrewing
import ru.teaform.app.data.ExtractedDescriptor
import ru.teaform.app.data.ExtractedForm
import ru.teaform.app.data.PhotoManager
import ru.teaform.app.data.PublicTastingRow
import ru.teaform.app.data.PushResult
import ru.teaform.app.data.SessionContent
import ru.teaform.app.data.SessionItem
import ru.teaform.app.data.SessionStore
import ru.teaform.app.data.SyncApi
import ru.teaform.app.data.SyncEngine
import ru.teaform.app.data.SyncResult
import ru.teaform.app.data.TeaApi
import ru.teaform.app.data.TeaDatabase
import ru.teaform.app.data.UploadedPhoto
import ru.teaform.app.data.applyFieldSuggestions
import ru.teaform.app.data.buildFieldSuggestions
import ru.teaform.app.data.encodeContent
import ru.teaform.app.data.format
import ru.teaform.app.ui.Dictionaries
import ru.teaform.app.ui.ExploreScreen
import ru.teaform.app.ui.RegisterScreen
import ru.teaform.app.ui.ResetPasswordScreen
import ru.teaform.app.ui.SessionsScreen
import ru.teaform.app.ui.SuggestionFormContent
import ru.teaform.app.ui.theme.TeaTheme
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "en-w360dp-h740dp")
class NewFeaturesTest {
    private val compose = createComposeRule()
    private val activity = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                val context = ApplicationProvider.getApplicationContext<Context>()
                Shadows.shadowOf(context.packageManager)
                    .addActivityIfNotPresent(ComponentName(context, ComponentActivity::class.java))
                base.evaluate()
            }
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(activity).around(compose)
    @get:Rule val tempDir = TemporaryFolder()
    private val dictionary by lazy { Dictionaries.load(ApplicationProvider.getApplicationContext<Context>()) }

    @Test fun `DeviceCapabilities classifies older and modern tiers accurately`() {
        assertEquals(DeviceTier.SERVER_ONLY, DeviceCapabilities.classify(26, true, 8.0))
        assertEquals(DeviceTier.SERVER_ONLY, DeviceCapabilities.classify(33, false, 8.0))
        assertEquals(DeviceTier.SERVER_ONLY, DeviceCapabilities.classify(33, true, 4.0))
        assertEquals(DeviceTier.HYBRID_ARM64, DeviceCapabilities.classify(33, true, 6.0))
        assertEquals(DeviceTier.FLAGSHIP_ARM64, DeviceCapabilities.classify(35, true, 12.0))
    }

    @Test fun `PhotoManager downsamples oversized photos safely for low-RAM devices`() {
        assertEquals(1, PhotoManager.computeInSampleSize(1200, 900, 1600))
        assertEquals(2, PhotoManager.computeInSampleSize(4000, 3000, 1600))
        assertEquals(4, PhotoManager.computeInSampleSize(8000, 6000, 1600))
    }

    @Test fun `AI field suggestions merge cleanly into existing tasting content`() {
        val extracted = ExtractedForm(
            teaForm = mapOf("nameRU" to JsonPrimitive("Da Hong Pao"), "weight" to JsonPrimitive(7)),
            dryAromas = listOf(ExtractedDescriptor(stage1 = "roast", stage2 = "cocoa")),
            brewings = listOf(
                ExtractedBrewing(
                    brewingCount = 1,
                    description = "Warm mineral opening",
                    brewingRating = 8,
                    brewingTime = "00:00:20",
                    aromas = listOf(ExtractedDescriptor(stage1 = "floral", stage2 = "orchid")),
                    tastes = listOf(ExtractedDescriptor(stage1 = "sweet", stage2 = "honey")),
                ),
            ),
        )
        val suggestions = buildFieldSuggestions(extracted)
        assertEquals(4, suggestions.size)
        val applied = applyFieldSuggestions(SessionContent(), suggestions)
        assertEquals("Da Hong Pao", applied.header["nameRU"]?.jsonPrimitive?.content)
        assertEquals(2, applied.brewings.size)
        assertEquals("roast", applied.brewings.first { it.brewingCount == 0L }.aromas.single().aromaStage1)
        assertEquals(8L, applied.brewings.first { it.brewingCount == 1L }.brewingRating)
    }

    @Test fun `Room migrates v2 schema to v3 cleanly`() = runBlocking {
        withTimeout(30_000) {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val exported = checkNotNull(javaClass.getResourceAsStream("/ru.teaform.app.data.TeaDatabase/2.json"))
                .bufferedReader().use { format.parseToJsonElement(it.readText()).jsonObject.getValue("database").jsonObject }
            context.openOrCreateDatabase("exported-v2.db", Context.MODE_PRIVATE, null).use { sqlite ->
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
                sqlite.execSQL("INSERT INTO sessions (owner, id, payload, revision, updatedAt, sequence) VALUES ('u1', 's1', '{}', 1, 100, 1)")
            }
            val db = TeaDatabase.open(context, "exported-v2.db")
            try {
                val row = db.tea().session("u1", "s1")
                assertEquals("s1", row?.id)
                assertEquals(false, row?.publicAccess)
                assertEquals("[]", row?.photosJson)
            } finally {
                db.close()
            }
        }
    }

    @Test fun `SyncEngine uploads staged photos and flushes queued suggestions`() = runBlocking {
        withTimeout(30_000) {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = TeaDatabase.open(context, "sync-ext-${System.nanoTime()}.db")
            val uploadedPhotos = mutableListOf<String>()
            val sentSuggestions = mutableListOf<String>()
            try {
                val store = SessionStore(db)
                val photoFile = tempDir.newFile("dry.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
                store.save("u1", "s1", SessionContent(publicAccess = true))
                store.stagePhoto("u1", "s1", "dry", photoFile.absolutePath)
                store.queueSuggestion("u1", "Add pine resin aroma")

                val api = object : SyncApi {
                    override suspend fun put(id: String, body: String): PushResult = Acknowledgement(1)
                    override suspend fun bootstrap(page: String?) = Bootstrap(emptyList(), "c1")
                    override suspend fun changes(cursor: String) = Changes(emptyList(), cursor)
                    override suspend fun uploadPhoto(file: File): UploadedPhoto {
                        uploadedPhotos += file.name
                        return UploadedPhoto("/api/uploads/u1-dry.jpg", "/api/uploads/u1-dry-thumb.webp")
                    }
                    override suspend fun submitSuggestion(text: String) {
                        sentSuggestions += text
                    }
                }
                val result = SyncEngine(store, api).run("u1")
                assertEquals(SyncResult.DONE, result)
                assertEquals(listOf("dry.jpg"), uploadedPhotos)
                assertEquals(listOf("Add pine resin aroma"), sentSuggestions)
                assertTrue(store.pendingSuggestions("u1").isEmpty())
                assertTrue(store.pendingPhotos("u1").isEmpty())
            } finally {
                db.close()
            }
        }
    }

    @Test(timeout = 40_000) fun `Native RegisterScreen validates fields and submits valid signup`() {
        var submitted: Triple<String, String, String>? = null
        compose.setContent {
            TeaTheme {
                RegisterScreen(
                    busy = false,
                    error = null,
                    registrationOpen = true,
                    onCheckOpen = {},
                    onRegister = { n, e, p -> submitted = Triple(n, e, p) },
                    onPrivacy = {},
                    onBack = {},
                )
            }
        }
        compose.onNodeWithTag("registerName").performTextInput("Tea Taster")
        compose.onNodeWithTag("registerEmail").performTextInput("taster@example.com")
        compose.onNodeWithTag("registerPassword").performTextInput("TeaPass1!")
        compose.onNodeWithTag("registerConfirmPassword").performTextInput("TeaPass1!")
        compose.onNodeWithTag("registerSubmit").performScrollTo().performClick()
        assertEquals(Triple("Tea Taster", "taster@example.com", "TeaPass1!"), submitted)
    }

    @Test(timeout = 40_000) fun `Native ResetPasswordScreen supports requesting email and confirming token`() {
        var requestedEmail: String? = null
        var confirmed: Pair<String, String>? = null
        val token = "a".repeat(64)
        compose.setContent {
            TeaTheme {
                ResetPasswordScreen(
                    busy = false,
                    error = null,
                    statusMessage = null,
                    onRequestReset = { requestedEmail = it },
                    onConfirmReset = { t, p -> confirmed = t to p },
                    onBackToSignIn = {},
                )
            }
        }
        compose.onNodeWithTag("resetEmail").performTextInput("taster@example.com")
        compose.onNodeWithTag("resetRequestSubmit").performClick()
        assertEquals("taster@example.com", requestedEmail)

        compose.onNodeWithTag("switchToResetConfirm").performScrollTo().performClick()
        compose.onNodeWithTag("resetToken").performTextInput(token)
        compose.onNodeWithTag("resetNewPassword").performTextInput("NewPass1!")
        compose.onNodeWithTag("resetConfirmPassword").performTextInput("NewPass1!")
        compose.onNodeWithTag("resetConfirmSubmit").performScrollTo().performClick()
        assertEquals(token to "NewPass1!", confirmed)
    }

    @Test(timeout = 40_000) fun `ExploreScreen renders offline cache banner and cached public tastings`() {
        val sample = PublicTastingRow(
            sessionId = "pub-1",
            slug = "oolong-pub-1",
            title = "High Mountain Oolong",
            teaType = "Улун",
            author = "Nikita",
            averageRating = 9.0,
            createdAt = 1_700_000_000_000L,
            thumbUrl = null,
            payload = "{}",
        )
        compose.setContent {
            TeaTheme {
                ExploreScreen(
                    items = listOf(sample),
                    dictionaries = dictionary,
                    locale = "en",
                    online = false,
                    refreshing = false,
                    resolveUrl = { it },
                    onRefresh = {},
                    onOpen = {},
                )
            }
        }
        compose.onNodeWithText("Showing saved offline copy").assertIsDisplayed()
        compose.onNodeWithText("High Mountain Oolong").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `SuggestionFormContent submits and reports offline queuing`() {
        var captured: String? = null
        compose.setContent {
            TeaTheme {
                SuggestionFormContent(
                    onSubmit = {
                        captured = it
                        false
                    },
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithTag("suggestionInput").performTextInput("Add roasted chestnut note")
        compose.onNodeWithTag("suggestionSubmit").performClick()
        assertEquals("Add roasted chestnut note", captured)
        compose.onNodeWithText("Saved offline — will send when back online").assertIsDisplayed()
    }

    @Test fun `TeaApi publicFormDetail calls singular public-form endpoint and skips none stages`() = runBlocking {
        withTimeout(30_000) {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(body = """{"data":{"nameRU":"Tie Guan Yin","weight":7,"volume":120,"temperature":95}}"""))
                server.enqueue(MockResponse(body = """{"data":[{"brewingCount":1,"brewingRating":8,"brewingTime":"00:00:25","description":"Orchid finish"}]}"""))
                server.enqueue(MockResponse(body = """{"data":[{"brewingCount":1,"aromaCount":1,"aromaStage1":"none","aromaStage2":"none"},{"brewingCount":1,"aromaCount":2,"aromaStage1":"Цветочный","aromaStage2":"Орхидея","aromaStage3":"none"}]}"""))
                server.enqueue(MockResponse(body = """{"data":[{"brewingCount":1,"tasteCount":1,"tasteStage1":"Сладкий","tasteStage2":"none"}]}"""))

                val api = TeaApi(server.url("/"), OkHttpClient.Builder().callTimeout(2, TimeUnit.SECONDS).build()) { "en" }
                val detail = api.publicFormDetail("sid-123")
                val req1 = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                assertEquals("/public-form/sid-123", req1.target)
                assertEquals("Tie Guan Yin", detail.header["nameRU"]?.jsonPrimitive?.content)
                assertEquals(1, detail.brewings.size)
                assertEquals(1, detail.brewings.single().aromas.size)
                assertEquals("Цветочный", detail.brewings.single().aromas.single().aromaStage1)
                assertEquals(null, detail.brewings.single().aromas.single().aromaStage3)
                assertEquals(1, detail.brewings.single().tastes.size)
                assertEquals(null, detail.brewings.single().tastes.single().tasteStage2)
            }
        }
    }

    @Test(timeout = 40_000) fun `SessionsScreen displays tea session metadata inside cards`() {
        val content = SessionContent(
            header = kotlinx.serialization.json.JsonObject(
                mapOf(
                    "nameRU" to JsonPrimitive("Jin Jun Mei"),
                    "type" to JsonPrimitive("Красный чай (红茶 - Hóng chá)"),
                    "weight" to JsonPrimitive(6),
                    "volume" to JsonPrimitive(110),
                    "temperature" to JsonPrimitive(90),
                    "averageRating" to JsonPrimitive(9),
                    "description" to JsonPrimitive("Honey and dried apricot"),
                ),
            ),
        )
        val item = SessionItem("s1", encodeContent(content), queued = false, conflict = null, error = null)
        compose.setContent {
            TeaTheme {
                SessionsScreen(
                    items = listOf(item),
                    needsSignIn = false,
                    signIn = {},
                    newSession = {},
                    open = {},
                    settings = {},
                    online = true,
                    syncError = null,
                    refreshing = false,
                    refresh = {},
                    dictionaries = dictionary,
                    locale = "en",
                )
            }
        }
        compose.onNodeWithText("Jin Jun Mei").assertIsDisplayed()
        compose.onNodeWithText("Red tea · 9 out of 10").assertIsDisplayed()
        compose.onNodeWithText("6 g · 110 ml · 90°C").assertIsDisplayed()
        compose.onNodeWithText("Honey and dried apricot").assertIsDisplayed()
    }
}
