package ru.teaform.app.ui

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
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
import ru.teaform.app.ui.theme.TeaTheme

/** Exercises the offline tea map through Compose semantics. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "en-w360dp-h600dp")
class TeaMapTest {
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
    private val map by lazy { TeaMap.load(ApplicationProvider.getApplicationContext<Context>()) }

    private fun show(locale: String = "en", source: (String) -> Unit = {}) =
        compose.setContent { TeaTheme { TeaMapScreen(map, locale, source) } }

    @Test(timeout = 40_000) fun `The bundled map cannot miss a tea`() {
        assertEquals("A tea is missing from the app", 50, map.teas.size)
    }

    @Test(timeout = 40_000) fun `A tea cannot belong to an unknown region`() {
        assertTrue("A country has no region", map.teas.all { tea -> map.regions.any { it.id == map.home[tea.country] } })
    }

    @Test(timeout = 40_000) fun `A tea cannot have an unknown type`() {
        assertTrue("A tea type has no character", map.teas.all { tea -> map.types.any { it.slug == tea.type } })
    }

    @Test(timeout = 40_000) fun `The whole world cannot show the teas of one country apart`() {
        show()
        compose.onNodeWithContentDescription("China, teas: ${map.teas.count { it.country == "china" }}").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `A shared pin cannot stay closed`() {
        show()
        compose.onNodeWithTag("pin-china").performClick()
        compose.onNodeWithTag("pin-longjing").assertExists("The country is not opened")
    }

    @Test(timeout = 40_000) fun `No shared pin can lead to another shared pin`() {
        show()
        compose.onNodeWithTag("pin-vietnam").performClick()
        compose.onNodeWithTag("pin-vietnam").assertDoesNotExist()
    }

    @Test(timeout = 40_000) fun `A pressed pin cannot hide its story`() {
        show()
        compose.onNodeWithTag("pin-china").performClick()
        compose.onNodeWithTag("pin-longjing").performClick()
        compose.onNodeWithText("Longjing village, Hangzhou, Zhejiang").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `A card cannot stay after it is closed`() {
        show()
        compose.onNodeWithTag("allTeas").performClick()
        compose.onNodeWithTag("tea-longjing").performClick()
        compose.onNodeWithTag("closeTea").performClick()
        compose.onNodeWithTag("teaCard").assertDoesNotExist()
    }

    @Test(timeout = 40_000) fun `The list cannot open a tea without showing its pin`() {
        show()
        compose.onNodeWithTag("allTeas").performClick()
        compose.onNodeWithTag("teaList").performScrollToNode(hasTestTag("tea-ceylon"))
        compose.onNodeWithTag("tea-ceylon").performClick()
        compose.onNodeWithTag("pin-ceylon").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `The card cannot cover the pin of its tea`() {
        show()
        compose.onNodeWithTag("allTeas").performClick()
        compose.onNodeWithTag("teaList").performScrollToNode(hasTestTag("tea-ceylon"))
        compose.onNodeWithTag("tea-ceylon").performClick()
        val pin = compose.onNodeWithTag("pin-ceylon").getBoundsInRoot()
        assertTrue("The card covers the pin", pin.bottom <= compose.onNodeWithTag("teaCard").getBoundsInRoot().top)
    }

    private fun openLongjing() {
        show()
        compose.onNodeWithTag("allTeas").performClick()
        compose.onNodeWithTag("tea-longjing").performClick()
    }

    @Test(timeout = 40_000) fun `The card buttons cannot cut the story with a strip`() {
        openLongjing()
        val story = compose.onNodeWithTag("teaStory").getBoundsInRoot()
        assertTrue("The story ends above the buttons", story.bottom >= compose.onNodeWithTag("closeTea").getBoundsInRoot().bottom)
    }

    @Test(timeout = 40_000) fun `The end of a story cannot stay behind the buttons`() {
        openLongjing()
        compose.onNodeWithTag("teaStory").performTouchInput { repeat(4) { swipeUp() } }
        val end = compose.onNodeWithText("Confirmed by the sources").getUnclippedBoundsInRoot().bottom
        assertTrue("The buttons cover the last line", end <= compose.onNodeWithTag("closeTea").getBoundsInRoot().top)
    }

    @Test(timeout = 40_000) fun `The source link cannot lead to another tea`() {
        var opened = ""
        show { opened = it }
        compose.onNodeWithTag("allTeas").performClick()
        compose.onNodeWithTag("tea-longjing").performClick()
        compose.onNodeWithTag("teaSource").performClick()
        assertEquals("The link is wrong", map.teas.first { it.id == "longjing" }.source, opened)
    }

    @Test(timeout = 40_000) fun `A hidden type cannot keep its pins`() {
        show()
        compose.onNodeWithTag("pin-japan").assertExists()
        compose.onNodeWithTag("mapTypes").performClick()
        compose.onNodeWithTag("type-zelenyy-chay").performClick()
        compose.onAllNodesWithTag("pin-japan").assertCountEquals(0)
    }

    @Test(timeout = 40_000) fun `A dragged map cannot keep its pins in place`() {
        show()
        val before = compose.onNodeWithTag("pin-china").getBoundsInRoot().left
        compose.onNodeWithTag("teaMap").performTouchInput { swipeLeft(startX = 250f, endX = 130f) }
        assertTrue("The pin has not moved", compose.onNodeWithTag("pin-china").getBoundsInRoot().left < before - 40.dp)
    }

    private fun pinch(first: String, second: String) {
        val map = compose.onNodeWithTag("teaMap").getBoundsInRoot()
        val (one, two) = listOf(first, second).map { compose.onNodeWithTag(it).getBoundsInRoot() }
            .map { DpOffset((it.left + it.right) / 2 - map.left, (it.top + it.bottom) / 2 - map.top) }
        compose.onNodeWithTag("teaMap").performTouchInput {
            val (start, end) = listOf(one, two).map { Offset(it.x.toPx(), it.y.toPx()) }
            val step = (end - start) / 20f
            down(0, start)
            down(1, end)
            repeat(20) {
                updatePointerBy(0, -step)
                updatePointerBy(1, step)
                move()
            }
            up(0)
            up(1)
        }
    }

    @Test(timeout = 40_000) fun `Two fingers on pins cannot fail to zoom`() {
        show()
        fun gap() = listOf("pin-ceylon", "pin-java").map { compose.onNodeWithTag(it).getUnclippedBoundsInRoot().left }.let { (one, two) -> two - one }
        val before = gap()
        pinch("pin-ceylon", "pin-java")
        assertTrue("The map is not zoomed", gap() > before * 2)
    }

    @Test(timeout = 40_000) fun `A pinch that starts on pins cannot open a card`() {
        show()
        pinch("pin-ceylon", "pin-java")
        compose.onNodeWithTag("teaCard").assertDoesNotExist()
    }

    @Test(timeout = 40_000) fun `A second finger cannot make the map jump`() {
        show()
        compose.onNodeWithTag("teaMap").performTouchInput {
            down(0, Offset(60f, 300f))
            moveBy(0, Offset(50f, 0f))
        }
        val before = compose.onNodeWithTag("pin-china").getUnclippedBoundsInRoot().left
        compose.onNodeWithTag("teaMap").performTouchInput {
            down(1, Offset(310f, 60f))
            up(0)
            up(1)
        }
        assertEquals("The map has jumped", before, compose.onNodeWithTag("pin-china").getUnclippedBoundsInRoot().left)
    }

    @Test(timeout = 40_000) fun `Zoom buttons cannot be too small for a thumb`() {
        show()
        assertTrue("The button is too low", compose.onNodeWithContentDescription("Zoom in").getBoundsInRoot().height >= THUMB_HEIGHT)
    }

    @Test(timeout = 40_000) fun `A Chinese reader cannot get the Russian card`() {
        show("zh")
        compose.onNodeWithTag("allTeas").performClick()
        compose.onNodeWithTag("tea-longjing").performClick()
        compose.onNodeWithText("浙江省杭州市西湖区龙井村").assertIsDisplayed()
    }

    @Test(timeout = 40_000) fun `A phone turned to another layout cannot lose the open tea`() {
        val tester = StateRestorationTester(compose)
        var turned = false
        tester.setContent {
            val place = rememberMapPlace(map)
            TeaTheme { if (turned) Box { TeaMapScreen(map, "en", {}, place = place) } else TeaMapScreen(map, "en", {}, place = place) }
        }
        compose.onNodeWithTag("pin-ceylon").performClick()
        turned = true
        tester.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("teaCard").assertExists("The open tea is lost")
    }

    @Test(timeout = 40_000) fun `A tap on empty land cannot close the next card`() {
        show()
        compose.onNodeWithTag("teaMap").performTouchInput { click(Offset(200f, 330f)) }
        compose.onNodeWithTag("pin-ceylon").performClick()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag("teaCard").assertExists("The card is closed")
    }

    @Test(timeout = 40_000) fun `A finger resting on a pin during a pinch cannot open it`() {
        show()
        val pin = compose.onNodeWithTag("pin-ceylon").getBoundsInRoot()
        compose.onNodeWithTag("teaMap").performTouchInput {
            down(0, Offset((pin.left + pin.right).toPx() / 2, (pin.top + pin.bottom).toPx() / 2))
            down(1, Offset(240f, 330f))
            repeat(8) { moveBy(1, Offset(10f, 8f)) }
            up(1)
            up(0)
        }
        compose.onNodeWithTag("teaCard").assertDoesNotExist()
    }

    @Test(timeout = 40_000) fun `The largest text cannot squeeze the zoom button`() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                TeaTheme { Box(Modifier.width(320.dp)) { TeaMapScreen(map, "ru", {}) } }
            }
        }
        assertTrue("The button is too narrow", compose.onNodeWithContentDescription("Приблизить").getBoundsInRoot().width >= THUMB_HEIGHT)
    }

    @Test(timeout = 40_000) fun `No language can miss a text of the map`() {
        val needed = map.regions.map { it.id } + map.teas.flatMap { listOf("map.${it.certainty}", "map.country.${it.country}") } +
            map.labels.values.flatMap { it.keys }
        assertEquals("A text is missing", emptyList<String>(), listOf("ru", "en", "zh").flatMap { needed - map.labels.getValue(it).keys })
    }

    @Config(qualifiers = "en-w610dp-h200dp-land")
    @Test(timeout = 40_000) fun `A low wide screen cannot hide the chosen pin`() {
        show()
        compose.onNodeWithTag("teaList").performScrollToNode(hasTestTag("tea-tan-cuong"))
        compose.onNodeWithTag("tea-tan-cuong").performClick()
        compose.onNodeWithTag("pin-tan-cuong").assertIsDisplayed()
    }

    @Config(qualifiers = "en-w700dp-h260dp-land")
    @Test(timeout = 40_000) fun `A low wide screen cannot squeeze the story with map controls`() {
        show()
        compose.onNodeWithTag("tea-longjing").performClick()
        compose.onNodeWithContentDescription("Zoom in").assertDoesNotExist()
    }

    @Config(qualifiers = "en-w900dp-h600dp-land")
    @Test(timeout = 40_000) fun `A hidden type cannot keep its card`() {
        show()
        compose.onNodeWithTag("tea-longjing").performClick()
        compose.onNodeWithTag("mapTypes").performClick()
        compose.onNodeWithTag("type-zelenyy-chay").performClick()
        compose.onNodeWithTag("teaCard").assertDoesNotExist()
    }

    @Config(qualifiers = "en-w900dp-h420dp-land")
    @Test(timeout = 40_000) fun `A wide screen cannot hide the list behind a button`() {
        show()
        compose.onNodeWithTag("tea-longjing").assertIsDisplayed()
    }
}
