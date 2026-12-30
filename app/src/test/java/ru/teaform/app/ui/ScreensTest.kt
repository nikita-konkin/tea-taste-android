package ru.teaform.app.ui

import android.content.ComponentName
import android.content.Context
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.Shadows
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import ru.teaform.app.data.FieldSuggestion
import ru.teaform.app.data.LoginView
import ru.teaform.app.data.SessionContent
import ru.teaform.app.data.SessionItem
import ru.teaform.app.data.encodeContent
import ru.teaform.app.data.tea
import java.time.Instant
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "en-w480dp-h800dp")
/** Exercises the main form and account actions through Compose semantics. */
class ScreensTest {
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

    @Test(timeout = 40_000) fun `Sign in cannot submit an invalid email`() {
        compose.setContent { MaterialTheme { SignInScreen(false, null, { _, _ -> }, {}, {}, {}, {}) } }
        compose.onNodeWithTag("signIn").performClick()
        compose.onNodeWithText("Enter a valid email address").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `Sign in cannot submit an empty password`() {
        compose.setContent { MaterialTheme { SignInScreen(false, null, { _, _ -> }, {}, {}, {}, {}) } }
        compose.onNodeWithTag("email").performTextInput("taster@example.com")
        compose.onNodeWithTag("signIn").performClick()
        compose.onNodeWithText("Enter your password").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `A taster can sign in with valid input`() {
        var submitted: Pair<String, String>? = null
        compose.setContent { MaterialTheme { SignInScreen(false, null, { email, password -> submitted = email to password }, {}, {}, {}, {}) } }
        compose.onNodeWithTag("email").performTextInput("taster@example.com")
        compose.onNodeWithTag("password").performTextInput("TeaTest1!")
        compose.onNodeWithTag("signIn").performClick()
        assertEquals("taster@example.com" to "TeaTest1!", submitted)
    }

    @Test(timeout = 40_000) fun `Sign in opens the privacy policy`() {
        var opened = false
        compose.setContent { MaterialTheme { SignInScreen(false, null, { _, _ -> }, {}, {}, {}, { opened = true }) } }
        compose.onNodeWithText("Privacy policy").performScrollTo().performClick()
        assertEquals(true, opened)
    }

    @Test(timeout = 40_000) fun `Settings opens the privacy policy when signed out`() {
        var opened = false
        compose.setContent {
            MaterialTheme {
                SettingsScreen("", LoginView(null, false), null, false, null, {}, {}, {}, {}, {}, {}, {}, { opened = true })
            }
        }
        compose.onNodeWithText("Privacy policy").performScrollTo().performClick()
        assertEquals(true, opened)
    }

    @Test(timeout = 40_000) fun `Settings opens a problem report when signed out`() {
        var opened = false
        compose.setContent {
            MaterialTheme {
                SettingsScreen("", LoginView(null, false), null, false, null, {}, {}, {}, {}, {}, {}, {}, {}, report = { opened = true })
            }
        }
        compose.onNodeWithText("Report a problem").performScrollTo().performClick()
        assertEquals(true, opened)
    }

    @Test(timeout = 40_000) fun `A tasting name reaches the offline save action`() {
        var saved: SessionContent? = null
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", { saved = it }, null, {}) } }
        compose.onNodeWithTag("nameRU").performTextInput("Mountain oolong")
        compose.onNodeWithTag("saveSession").performClick()
        assertEquals(tea("Mountain oolong"), saved)
    }

    @Test(timeout = 40_000) fun `A new weight cannot exceed the site's entry limit`() {
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", {}, null, {}) } }
        compose.onNodeWithTag("weight").performScrollTo().performTextInput("51")
        compose.onNodeWithTag("saveSession").performClick()
        compose.onAllNodesWithText("Check the value for Weight (g)").assertCountEquals(2)
    }

    @Test(timeout = 40_000) fun `Water offers known brands to a taster without history`() {
        var saved: SessionContent? = null
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", { saved = it }, null, {}) } }
        compose.onNodeWithTag("water").performScrollTo().performClick()
        compose.onNodeWithTag("searchOptions").performTextInput("evi")
        compose.onNodeWithText("Evian").performClick()
        compose.onNodeWithTag("saveSession").performClick()
        assertEquals("Evian", saved?.header?.get("water").fieldText())
    }

    @Test(timeout = 40_000) fun `Water used before is offered without typing`() {
        val history = listOf(SessionContent(buildJsonObject { put("water", "Mountain spring 7") }))
        compose.setContent {
            MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", {}, null, {}, history = history) }
        }
        compose.onNodeWithTag("water").performScrollTo().performClick()
        compose.onNodeWithText("Mountain spring 7").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `Teaware missing from the list can still be entered`() {
        var saved: SessionContent? = null
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", { saved = it }, null, {}) } }
        compose.onNodeWithTag("teaware").performScrollTo().performClick()
        compose.onNodeWithTag("searchOptions").performTextInput(" Wooden bowl ")
        compose.onNodeWithTag("ownValue").performClick()
        compose.onNodeWithTag("saveSession").performClick()
        assertEquals("Wooden bowl", saved?.header?.get("teaware").fieldText())
    }

    @Test(timeout = 40_000) fun `A value longer than the site accepts cannot be entered`() {
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", {}, null, {}) } }
        compose.onNodeWithTag("shop").performScrollTo().performClick()
        compose.onNodeWithTag("searchOptions").performTextInput("茶".repeat(61))
        compose.onAllNodesWithTag("ownValue").assertCountEquals(0)
    }

    @Test(timeout = 40_000) fun `The tea name offers known teas while typing`() {
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", {}, null, {}) } }
        compose.onNodeWithTag("nameRU").performTextInput("да хун")
        compose.onNodeWithTag("suggestion-0").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `A brewing saves a descriptor using the site's stored value`() {
        var saved: SessionContent? = null
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", { saved = it }, null, {}) } }
        compose.onNodeWithTag("addBrewing").performScrollTo().performClick()
        compose.onNodeWithTag("addAroma").performClick()
        compose.onNodeWithTag("descriptor-0").performClick()
        compose.onNodeWithTag("descriptor-0").performClick()
        compose.onNodeWithTag("useDescriptor").performClick()
        compose.onNodeWithTag("saveBrewing").performClick()
        compose.onNodeWithTag("saveSession").performClick()
        val root = dictionary.aromas.first()
        assertEquals(root.category to root.subcategories.first().name, saved?.brewings?.single()?.aromas?.single()?.let {
            it.aromaStage1 to it.aromaStage2
        })
    }

    @Test(timeout = 40_000) fun `The waiting badge is visible on a queued session`() {
        compose.setContent { MaterialTheme { SessionBadge(SessionItem("id", null, true, null, null)) } }
        compose.onNodeWithText("Waiting").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `The synced badge is visible after upload`() {
        compose.setContent { MaterialTheme { SessionBadge(SessionItem("id", null, false, null, null)) } }
        compose.onNodeWithText("Synced").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `The tasting list shows the server creation date`() {
        val timestamp = Instant.parse("2020-06-02T12:00:00Z").toEpochMilli()
        val item = SessionItem("id", encodeContent(tea("Oolong")), false, null, null,
            localCreatedAt = 1, serverCreatedAt = timestamp)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val date = DateFormat.getDateFormat(context).format(Date(timestamp))
        compose.setContent {
            MaterialTheme {
                SessionsScreen(listOf(item), false, {}, {}, {}, {}, true, null, false, {})
            }
        }
        compose.onNodeWithText(date).assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `The conflict badge has priority over waiting`() {
        compose.setContent { MaterialTheme { SessionBadge(SessionItem("id", null, true, "null", null)) } }
        compose.onNodeWithText("Conflict").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `The error badge is visible for a rejected operation`() {
        compose.setContent { MaterialTheme { SessionBadge(SessionItem("id", null, true, null, "Rejected")) } }
        compose.onNodeWithText("Error").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `A taster can keep the site's version from the conflict screen`() {
        var choice: Boolean? = null
        compose.setContent {
            MaterialTheme { ConflictScreen(tea("Mine"), tea("Site"), dictionary, "en", { choice = it }, {}) }
        }
        compose.onNodeWithTag("keepSite").performClick()
        assertEquals(false, choice)
    }

    @Test(timeout = 40_000) fun `A taster can keep their version from the conflict screen`() {
        var choice: Boolean? = null
        compose.setContent {
            MaterialTheme { ConflictScreen(tea("Mine"), null, dictionary, "en", { choice = it }, {}) }
        }
        compose.onNodeWithTag("keepMine").performClick()
        assertEquals(true, choice)
    }

    @Test(timeout = 40_000) fun `Leaving a changed brewing asks before discarding it`() {
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", {}, null, {}) } }
        compose.onNodeWithTag("addBrewing").performScrollTo().performClick()
        compose.onNodeWithTag("brewingTime").performTextInput("0:0:15")
        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("Discard your changes?").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `System back closes the descriptor picker before leaving the brewing`() {
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", {}, null, {}) } }
        compose.onNodeWithTag("addBrewing").performScrollTo().performClick()
        compose.onNodeWithTag("addAroma").performClick()
        compose.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("saveBrewing").assertIsEnabled()
    }

    @Test(timeout = 40_000) fun `Applying a manual brewing rating suggests the session average`() {
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", {}, null, {}) } }
        compose.onNodeWithTag("addBrewing").performScrollTo().performClick()
        compose.onNodeWithTag("saveBrewing").performClick()
        compose.onNodeWithText("Average from brewings: 7").performScrollTo().assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `Saving a tasting is within reach of the right thumb`() {
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", {}, null, {}) } }
        assertEquals("saveSession is out of reach", true, reachable("saveSession"))
    }

    @Test(timeout = 40_000) fun `Applying a brewing is within reach of the right thumb`() {
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", {}, null, {}) } }
        compose.onNodeWithTag("addBrewing").performScrollTo().performClick()
        assertEquals("saveBrewing is out of reach", true, reachable("saveBrewing"))
    }

    @Test(timeout = 40_000) fun `Using a descriptor is within reach of the right thumb`() {
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", {}, null, {}) } }
        compose.onNodeWithTag("addDryAroma").performScrollTo().performClick()
        assertEquals("useDescriptor is out of reach", true, reachable("useDescriptor"))
    }

    @Test(timeout = 40_000) fun `Editing a tasting is within reach of the right thumb`() {
        compose.setContent { MaterialTheme { SessionDetails(tea("Mountain oolong"), dictionary, "en", {}, {}, {}) } }
        assertEquals("editSession is out of reach", true, reachable("editSession"))
    }

    @Test(timeout = 40_000) fun `Starting a tasting is within reach of the right thumb`() {
        compose.setContent { MaterialTheme { SessionsScreen(emptyList(), false, {}, {}, {}, {}, true, null, false, {}) } }
        assertEquals("newSession is out of reach", true, reachable("newSession"))
    }

    @Test(timeout = 40_000) fun `The new tasting button has a name for screen readers`() {
        compose.setContent { MaterialTheme { SessionsScreen(emptyList(), false, {}, {}, {}, {}, true, null, false, {}) } }
        compose.onNodeWithContentDescription("New tasting").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `Choosing water puts the keyboard of another field away`() {
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", {}, null, {}) } }
        compose.onNodeWithTag("weight").performScrollTo().performTextInput("5")
        compose.onNodeWithTag("water").performScrollTo().performClick()
        compose.onNodeWithTag("weight").assertIsNotFocused()
    }

    @Test(timeout = 40_000) fun `Accepting voice suggestions is within reach of the right thumb`() {
        val heard = listOf(FieldSuggestion.HeaderField("header:water", "water", "Evian"))
        compose.setContent { MaterialTheme { VoiceReviewDialog(heard, null, dictionary, "en", {}, {}) } }
        assertEquals("acceptAll is out of reach", true, reachable("acceptAll"))
    }

    @Config(qualifiers = "en-w800dp-h360dp-land")
    @Test(timeout = 40_000) fun `A low window keeps the save button beside the title`() {
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", {}, null, {}) } }
        assertEquals("saveSession covers the form", true, compose.onNodeWithTag("saveSession").getBoundsInRoot().bottom < 80.dp)
    }

    @Test(timeout = 40_000) fun `The plus button raises the temperature`() {
        var saved: SessionContent? = null
        compose.setContent { MaterialTheme { SessionEditor(SessionContent(), dictionary, "en", { saved = it }, null, {}) } }
        compose.onNodeWithTag("temperature").performScrollTo().performTextInput("84")
        compose.onNodeWithTag("temperature-plus").performScrollTo().performClick()
        compose.onNodeWithTag("saveSession").performClick()
        assertEquals("85", saved?.header?.get("temperature").fieldText())
    }

    @Test(timeout = 40_000) fun `A saved tasting opens in a read only view`() {
        compose.setContent {
            MaterialTheme { SessionDetails(tea("Mountain oolong"), dictionary, "en", {}, {}, {}) }
        }
        compose.onNodeWithText("Mountain oolong").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `Deleting a tasting from its details requires confirmation`() {
        compose.setContent {
            MaterialTheme { SessionDetails(tea("Mountain oolong"), dictionary, "en", {}, {}, {}) }
        }
        compose.onNodeWithTag("deleteSession").performScrollTo().performClick()
        compose.onNodeWithText("Delete this tasting?").assertIsDisplayed()
    }

    private fun reachable(tag: String): Boolean {
        val screen = compose.onAllNodes(isRoot()).onLast().getBoundsInRoot()
        val button = compose.onNodeWithTag(tag).getBoundsInRoot()
        return button.height >= 56.dp && button.width >= 120.dp &&
            screen.right - button.right <= 24.dp && screen.bottom - button.bottom <= 24.dp
    }
}
