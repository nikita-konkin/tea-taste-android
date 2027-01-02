package ru.teaform.app.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

internal const val CLOSE_VIEW = 9f
private const val CLOSEST = 600f
private const val FARTHEST = 2f
private const val ROUNDS = 300
private const val REACH = 26f
private const val DOUBT = 12f
private val SHRINK = cos(28 * PI / 180).toFloat()

/** The place on the flat map, in the same units as the site's outline. */
internal fun projected(longitude: Float, latitude: Float) = Offset((longitude - 97f) * SHRINK, 37f - latitude)

/** The part of the map on the screen: map units times the scale, then moved. */
internal data class MapFrame(val scale: Float, val x: Float, val y: Float) {
    val corner get() = Offset(x, y)
    fun shown(place: Offset) = place * scale + corner
    fun moved(step: Offset) = copy(x = x + step.x, y = y + step.y)
    fun zoomed(factor: Float, focus: Offset): MapFrame {
        val next = (scale * factor).coerceIn(FARTHEST, CLOSEST)
        val corner = focus - (focus - corner) * (next / scale)
        return MapFrame(next, corner.x, corner.y)
    }
}

/** The frame that shows a whole region, or its middle when `least` is closer. */
internal fun fitted(region: MapRegion, size: Size, margin: Float, least: Float = FARTHEST): MapFrame {
    val area = Rect(projected(region.west, region.north), projected(region.east, region.south))
    val scale = max(least, min((size.width - 2 * margin) / area.width, (size.height - 2 * margin) / area.height))
    return MapFrame(scale, size.width / 2 - scale * area.center.x, size.height / 2 - scale * area.center.y)
}

/** One pin with its teas; `place` is the true place and `centre` is where it is drawn. */
internal data class MapPin(val id: String, val teas: List<MapTea>, val place: Offset, val centre: Offset) {
    val shared get() = teas.size > 1
}

/** Gives the teas of one country a single pin when the map is seen from far away. */
internal fun gathered(teas: List<MapTea>, scale: Float): List<MapPin> {
    val groups = if (scale >= CLOSE_VIEW) teas.map(::listOf) else teas.groupBy(MapTea::country).values
    return groups.map { group ->
        val middle = projected(
            group.map(MapTea::longitude).average().toFloat(),
            group.map(MapTea::latitude).average().toFloat(),
        ) * scale
        MapPin(if (group.size > 1) group.first().country else group.first().id, group, middle, middle)
    }
}

/**
 * Pushes pins apart until their centres are `gap` from each other. Each pin
 * starts a hair away from its place, in its own direction, because two teas
 * from one village would have no way to part.
 */
internal fun spread(pins: List<MapPin>, gap: Float): List<MapPin> {
    val x = FloatArray(pins.size) { pins[it].place.x + cos(it * 2.4f) / 2 }
    val y = FloatArray(pins.size) { pins[it].place.y + sin(it * 2.4f) / 2 }
    var round = 0
    do {
        var crowded = false
        for (one in pins.indices) for (two in one + 1 until pins.size) {
            val step = Offset(x[two] - x[one], y[two] - y[one])
            val distance = max(step.getDistance(), 0.01f)
            if (distance >= gap - 0.05f) continue
            val push = step * ((gap - distance) / 2 / distance)
            x[one] -= push.x
            y[one] -= push.y
            x[two] += push.x
            y[two] += push.y
            crowded = true
        }
        round += 1
    } while (crowded && round < ROUNDS)
    return pins.mapIndexed { index, pin -> pin.copy(centre = Offset(x[index], y[index])) }
}

/** The pins that a press may mean: the closest one and those almost as close. */
internal fun touched(pins: List<MapPin>, at: Offset): List<MapPin> {
    val near = pins.map { it to (it.centre - at).getDistance() }.filter { it.second <= REACH }.sortedBy { it.second }
    return near.filter { it.second - near.first().second < DOUBT }.map { it.first }
}

/** The pins meant by a press: a mark or a name right under the finger wins over its neighbours. */
internal fun meant(pins: List<MapPin>, names: List<Pair<MapPin, Rect>>, radius: Float, at: Offset): List<MapPin> {
    val marked = pins.any { (it.centre - at).getDistance() <= radius }
    fun named(slack: Float) = names.firstOrNull { it.second.inflate(slack).contains(at) }?.first
    val exact = if (marked) null else named(0f)
    return exact?.let(::listOf) ?: touched(pins, at).ifEmpty { listOfNotNull(named(8f)) }
}

/** A name and the boxes where it may be written, the best one first. */
internal data class MapName(val id: String, val options: List<Rect>)

/**
 * Picks a free box for each name, first come first served. Boxes that the edge
 * of the screen would cut are left for the end, and used only when `cut` is set.
 */
internal fun placed(names: List<MapName>, busy: List<Rect>, view: Rect, cut: Boolean = false): Map<String, Int> {
    val taken = busy.toMutableList()
    val spots = mutableMapOf<String, Int>()
    fun fill(fits: (Rect) -> Boolean) = names.filter { it.id !in spots }.forEach { (id, options) ->
        val chosen = options.indices.firstOrNull { index -> fits(options[index]) && taken.none(options[index]::overlaps) }
        if (chosen != null) {
            taken.add(options[chosen])
            spots[id] = chosen
        }
    }
    fill { !it.overlaps(view) || it.intersect(view) == it }
    if (cut) fill { true }
    return spots
}

/**
 * What the reader is looking at: a whole region, or a frame moved by hand.
 * `arranged` is the frame the pins were last arranged for; dragging keeps it,
 * so that pins and names do not jump under the finger.
 */
@Stable
internal class MapCamera(region: MapRegion?, free: MapFrame = MapFrame(FARTHEST, 0f, 0f), size: Size = Size.Zero) {
    var region by mutableStateOf(region)
        private set
    var size by mutableStateOf(size)
        private set
    private var hand by mutableStateOf(free)
    private var still by mutableStateOf(free)
    val frame get() = region?.let(::whole) ?: hand
    val arranged get() = region?.let(::whole) ?: still

    private fun whole(region: MapRegion) =
        if (region.east - region.west > WIDE) fitted(region, size, 20f) else fitted(region, size, 28f, CLOSE_VIEW)

    fun resize(next: Size) {
        if (region == null && size != Size.Zero) {
            val step = Offset(next.width - size.width, next.height - size.height) / 2f
            hand = hand.moved(step)
            still = still.moved(step)
        }
        size = next
    }

    fun open(next: MapRegion) {
        region = next
    }

    fun slide(step: Offset) {
        val next = frame.moved(step)
        still = arranged
        hand = next
        region = null
    }

    fun zoom(factor: Float, focus: Offset = size.center) {
        hand = frame.zoomed(factor, focus)
        still = hand
        region = null
    }

    /** Brings a place into the upper `part` of the screen, away from the edges. */
    fun reveal(place: Offset, part: Float) {
        val (x, y) = frame.shown(place)
        fun nearest(value: Float, length: Float) = value.coerceIn(min(EDGE, length / 2), max(length - EDGE, length / 2))
        val step = Offset(nearest(x, size.width) - x, nearest(y, size.height * part) - y)
        if (step != Offset.Zero) slide(step)
    }

    companion object {
        private const val WIDE = 60f
        private const val EDGE = 44f

        fun saver(regions: List<MapRegion>) = Saver<MapCamera, List<Any>>(
            save = { listOf(it.region?.id.orEmpty(), it.hand.scale, it.hand.x, it.hand.y, it.size.width, it.size.height) },
            restore = { saved ->
                val (scale, x, y, width, height) = saved.drop(1).map { it as Float }
                MapCamera(regions.firstOrNull { it.id == saved[0] }, MapFrame(scale, x, y), Size(width, height))
            },
        )
    }
}
