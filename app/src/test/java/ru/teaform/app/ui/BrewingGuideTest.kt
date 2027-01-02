package ru.teaform.app.ui

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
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
import ru.teaform.app.data.SessionContent
import java.text.Normalizer

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "en-w411dp-h800dp")
/** Checks the brewing advice against its Chinese quotes and on the screen. */
class BrewingGuideTest {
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
    private val guide by lazy { BrewingGuide.load(ApplicationProvider.getApplicationContext<Context>()) }

    private fun show(slug: String, locale: String = "en", open: (String) -> Unit = {}) {
        compose.setContent { MaterialTheme { BrewingButton(slug, "Tea", locale, open) } }
        compose.onNodeWithTag("howToBrew").performClick()
    }

    private fun strange(way: BrewingWay): Boolean {
        val quote = Normalizer.normalize(way.quote.joinToString("\n"), Normalizer.Form.NFKC)
        val told = Regex("\\d+").findAll(quote).map { it.value.toInt() }.toSet() + if ("沸水" in quote) setOf(100) else emptySet()
        val times = way.times.flatten().map { if (it >= 120) it / 60 else it }
        return !told.containsAll(way.grams + way.ml + way.heat + times + listOfNotNull(way.more?.takeIf { it > 0 }))
    }

    @Test fun `A tea type of the map cannot lack advice`() {
        val types = TeaMap.load(ApplicationProvider.getApplicationContext()).types.map(MapType::slug)
        assertEquals("A type has no advice", emptyList<String>(), types.filter { guide.advice(it) == null })
    }

    @Test fun `A number cannot be missing from its Chinese quote`() {
        assertEquals("The numbers differ", emptyList<BrewingWay>(), guide.types.flatMap { it.ways }.filter(::strange))
    }

    @Test fun `A quote cannot lose its source`() {
        assertEquals("A source is unknown", emptySet<String>(), guide.types.flatMap { it.quotes.keys }.toSet() - guide.sources.keys)
    }

    @Test(timeout = 40_000) fun `Oolong cannot be brewed without times`() {
        show("ulun")
        compose.onNodeWithText("10, 15, 20 s").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `A cup cannot be timed in seconds`() {
        show("zelenyy-chay")
        compose.onNodeWithText("2–3 min").performScrollTo().assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `A Russian reader cannot get English advice`() {
        show("zheltyy-chay", "ru")
        compose.onNodeWithText("Лейте воду мягко и не промывайте лист.").assertExists()
    }

    @Test(timeout = 40_000) fun `A source cannot open another page`() {
        var opened = ""
        show("puer") { opened = it }
        compose.onNodeWithTag("source-meizhou").performScrollTo().performClick()
        assertEquals("The page is wrong", guide.sources.getValue("meizhou").url, opened)
    }

    @Test(timeout = 40_000) fun `Herbal tea cannot get invented advice`() {
        compose.setContent { MaterialTheme { BrewingButton("travyanoy-chay", "Herbal tea", "en") {} } }
        compose.onNodeWithTag("howToBrew").assertDoesNotExist()
    }

    @Test(timeout = 40_000) fun `The form cannot hide advice for the chosen type`() {
        val dictionary = Dictionaries.load(ApplicationProvider.getApplicationContext())
        val type = dictionary.teaTypes.first { it.slug == "krasnyy-chay" }.value
        val content = SessionContent(header = buildJsonObject { put("type", JsonPrimitive(type)) })
        compose.setContent { MaterialTheme { SessionEditor(content, dictionary, "en", {}, null, {}) } }
        compose.onNodeWithTag("howToBrew").performScrollTo().performClick()
        compose.onNodeWithText("15, 25, 35 s").assertIsDisplayed()
    }
}
