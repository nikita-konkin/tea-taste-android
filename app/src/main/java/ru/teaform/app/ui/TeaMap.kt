package ru.teaform.app.ui

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.PathParser
import kotlinx.serialization.Serializable
import ru.teaform.app.data.format

/** What is told about a tea in one language. */
@Serializable
data class TeaStory(val name: String, val created: String, val place: String, val story: String)

/** A famous tea and the place where it was created. */
@Serializable
data class MapTea(
    val id: String,
    val country: String,
    val type: String,
    val latitude: Float,
    val longitude: Float,
    val certainty: String,
    val source: String,
    val ru: TeaStory,
    val en: TeaStory,
    val zh: TeaStory,
) {
    fun told(locale: String) = when (locale) {
        "en" -> en
        "zh" -> zh
        else -> ru
    }
}

/** A named part of the map, in degrees. */
@Serializable
data class MapRegion(val id: String, val west: Float, val south: Float, val east: Float, val north: Float)

/** A tea type with the character that marks it on a pin. */
@Serializable
data class MapType(val slug: String, val glyph: String, val ru: String, val en: String, val zh: String) {
    fun display(locale: String) = when (locale) {
        "en" -> en
        "zh" -> zh
        else -> ru
    }
}

/** A province outline, with a name for the larger ones. */
@Serializable
data class MapProvince(
    val path: String,
    val longitude: Float? = null,
    val latitude: Float? = null,
    val ru: String? = null,
    val en: String? = null,
    val zh: String? = null,
) {
    fun display(locale: String) = when (locale) {
        "en" -> en
        "zh" -> zh
        else -> ru
    }
}

/** The land, the borders, and the rivers as path texts. */
@Serializable
data class MapOutline(val provinces: List<MapProvince>, val neighbours: List<String>, val rivers: List<String>)

/** The name of a province and its place in map units. */
data class ProvinceName(val text: String, val place: Offset)

/** The outline made ready for drawing. */
class MapLand(outline: MapOutline) {
    val provinces = outline.provinces.map { drawn(it.path) }
    val neighbours = outline.neighbours.map(::drawn)
    val rivers = outline.rivers.map(::drawn)

    private fun drawn(path: String) = PathParser().parsePathString(path).toPath().let { Shape(it) }

    /** A path with its bounds, which are slow to measure for every frame. */
    class Shape(val path: Path) {
        val bounds = path.getBounds()
    }
}

/** The site's tea map, stored in the app so that it works offline. */
@Serializable
data class TeaMap(
    val detail: Int,
    val world: String,
    val regions: List<MapRegion>,
    val types: List<MapType>,
    val home: Map<String, String>,
    val labels: Map<String, Map<String, String>>,
    val teas: List<MapTea>,
    val outline: MapOutline,
) {
    val land by lazy { MapLand(outline) }

    fun label(key: String, locale: String) = labels.getValue(locale).getValue(key)
    fun region(id: String) = regions.first { it.id == id }
    fun region(tea: MapTea) = region(home.getValue(tea.country))
    fun type(tea: MapTea) = types.first { it.slug == tea.type }
    fun provinces(locale: String) = outline.provinces.mapNotNull { province ->
        province.display(locale)?.let { name ->
            ProvinceName(name, projected(checkNotNull(province.longitude), checkNotNull(province.latitude)))
        }
    }

    companion object {
        fun load(context: Context): TeaMap = context.assets.open("tea-map.json")
            .bufferedReader().use { format.decodeFromString(it.readText()) }
    }
}
