package ru.teaform.app.ui

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.PathParser
import kotlinx.serialization.Serializable
import ru.teaform.app.data.format
import java.text.Normalizer

private val ACCENTS = Regex("\\p{M}+")

/** Leaves only what matters in a search: no spaces, signs, accents, or capitals. */
private fun plain(text: String) =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(ACCENTS, "").filter(Char::isLetterOrDigit).lowercase()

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
    val place get() = projected(longitude, latitude)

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

    /** All teas in an order where each next one is the closest not yet seen. */
    val walk by lazy {
        val left = teas.toMutableList()
        buildList {
            var here = left.removeAt(0)
            add(here)
            while (left.isNotEmpty()) {
                here = left.minBy { (it.place - here.place).getDistance() }
                left.remove(here)
                add(here)
            }
        }
    }
    private val searched by lazy {
        teas.associateWith { tea ->
            val names = listOf(tea.ru, tea.en, tea.zh).map(TeaStory::name)
            val rest = listOf(tea.ru, tea.en, tea.zh).map(TeaStory::place) + type(tea).let { listOf(it.ru, it.en, it.zh) } +
                labels.values.map { it.getValue("map.country.${tea.country}") }
            names.joinToString("|", transform = ::plain) to rest.joinToString("|", transform = ::plain)
        }
    }

    /** The teas that match a search in any language, those with a matching name first. */
    fun found(query: String): List<MapTea> {
        val whole = plain(query)
        val words = query.split(' ').map(::plain).filter(String::isNotEmpty)
        return teas.filter { tea ->
            val (names, rest) = searched.getValue(tea)
            whole in names || words.all { it in names || it in rest }
        }.sortedBy { whole !in searched.getValue(it).first }
    }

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
