package ru.teaform.app.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import ru.teaform.app.R
import ru.teaform.app.ui.theme.isExpandedWidth
import ru.teaform.app.ui.theme.isLowWindow

private const val VISIBLE = 0.55f

/** Where the reader is on the map, which tea is open, which types are hidden, and which pins a press left in doubt. */
@Stable
internal class MapPlace(
    val camera: MapCamera,
    chosen: MutableState<String?>,
    hidden: MutableState<List<String>>,
    unclear: MutableState<List<String>>,
) {
    var chosen by chosen
    var hidden by hidden
    var unclear by unclear
}

/** Keeps the place on the map; call it above any layout that changes when the phone turns. */
@Composable
internal fun rememberMapPlace(map: TeaMap): MapPlace {
    val camera = rememberSaveable(saver = MapCamera.saver(map.regions)) { MapCamera(map.region(map.world)) }
    val chosen = rememberSaveable { mutableStateOf<String?>(null) }
    val hidden = rememberSaveable { mutableStateOf(emptyList<String>()) }
    val unclear = rememberSaveable { mutableStateOf(emptyList<String>()) }
    return remember(camera, chosen, hidden, unclear) { MapPlace(camera, chosen, hidden, unclear) }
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
    fun pins() = camera.arranged.scale.let { scale -> arranged(map.teas.filter { it.type !in place.hidden }, scale) }
    fun choose(next: MapTea) {
        place.chosen = next.id
        camera.reveal(pins().first { next in it.teas }.centre / camera.arranged.scale, if (wide) 1f else VISIBLE)
    }
    fun find(next: MapTea) {
        place.hidden -= next.type
        listing = false
        camera.open(map.region(next))
        choose(next)
    }
    fun open(pin: MapPin) {
        place.unclear = emptyList()
        if (pin.shared) camera.open(map.region(pin.teas.first())) else choose(pin.teas.first())
    }
    fun walk(step: Int) {
        val shown = map.walk.filter { it.type !in place.hidden }
        val next = shown[(shown.indexOf(tea) + step).mod(shown.size)]
        if (camera.frame.scale < CLOSE_VIEW) camera.open(map.region(next))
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
            press = { pins ->
                when (pins.size) {
                    0 -> place.chosen = null
                    1 -> open(pins.single())
                    else -> place.unclear = pins.map(MapPin::id)
                }
            },
            modifier = space,
        )
    }
    val controls: @Composable () -> Unit = {
        MapControls(map, locale, camera, showList = { listing = true }, showTypes = { filtering = true })
    }
    if (wide) {
        Row(modifier.fillMaxSize()) {
            view(Modifier.weight(0.58f).fillMaxHeight())
            Column(Modifier.weight(0.42f).fillMaxHeight()) {
                Box(Modifier.weight(1f)) {
                    if (tea == null) TeaList(map.teas, locale, find = ::find) else TeaCard(map, tea, locale, openSource, ::walk, close = { place.chosen = null })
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
                ) { TeaCard(map, tea, locale, openSource, ::walk, close = { place.chosen = null }) }
            }
        }
    }
    if (listing) {
        TeaSearch(map, locale, { listing = false }, ::find)
    }
    val unclear = remember(place.unclear) { if (place.unclear.isEmpty()) emptyList() else pins().filter { it.id in place.unclear } }
    if (unclear.isNotEmpty()) NearbyTeas(map, unclear, locale, { place.unclear = emptyList() }, ::open)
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
private fun MapControls(map: TeaMap, locale: String, camera: MapCamera, showList: () -> Unit, showTypes: () -> Unit) {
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
                    Box(Modifier.testTag("allTeas")) { SideButton(stringResource(R.string.map_find_tea), run = showList) }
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
