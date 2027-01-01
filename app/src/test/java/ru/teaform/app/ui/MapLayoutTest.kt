package ru.teaform.app.ui

import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies where places, pins, and names land on the tea map. */
class MapLayoutTest {
    private fun tea(id: String, country: String, longitude: Float, latitude: Float) = MapTea(
        id, country, "ulun", latitude, longitude, "likely", "https://example.com/$id",
        TeaStory(id, "1897", "a hill", "a story"), TeaStory(id, "1897", "a hill", "a story"), TeaStory(id, "1897", "a hill", "a story"),
    )

    private fun pin(id: String, x: Float, y: Float) = MapPin(id, emptyList(), Offset(x, y), Offset(x, y))

    @Test fun `A place further north cannot be drawn below a southern one`() {
        assertTrue("The northern place is lower", projected(110f, 35f).y < projected(110f, 22f).y)
    }

    @Test fun `A region cannot be cut off by the edge of the map`() {
        val frame = fitted(MapRegion("east", 116.3f, 24.1f, 120.7f, 28.3f), Size(411f, 397f), 23f)
        val corner = frame.shown(projected(120.7f, 24.1f))
        assertTrue("The corner is outside the margin", corner.x <= 388.1f && corner.y <= 374.1f)
    }

    @Test fun `A region on a low screen cannot fall back to shared pins`() {
        val frame = fitted(MapRegion("southeast", 99f, -8f, 112f, 22.5f), Size(307f, 131f), 23f, CLOSE_VIEW)
        assertEquals("The region is not opened", CLOSE_VIEW, frame.scale)
    }

    @Test fun `Zooming cannot move the point under the finger`() {
        val frame = MapFrame(20f, 13f, 47f).zoomed(1.7f, Offset(205f, 131f))
        assertEquals("The point has moved", (205f - 13f) / 20f, (205f - frame.x) / frame.scale, 0.001f)
    }

    @Test fun `Zooming cannot pass the closest view`() {
        assertEquals("The view is too close", 600f, MapFrame(300f, 7f, 9f).zoomed(90f, Offset.Zero).scale)
    }

    @Test fun `Two teas from one village cannot cover each other`() {
        val (one, two) = spread(listOf(pin("one", 77f, 91f), pin("two", 77f, 91f)), 25f)
        assertTrue("The pins overlap", (one.centre - two.centre).getDistance() > 24.9f)
    }

    @Test fun `A spread pin cannot lose its true place`() {
        val moved = spread(listOf(pin("one", 77f, 91f), pin("two", 78f, 91f)), 25f)
        assertEquals("The true place is lost", Offset(77f, 91f), moved.first().place)
    }

    @Test fun `A name cannot be written over another name`() {
        val spots = placed(
            listOf(
                MapName("one", listOf(Rect(10f, 10f, 60f, 25f))),
                MapName("two", listOf(Rect(30f, 12f, 90f, 27f), Rect(30f, 40f, 90f, 55f))),
            ),
            emptyList(),
            Rect(0f, 0f, 200f, 100f),
        )
        assertEquals("The second name is not moved away", 1, spots["two"])
    }

    @Test fun `A name without free space cannot be written`() {
        val spots = placed(
            listOf(MapName("one", listOf(Rect(10f, 10f, 60f, 25f)))),
            listOf(Rect(0f, 0f, 190f, 90f)),
            Rect(0f, 0f, 200f, 100f),
        )
        assertNull("The name covers a pin", spots["one"])
    }

    @Test fun `A name cannot be cut by the edge when another side is free`() {
        val spots = placed(
            listOf(MapName("one", listOf(Rect(170f, 10f, 230f, 25f), Rect(90f, 10f, 150f, 25f)))),
            emptyList(),
            Rect(0f, 0f, 200f, 100f),
        )
        assertEquals("The name is cut by the edge", 1, spots["one"])
    }

    @Test fun `A whole region cannot show a cut name`() {
        val spots = placed(listOf(MapName("one", listOf(Rect(170f, 10f, 230f, 25f)))), emptyList(), Rect(0f, 0f, 200f, 100f))
        assertNull("The cut name is written", spots["one"])
    }

    @Test fun `A map moved by hand cannot lose a name at its edge`() {
        val spots = placed(listOf(MapName("one", listOf(Rect(170f, 10f, 230f, 25f)))), emptyList(), Rect(0f, 0f, 200f, 100f), cut = true)
        assertEquals("The name is lost", 0, spots["one"])
    }

    @Test fun `A cut name cannot push out a whole one`() {
        val names = listOf(MapName("cut", listOf(Rect(170f, 10f, 230f, 25f))), MapName("whole", listOf(Rect(120f, 10f, 190f, 25f))))
        assertEquals("The whole name is pushed out", setOf("whole"), placed(names, emptyList(), Rect(0f, 0f, 200f, 100f), cut = true).keys)
    }

    @Test fun `A view from far away cannot show two pins for one country`() {
        val teas = listOf(tea("assam", "india", 95.1f, 27.5f), tea("uva", "srilanka", 81.1f, 6.9f), tea("nilgiri", "india", 76.7f, 11.3f))
        assertEquals("The country is not gathered", listOf("india", "uva"), gathered(teas, 5.3f).map { it.id })
    }

    @Test fun `A close view cannot hide a tea behind its country`() {
        val teas = listOf(tea("assam", "india", 95.1f, 27.5f), tea("nilgiri", "india", 76.7f, 11.3f))
        assertEquals("The teas are still gathered", listOf("assam", "nilgiri"), gathered(teas, 31f).map { it.id })
    }

    @Test fun `A press on the middle of a pin cannot be unclear`() {
        val pins = listOf(pin("one", 77f, 91f), pin("two", 106f, 91f))
        assertEquals("The press is unclear", listOf("one"), touched(pins, Offset(79f, 90f)).map { it.id })
    }

    @Test fun `A press between two pins cannot choose one by chance`() {
        val pins = listOf(pin("one", 77f, 91f), pin("two", 106f, 91f), pin("far", 177f, 91f))
        assertEquals("A tea is chosen by chance", listOf("one", "two"), touched(pins, Offset(90f, 93f)).map { it.id })
    }

    @Test fun `A press far from every pin cannot choose a tea`() {
        assertEquals("A far tea is chosen", emptyList<MapPin>(), touched(listOf(pin("one", 77f, 91f)), Offset(77f, 131f)))
    }

    @Test fun `Dragging cannot rearrange the pins`() {
        val camera = MapCamera(MapRegion("east", 116.3f, 24.1f, 120.7f, 28.3f)).apply { resize(Size(411f, 397f)) }
        val before = camera.arranged
        camera.slide(Offset(37f, -19f))
        assertEquals("The pins are arranged again", before, camera.arranged)
    }

    @Test fun `Turning the phone cannot lose the middle of a moved map`() {
        val region = MapRegion("east", 116.3f, 24.1f, 120.7f, 28.3f)
        val saver = MapCamera.saver(listOf(region))
        val camera = MapCamera(region).apply { resize(Size(411f, 397f)) }
        camera.slide(Offset(37f, -19f))
        val middle = (Offset(205.5f, 198.5f) - camera.frame.corner) / camera.frame.scale
        val saved = with(saver) { SaverScope { true }.save(camera) }
        val turned = checkNotNull(saver.restore(checkNotNull(saved))).apply { resize(Size(623f, 211f)) }
        assertTrue("The middle has moved", (turned.frame.shown(middle) - Offset(311.5f, 105.5f)).getDistance() < 0.1f)
    }

    @Test fun `A tea cannot stay hidden under its card`() {
        val camera = MapCamera(MapRegion("east", 116.3f, 24.1f, 120.7f, 28.3f)).apply { resize(Size(411f, 397f)) }
        camera.reveal(projected(118f, 24.3f), 0.5f)
        assertTrue("The tea is under the card", camera.frame.shown(projected(118f, 24.3f)).y < 198.5f)
    }

    private fun named(at: Offset): List<String> {
        val pins = listOf(pin("one", 43f, 71f), pin("two", 139f, 73f))
        return meant(pins, listOf(pins.first() to Rect(59f, 63f, 121f, 81f)), 13f, at).map { it.id }
    }

    @Test fun `A press on a name cannot open its neighbour`() {
        assertEquals("The neighbour is opened", listOf("one"), named(Offset(118f, 73f)))
    }

    @Test fun `A press on a pin cannot open a name beside it`() {
        assertEquals("The name is opened", listOf("two"), named(Offset(127f, 73f)))
    }

    @Test fun `A press just below a name cannot be lost`() {
        assertEquals("The press is lost", listOf("one"), named(Offset(89f, 87f)))
    }
}
