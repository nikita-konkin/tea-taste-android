package ru.teaform.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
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
import ru.teaform.app.R
import ru.teaform.app.ui.theme.isExpandedWidth
import ru.teaform.app.ui.theme.isLowWindow
import kotlin.math.abs

private const val VISIBLE = 0.55f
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

/** A name with the place of its top left corner on the scaled map. */
private class WrittenName(val text: TextLayoutResult, val corner: Offset, val province: Boolean)

/** Where the reader is on the map, which tea is open, and which types are hidden. */
@Stable
internal class MapPlace(val camera: MapCamera, chosen: MutableState<String?>, hidden: MutableState<List<String>>) {
    var chosen by chosen
    var hidden by hidden
}

/** Keeps the place on the map; call it above any layout that changes when the phone turns. */
@Composable
internal fun rememberMapPlace(map: TeaMap): MapPlace {
    val camera = rememberSaveable(saver = MapCamera.saver(map.regions)) { MapCamera(map.region(map.world)) }
    val chosen = rememberSaveable { mutableStateOf<String?>(null) }
    val hidden = rememberSaveable { mutableStateOf(emptyList<String>()) }
    return remember(camera, chosen, hidden) { MapPlace(camera, chosen, hidden) }
}

/** Shows where famous teas were created, without needing the internet. */
@Composable
internal fun TeaMapScreen(
    map: TeaMap,
    locale: String,
    openSource: (String) -> Unit,
    modifier: Modifier = Modifier,
    place: MapPlace = rememberMapPlace(map),
) {
    val camera = place.camera
    var listing by rememberSaveable { mutableStateOf(false) }
    var filtering by rememberSaveable { mutableStateOf(false) }
    val wide = isExpandedWidth()
    val low = isLowWindow()
    val tea = map.teas.firstOrNull { it.id == place.chosen }
    fun choose(next: MapTea) {
        place.chosen = next.id
        camera.reveal(projected(next.longitude, next.latitude), if (wide) 1f else VISIBLE)
    }
    fun find(next: MapTea) {
        place.hidden -= next.type
        listing = false
        camera.open(map.region(next))
        choose(next)
    }
    BackHandler(enabled = tea != null) { place.chosen = null }

    val view: @Composable (Modifier) -> Unit = { space ->
        MapView(
            map = map,
            teas = remember(map, place.hidden) { map.teas.filter { it.type !in place.hidden } },
            locale = locale,
            camera = camera,
            chosen = place.chosen,
            choose = ::choose,
            leave = { place.chosen = null },
            modifier = space,
        )
    }
    val controls: @Composable () -> Unit = {
        MapControls(map, locale, camera, showList = { listing = true }.takeIf { !wide }, showTypes = { filtering = true })
    }
    if (wide) {
        Row(modifier.fillMaxSize()) {
            view(Modifier.weight(0.58f).fillMaxHeight())
            Column(Modifier.weight(0.42f).fillMaxHeight()) {
                Box(Modifier.weight(1f)) {
                    if (tea == null) TeaList(map, locale, ::find) else TeaCard(map, tea, locale, openSource, close = { place.chosen = null })
                }
                if (tea == null || !low) controls()
            }
        }
    } else {
        BoxWithConstraints(modifier.fillMaxSize()) {
            Column {
                view(Modifier.weight(1f).fillMaxWidth())
                controls()
            }
            if (tea != null) {
                Surface(
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxHeight * 0.5f),
                    shape = MaterialTheme.shapes.extraLarge.copy(
                        bottomStart = CornerSize(0.dp),
                        bottomEnd = CornerSize(0.dp),
                    ),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shadowElevation = 8.dp,
                ) { TeaCard(map, tea, locale, openSource, close = { place.chosen = null }) }
            }
        }
    }
    if (listing) {
        PickerSheet(map.label("map.list", locale), { listing = false }) { TeaList(map, locale, ::find) }
    }
    if (filtering) {
        PickerSheet(map.label("map.types", locale), { filtering = false }) {
            TypeFilter(map, locale, place.hidden) { type ->
                place.hidden = if (type in place.hidden) place.hidden - type else place.hidden + type
                if (tea != null && tea.type in place.hidden) place.chosen = null
            }
        }
    }
}

@Composable
private fun MapControls(map: TeaMap, locale: String, camera: MapCamera, showList: (() -> Unit)?, showTypes: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(map.regions, key = MapRegion::id) { region ->
                    FilterChip(
                        selected = camera.region == region,
                        onClick = { camera.open(region) },
                        label = { Text(map.label(region.id, locale)) },
                        modifier = Modifier.testTag(region.id),
                    )
                }
            }
            Row(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                FlowRow(Modifier.weight(1f)) {
                    if (showList != null) Box(Modifier.testTag("allTeas")) { SideButton(stringResource(R.string.map_all_teas), run = showList) }
                    Box(Modifier.testTag("mapTypes")) { SideButton(stringResource(R.string.map_tea_types), run = showTypes) }
                }
                FilledTonalIconButton({ camera.zoom(1 / 1.6f) }, Modifier.size(THUMB_HEIGHT)) {
                    Icon(Icons.Rounded.Remove, map.label("map.zoomOut", locale))
                }
                Spacer(Modifier.size(8.dp))
                FilledTonalIconButton({ camera.zoom(1.6f) }, Modifier.size(THUMB_HEIGHT)) {
                    Icon(Icons.Rounded.Add, map.label("map.zoomIn", locale))
                }
                Spacer(Modifier.size(8.dp))
            }
        }
    }
}

@Composable
private fun MapView(
    map: TeaMap,
    teas: List<MapTea>,
    locale: String,
    camera: MapCamera,
    chosen: String?,
    choose: (MapTea) -> Unit,
    leave: () -> Unit,
    modifier: Modifier,
) {
    val density = LocalDensity.current
    val colors = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) DARK_MAP else LIGHT_MAP
    val label = map.label("map.label", locale)
    val left by rememberUpdatedState(leave)
    Box(
        modifier.clipToBounds().background(colors.water).testTag("teaMap")
            .semantics { contentDescription = label }
            .onSizeChanged { camera.resize(Size(it.width / density.density, it.height / density.density)) }
            .pointerInput(camera) {
                moves { focus, step, factor ->
                    if (factor != 1f) camera.zoom(factor, focus / this.density)
                    camera.slide(step / this.density)
                }
            }
            .pointerInput(camera) {
                detectTapGestures { left() }
            },
    ) {
        if (camera.size == Size.Zero) return@Box
        val arranged = camera.arranged
        val groups = remember(teas, arranged.scale) { gathered(teas, arranged.scale) }
        val far = groups.any(MapPin::shared)
        val radius = if (far) 16f else 13f
        val pins = remember(groups) { spread(groups, 2 * radius + 3) }
        val names = writtenNames(map, pins, locale, camera, chosen, radius, colors)
        Canvas(Modifier.fillMaxSize()) {
            land(map.land, map.detail, camera.frame, colors)
            leads(pins, camera.frame, colors)
        }
        pins.forEach { pin ->
            key(pin.id) {
                Pin(
                    map = map,
                    pin = pin,
                    name = pinName(map, pin, locale),
                    locale = locale,
                    radius = radius.dp,
                    chosen = pin.id == chosen,
                    place = { ((pin.centre + camera.frame.corner) * density.density).round() },
                ) { if (pin.shared) camera.open(map.region(pin.teas.first())) else choose(pin.teas.first()) }
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            names.forEach { name ->
                val corner = (name.corner + camera.frame.corner) * this.density
                drawText(name.text, colors.halo, corner, drawStyle = Stroke(3.dp.toPx(), join = StrokeJoin.Round))
                drawText(name.text, if (name.province) colors.province else colors.ink, corner, drawStyle = Fill)
            }
        }
    }
}

/**
 * Reports dragging and pinching before the pins see the fingers. The standard
 * detector gives up when a second finger lands on a pin, because the pin takes
 * the press for itself.
 */
private suspend fun PointerInputScope.moves(move: (focus: Offset, step: Offset, factor: Float) -> Unit) = awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    var far = Offset.Zero
    var stretch = 1f
    var moving = false
    do {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val step = event.calculatePan()
        val factor = event.calculateZoom()
        far += step
        stretch *= factor
        moving = moving || far.getDistance() > viewConfiguration.touchSlop ||
            abs(1 - stretch) * event.calculateCentroidSize(useCurrent = false) > viewConfiguration.touchSlop
        if (moving) {
            if (step != Offset.Zero || factor != 1f) move(event.calculateCentroid(useCurrent = false), step, factor)
            event.changes.forEach { it.consume() }
        }
    } while (event.changes.any { it.pressed })
}

private fun pinName(map: TeaMap, pin: MapPin, locale: String) =
    if (pin.shared) map.label("map.country.${pin.id}", locale) else pin.teas.first().told(locale).name

/** Measures the names and finds free space for them around the pins. */
@Composable
private fun writtenNames(
    map: TeaMap,
    pins: List<MapPin>,
    locale: String,
    camera: MapCamera,
    chosen: String?,
    radius: Float,
    colors: MapColors,
): List<WrittenName> {
    val measurer = rememberTextMeasurer(cacheSize = 256)
    val density = LocalDensity.current.density
    val arranged = camera.arranged
    val provinces = remember(map, locale) { map.provinces(locale) }
    val cut = camera.region == null
    return remember(pins, arranged, camera.size, chosen, locale, colors, cut) {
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
            WrittenName(written.getValue(it.id), it.options[spots.getValue(it.id)].topLeft, !it.id.startsWith("pin-"))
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
    name: String,
    locale: String,
    radius: Dp,
    chosen: Boolean,
    place: () -> IntOffset,
    open: () -> Unit,
) {
    val tea = pin.teas.first()
    val told = if (pin.shared) map.label("map.shared", locale).replace("{country}", name).replace("{n}", pin.teas.size.toString()) else name
    Box(
        Modifier.offset { place() - IntOffset(radius.roundToPx(), radius.roundToPx()) }.size(radius * 2)
            .clickable(role = Role.Button, onClick = open)
            .semantics { selected = chosen }
            .testTag("pin-${pin.id}"),
    ) {
        Disc(
            glyph = if (pin.shared) pin.teas.size.toString() else map.type(tea).glyph,
            colors = if (pin.shared) SHARED_COLORS else TYPE_COLORS.getValue(tea.type),
            disputed = !pin.shared && tea.certainty == "disputed",
            chosen = chosen,
            modifier = Modifier.fillMaxSize().clearAndSetSemantics { contentDescription = told },
            letter = radius,
        )
    }
}

/** A round mark with the character of a tea type or the number of teas. */
@Composable
private fun Disc(glyph: String, colors: Pair<Color, Color>, disputed: Boolean, chosen: Boolean, letter: Dp, modifier: Modifier) {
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

@Composable
private fun TeaCard(map: TeaMap, tea: MapTea, locale: String, openSource: (String) -> Unit, close: () -> Unit) {
    val story = tea.told(locale)
    Box(Modifier.testTag("teaCard").semantics { paneTitle = story.name }) {
        key(tea.id) {
            Column(
                Modifier.testTag("teaStory").verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = THUMB_HEIGHT + 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Section(story.name)
                if (locale != "zh") Text(tea.zh.name, style = MaterialTheme.typography.titleMedium)
                Text("${map.type(tea).display(locale)} · ${story.created}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(story.place, style = MaterialTheme.typography.titleSmall)
                Text(story.story, style = MaterialTheme.typography.bodyLarge)
                Text(map.label("map.${tea.certainty}", locale), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            Arrangement.SpaceBetween,
        ) {
            FilledTonalButton({ openSource(tea.source) }, Modifier.heightIn(min = THUMB_HEIGHT).testTag("teaSource")) {
                Text(stringResource(R.string.map_source), style = MaterialTheme.typography.titleMedium)
            }
            MainButton(MainAction(stringResource(R.string.map_close), "closeTea", run = close))
        }
    }
}

@Composable
private fun TeaList(map: TeaMap, locale: String, find: (MapTea) -> Unit) {
    LazyColumn(Modifier.fillMaxWidth().testTag("teaList")) {
        items(map.teas, key = MapTea::id) { tea ->
            val story = tea.told(locale)
            Column(
                Modifier.clickable(role = Role.Button) { find(tea) }.thumb()
                    .padding(horizontal = 12.dp, vertical = 8.dp).testTag("tea-${tea.id}"),
            ) {
                Text(story.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    "${story.created} · ${story.place}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun TypeFilter(map: TeaMap, locale: String, hidden: List<String>, toggle: (String) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        map.types.forEach { type ->
            val shown = type.slug !in hidden
            Row(
                Modifier.toggleable(shown, role = Role.Checkbox) { toggle(type.slug) }.thumb().testTag("type-${type.slug}"),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Disc(type.glyph, TYPE_COLORS.getValue(type.slug), disputed = false, chosen = false, letter = 15.dp, Modifier.size(30.dp).clearAndSetSemantics {})
                Text(type.display(locale), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Checkbox(shown, onCheckedChange = null)
            }
        }
        listOf("map.lead", "map.legend", "map.credits").forEach {
            Text(
                map.label(it, locale),
                Modifier.padding(vertical = 6.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
