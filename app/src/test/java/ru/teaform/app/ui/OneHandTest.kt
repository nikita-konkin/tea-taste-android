package ru.teaform.app.ui

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ru.teaform.app.DeviceProfile
import ru.teaform.app.DeviceTier
import ru.teaform.app.data.LoginView
import ru.teaform.app.data.ModelFileSpec
import ru.teaform.app.data.ModelInstallState
import ru.teaform.app.data.ModelManager
import ru.teaform.app.data.ModelManifest
import ru.teaform.app.data.ModelSpec
import ru.teaform.app.data.SessionContent
import ru.teaform.app.data.SessionItem
import ru.teaform.app.data.SyncState
import ru.teaform.app.data.encodeContent
import ru.teaform.app.data.tea
import ru.teaform.app.ui.theme.ThemeMode
import java.nio.file.Files
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "en-w411dp-h800dp")
/** Checks the controls made for one hand and the connection status. */
class OneHandTest {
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
    private val dictionary by lazy { Dictionaries.load(ApplicationProvider.getApplicationContext<Context>()) }

    private fun top(tag: String) = compose.onNodeWithTag(tag).getBoundsInRoot().top

    private fun tastings(vararg names: String) = compose.setContent {
        val items = names.map { SessionItem(it, encodeContent(tea(it)), false, null, null) }
        MaterialTheme { SessionsScreen(items, false, {}, {}, {}, {}, true, null, false, {}, embedded = true) }
    }

    private fun settings(theme: (ThemeMode) -> Unit = {}, choose: (String) -> Unit = {}) = compose.setContent {
        MaterialTheme {
            SettingsScreen("", LoginView(null, false), null, false, null, choose, {}, {}, {}, {}, {}, {}, {},
                embedded = true, onThemeMode = theme,
                deviceProfile = DeviceProfile(DeviceTier.SERVER_ONLY, 3.7, false, 34, false))
        }
    }

    private fun status(link: Link, state: SyncState? = null, check: suspend () -> Unit = {}) =
        compose.setContent { MaterialTheme { LinkStatus(link, state, check) } }

    @Test(timeout = 40_000) fun `Searching tastings cannot need a second hand`() {
        tastings("Mountain oolong")
        assertTrue("The search is out of reach", top("searchSessions") > 600.dp)
    }

    @Test(timeout = 40_000) fun `A tasting that does not match cannot stay listed`() {
        tastings("Mountain oolong", "Old puer")
        compose.onNodeWithTag("searchSessions").performTextInput("puer")
        compose.onNodeWithText("Mountain oolong").assertDoesNotExist()
    }

    @Test(timeout = 40_000) fun `The search cannot hide the new tasting button`() {
        tastings("Mountain oolong")
        assertTrue("The button is covered", compose.onNodeWithTag("newSession").getBoundsInRoot().bottom < top("searchSessions"))
    }

    @Test(timeout = 40_000) fun `Searching the blog cannot need a second hand`() {
        compose.setContent { MaterialTheme { ExploreScreen(emptyList(), dictionary, "en", true, false, { it }, {}, {}) } }
        assertTrue("The search is out of reach", top("searchExplore") > 600.dp)
    }

    @Test(timeout = 40_000) fun `The sections button cannot be out of reach`() {
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", {}, null, {}) } }
        assertTrue("The button is too high", top("openParts") > 650.dp)
    }

    @Test(timeout = 40_000) fun `A chosen section cannot stay off the screen`() {
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", {}, null, {}) } }
        compose.onNodeWithTag("openParts").performClick()
        compose.onNodeWithTag("part-3").performClick()
        compose.onNodeWithTag("addBrewing").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `A chosen theme cannot be ignored`() {
        var mode = ThemeMode.SYSTEM
        settings(theme = { mode = it })
        compose.onNodeWithTag("theme").performClick()
        compose.onNodeWithTag("theme-DARK").performClick()
        assertEquals("The theme is wrong", ThemeMode.DARK, mode)
    }

    @Test(timeout = 40_000) fun `A chosen language cannot be ignored`() {
        var language = ""
        settings(choose = { language = it })
        compose.onNodeWithTag("language").performClick()
        compose.onNodeWithTag("language-zh").performClick()
        assertEquals("The language is wrong", "zh", language)
    }

    @Test(timeout = 40_000) fun `Technical options cannot greet a taster`() {
        settings()
        compose.onNodeWithText("Speech & device tier").assertDoesNotExist()
    }

    @Test(timeout = 40_000) fun `Technical options cannot be lost`() {
        settings()
        compose.onNodeWithTag("advanced").performScrollTo().performClick()
        compose.onNodeWithText("Speech & device tier").assertExists()
    }

    @Test fun `A missing network cannot be blamed on the server`() {
        assertEquals("The blame is wrong", Link.NO_INTERNET, link(online = false, answering = false))
    }

    @Test fun `A silent server cannot pass for a connection`() {
        assertEquals("The silence is hidden", Link.NO_SERVER, link(online = true, answering = false))
    }

    @Test fun `An unheard server cannot pass for a connection`() {
        assertEquals("The link was guessed", Link.CHECKING, link(online = true, answering = null))
    }

    @Test(timeout = 40_000) fun `A silent server cannot go unnoticed`() {
        status(Link.NO_SERVER)
        compose.onNodeWithText("No server").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `The status cannot hide why the sync failed`() {
        status(Link.ONLINE, SyncState("owner", null, null, "Too many requests"))
        compose.onNodeWithTag("linkStatus").performClick()
        compose.onNodeWithText("Too many requests").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `The check button cannot do nothing`() {
        var checks = 0
        status(Link.NO_SERVER) { checks++ }
        compose.onNodeWithTag("linkStatus").performClick()
        compose.onNodeWithTag("checkLink").performClick()
        compose.waitForIdle()
        assertEquals("The server was not checked", 1, checks)
    }

    @Test(timeout = 40_000) fun `A check cannot start without a network`() {
        status(Link.NO_INTERNET)
        compose.onNodeWithTag("linkStatus").performClick()
        compose.onNodeWithTag("checkLink").assertIsNotEnabled()
    }

    @Config(fontScale = 2f)
    @Test(timeout = 40_000) fun `Large text cannot break the name of a setting`() {
        compose.setContent {
            MaterialTheme { Choice("Language", listOf("" to "The same language as the whole system"), "", "language") {} }
        }
        val name = compose.onNodeWithText("Language", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("The name is squeezed to ${name.right - name.left}", name.right - name.left > 100.dp)
    }

    @Config(fontScale = 2f)
    @Test(timeout = 40_000) fun `Large text cannot push the page title away`() {
        status(Link.NO_SERVER)
        val button = compose.onNodeWithContentDescription("No server").getBoundsInRoot()
        assertTrue("The status takes the title's place", button.right - button.left < 80.dp)
    }

    @Config(qualifiers = "en-w640dp-h320dp-land", fontScale = 2f)
    @Test(timeout = 40_000) fun `A long error cannot hide the check button`() {
        status(Link.ONLINE, SyncState("owner", null, null, "The server refused the tasting ".repeat(12)))
        compose.onNodeWithTag("linkStatus").performClick()
        val button = compose.onNodeWithTag("checkLink").getBoundsInRoot()
        assertTrue("The button is ${button.bottom - button.top} high", button.bottom - button.top >= THUMB_HEIGHT)
    }

    @Test(timeout = 40_000) fun `Closing the technical options cannot stop a download`() = MockWebServer().use { server ->
        server.start()
        val spec = ModelSpec("slow", "speech", "Slow model", available = true,
            files = listOf(ModelFileSpec("asr.json", "/models/files/asr.json", "0".repeat(64), 100_000)))
        server.enqueue(MockResponse(body = Json.encodeToString(ModelManifest(models = listOf(spec)))))
        server.enqueue(MockResponse.Builder().body("x".repeat(100_000)).throttleBody(1_000, 100, TimeUnit.MILLISECONDS).build())
        val root = Files.createTempDirectory("models").toFile()
        val manager = ModelManager(ApplicationProvider.getApplicationContext(), server.url("/"), OkHttpClient(), root)
        manager.setWifiOnly(false)
        runBlocking { manager.fetchManifest() }
        compose.setContent {
            MaterialTheme {
                SettingsScreen("", LoginView(null, false), null, false, null, {}, {}, {}, {}, {}, {}, {}, {}, embedded = true,
                    deviceProfile = DeviceProfile(DeviceTier.FLAGSHIP_ARM64, 11.6, true, 34, false), modelManager = manager)
            }
        }
        compose.onNodeWithTag("advanced").performScrollTo().performClick()
        compose.onNodeWithText("Download").performScrollTo().performClick()
        compose.waitUntil(5_000) { (manager.statuses.value["slow"]?.downloadedBytes ?: 0) > 0 }
        compose.onNodeWithTag("advanced").performScrollTo().performClick()
        compose.waitForIdle()
        Thread.sleep(600)
        val state = manager.statuses.value["slow"]?.state
        manager.cancel("slow")
        root.deleteRecursively()
        assertEquals("The download has stopped", ModelInstallState.DOWNLOADING, state)
    }
}
