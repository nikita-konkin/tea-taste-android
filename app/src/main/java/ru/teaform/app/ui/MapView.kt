package ru.teaform.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.sp

private val TYPE_COLORS = mapOf(
    "zelenyy-chay" to (Color(0xFF3F8F3A) to Color.White),
    "belyy-chay" to (Color(0xFFF6F1E4) to Color(0xFF3B372C)),
    "zheltyy-chay" to (Color(0xFFE3B21C) to Color(0xFF2B2100)),
    "ulun" to (Color(0xFF2B74A6) to Color.White),
    "krasnyy-chay" to (Color(0xFFB8372C) to Color.White),
    "chernyy-chay" to (Color(0xFF33302D) to Color.White),
    "puer" to (Color(0xFF8A5A34) to Color.White),
)

private val SHARED_COLORS = Color(0xFF1D5C41) to Color.White

private val OPEN_KEYS = setOf(Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar)

internal fun typeColors(type: String) = TYPE_COLORS.getValue(type)

/** The colours of the drawn land for a light or a dark screen. */
private class MapColors(
    val water: Color,
    val land: Color,
    val border: Color,
    val neighbour: Color,
    val edge: Color,
    val river: Color,
    val province: Color,
    val ink: Color,
    val halo: Color,
)

private val LIGHT_MAP = MapColors(
    Color(0xFFB9D3DA), Color(0xFFE4EDDB), Color(0xFFA9BF9F), Color(0xFFDFE1DC), Color(0xFFC3C8C1),
    Color(0xFF8FB9C9), Color(0xFF5C6F5F), Color(0xFF14281F), Color(0xFFF2F7ED),
)
private val DARK_MAP = MapColors(
    Color(0xFF12262E), Color(0xFF2C3D33), Color(0xFF4C6353), Color(0xFF262F2A), Color(0xFF3D4942),
    Color(0xFF2F5563), Color(0xFF9DB3A2), Color(0xFFEAF3EC), Color(0xFF101813),
)

/** A name with the place of its top left corner on the scaled map; the name of a province has no pin. */
private class WrittenName(val text: TextLayoutResult, val corner: Offset, val pin: MapPin?) {
    fun box(density: Float) = Rect(corner, Size(text.size.width / density, text.size.height / density))
}

/** Draws the map with its pins and tells which pins a press could mean. */
@Composable
internal fun MapView(
    map: TeaMap,
    teas: List<MapTea>,
    locale: String,
    camera: MapCamera,
    chosen: String?,
    press: (List<MapPin>) -> Unit,
    modifier: Modifier,
) {
    val density = LocalDensity.current
    val colors = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) DARK_MAP else LIGHT_MAP
    val label = map.label("map.label", locale)
    val pins = remember(teas, camera.arranged.scale) { arranged(teas, camera.arranged.scale) }
    val radius = radius(pins)
    val names = if (camera.size == Size.Zero) emptyList() else writtenNames(map, pins, locale, camera, chosen, radius)
    val pressed by rememberUpdatedState { at: Offset ->
        val place = at / density.density - camera.frame.corner
        press(meant(pins, names.mapNotNull { name -> name.pin?.let { it to name.box(density.density) } }, radius, place))
    }
    Box(
        modifier.clipToBounds().background(colors.water).testTag("teaMap")
            .semantics { contentDescription = label }
            .onSizeChanged { camera.resize(Size(it.width / density.density, it.height / density.density)) }
            .pointerInput(camera) { detectTapGestures { pressed(it) } }
            .pointerInput(camera) {
                detectTransformGestures { focus, step, factor, _ ->
                    if (factor != 1f) camera.zoom(factor, focus / this.density)
                    camera.slide(step / this.density)
                }
            },
    ) {
        if (camera.size == Size.Zero) return@Box
        Canvas(Modifier.fillMaxSize()) {
            land(map.land, map.detail, camera.frame, colors)
            leads(pins, camera.frame, colors)
        }
        pins.forEach { pin ->
            key(pin.id) {
                Pin(
                    map = map,
                    pin = pin,
                    locale = locale,
                    radius = radius.dp,
                    chosen = pin.id == chosen,
                    place = { ((pin.centre + camera.frame.corner) * density.density).round() },
                ) { press(listOf(pin)) }
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            names.forEach { name ->
                val corner = (name.corner + camera.frame.corner) * this.density
                drawText(name.text, colors.halo, corner, drawStyle = Stroke(3.dp.toPx(), join = StrokeJoin.Round))
                drawText(name.text, if (name.pin == null) colors.province else colors.ink, corner, drawStyle = Fill)
            }
        }
    }
}

private fun radius(pins: List<MapPin>) = if (pins.any(MapPin::shared)) 16f else 13f

internal fun arranged(teas: List<MapTea>, scale: Float) = gathered(teas, scale).let { spread(it, 2 * radius(it) + 3) }

internal fun pinName(map: TeaMap, pin: MapPin, locale: String) =
    if (pin.shared) map.label("map.country.${pin.id}", locale) else pin.teas.first().told(locale).name

private fun pinText(map: TeaMap, pin: MapPin, locale: String) = pinName(map, pin, locale).let { name ->
    if (pin.shared) map.label("map.shared", locale).replace("{country}", name).replace("{n}", pin.teas.size.toString()) else name
}

/** Measures the names and finds free space for them around the pins. */
@Composable
private fun writtenNames(
    map: TeaMap,
    pins: List<MapPin>,
    locale: String,
    camera: MapCamera,
    chosen: String?,
    radius: Float,
): List<WrittenName> {
    val measurer = rememberTextMeasurer(cacheSize = 256)
    val density = LocalDensity.current.density
    val arranged = camera.arranged
    val provinces = remember(map, locale) { map.provinces(locale) }
    val cut = camera.region == null
    return remember(pins, arranged, camera.size, chosen, locale, cut) {
        val texts = pins.associate { it.id to measurer.measure(pinName(map, it, locale), TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold)) }
        val regions = if (pins.any(MapPin::shared)) emptyMap() else
            provinces.associate { it to measurer.measure(it.text, TextStyle(fontSize = 11.sp, letterSpacing = 0.4.sp)) }
        fun TextLayoutResult.box(centre: Offset) = Size(size.width / density, size.height / density)
            .let { Rect(centre - it.center, it) }
        val names = pins.sortedByDescending { it.id == chosen }.map { pin ->
            val text = texts.getValue(pin.id)
            val side = radius + 4 + text.size.width / density / 2
            val above = radius + 2 + text.size.height / density / 2
            MapName("pin-${pin.id}", listOf(Offset(side, 0f), Offset(-side, 0f), Offset(0f, -above), Offset(0f, above)).map { text.box(pin.centre + it) })
        } + regions.map { (province, text) ->
            MapName(province.text, listOf(0f, 16f, -16f, 32f, -32f).map { text.box(province.place * arranged.scale + Offset(0f, it)) })
        }
        val spots = placed(names, pins.map { Rect(it.centre, radius + 1) }, camera.size.toRect().translate(-arranged.corner), cut)
        val written = pins.associate { "pin-${it.id}" to texts.getValue(it.id) } + regions.mapKeys { it.key.text }
        names.filter { it.id in spots }.map {
            WrittenName(written.getValue(it.id), it.options[spots.getValue(it.id)].topLeft, pins.firstOrNull { pin -> it.id == "pin-${pin.id}" })
        }
    }
}

private fun DrawScope.land(land: MapLand, detail: Int, frame: MapFrame, colors: MapColors) {
    val scale = frame.scale * density / detail
    val corner = frame.corner * density
    val view = Rect(-corner / scale, size / scale)
    val thin = Stroke(0.8.dp.toPx() / scale)
    withTransform({
        translate(corner.x, corner.y)
        scale(scale, scale, Offset.Zero)
    }) {
        fun List<MapLand.Shape>.seen() = filter { it.bounds.overlaps(view) }
        land.neighbours.seen().forEach {
            drawPath(it.path, colors.neighbour)
            drawPath(it.path, colors.edge, style = thin)
        }
        land.provinces.seen().forEach {
            drawPath(it.path, colors.land)
            drawPath(it.path, colors.border, style = thin)
        }
        land.rivers.seen().forEach { drawPath(it.path, colors.river, style = Stroke(1.2.dp.toPx() / scale)) }
    }
}

private fun DrawScope.leads(pins: List<MapPin>, frame: MapFrame, colors: MapColors) {
    pins.filter { (it.centre - it.place).getDistance() > 4 }.forEach { pin ->
        val place = (pin.place + frame.corner) * density
        drawLine(colors.ink.copy(alpha = 0.6f), place, (pin.centre + frame.corner) * density, 1.dp.toPx())
        drawCircle(colors.ink, 2.5.dp.toPx(), place)
    }
}

@Composable
private fun Pin(
    map: TeaMap,
    pin: MapPin,
    locale: String,
    radius: Dp,
    chosen: Boolean,
    place: () -> IntOffset,
    open: () -> Unit,
) {
    val told = pinText(map, pin, locale)
    val touch = remember { MutableInteractionSource() }
    val focused by touch.collectIsFocusedAsState()
    Box(
        Modifier.offset { place() - IntOffset(radius.roundToPx(), radius.roundToPx()) }.size(radius * 2)
            .onKeyEvent { event ->
                val pressed = event.type == KeyEventType.KeyUp && event.key in OPEN_KEYS
                if (pressed) open()
                pressed
            }
            .focusable(interactionSource = touch)
            .semantics {
                role = Role.Button
                selected = chosen
                contentDescription = told
                onClick { open(); true }
            }
            .testTag("pin-${pin.id}"),
    ) {
        PinDisc(map, pin, radius, Modifier.fillMaxSize().clearAndSetSemantics {}, chosen || focused)
    }
}

/** The mark of a pin: the number of its teas, or the character of the only one. */
@Composable
internal fun PinDisc(map: TeaMap, pin: MapPin, letter: Dp, modifier: Modifier, chosen: Boolean = false) {
    val tea = pin.teas.first()
    Disc(
        glyph = if (pin.shared) pin.teas.size.toString() else map.type(tea).glyph,
        colors = if (pin.shared) SHARED_COLORS else typeColors(tea.type),
        disputed = !pin.shared && tea.certainty == "disputed",
        chosen = chosen,
        letter = letter,
        modifier = modifier,
    )
}

/** A round mark with the character of a tea type or the number of teas. */
@Composable
internal fun Disc(glyph: String, colors: Pair<Color, Color>, disputed: Boolean, chosen: Boolean, letter: Dp, modifier: Modifier) {
    val (fill, ink) = colors
    Box(
        modifier.drawBehind {
            val width = (if (chosen) 3 else 2).dp.toPx()
            val dashes = PathEffect.dashPathEffect(floatArrayOf(3.5.dp.toPx(), 2.5.dp.toPx())).takeIf { disputed && !chosen }
            val ring = when {
                chosen -> Color(0xFF14281F)
                disputed -> fill
                fill.luminance() > 0.8f -> Color(0xFF8D8673)
                else -> Color.White
            }
            if (chosen) drawCircle(Color.White, size.minDimension / 2 + 2.dp.toPx())
            drawCircle(if (disputed) Color.White else fill)
            drawCircle(ring, (size.minDimension - width) / 2, style = Stroke(width, pathEffect = dashes))
        },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            glyph,
            color = if (disputed) Color(0xFF1D3D32) else ink,
            fontSize = with(LocalDensity.current) { letter.toSp() },
            lineHeight = with(LocalDensity.current) { letter.toSp() },
            fontWeight = FontWeight.Medium,
        )
    }
}
