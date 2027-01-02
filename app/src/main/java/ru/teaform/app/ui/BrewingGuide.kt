package ru.teaform.app.ui

import android.content.Context
import kotlinx.serialization.Serializable
import ru.teaform.app.data.format

@Serializable
internal data class Told(val ru: String, val en: String, val zh: String) {
    fun display(locale: String) = when (locale) {
        "en" -> en
        "zh" -> zh
        else -> ru
    }
}

/** A Chinese source that anyone can open. */
@Serializable
internal data class BrewingSource(val url: String, val name: Told)

/** One way to brew: ranges of grams, degrees and seconds, each taken from the quote. */
@Serializable
internal data class BrewingWay(
    val ware: String,
    val grams: List<Int>,
    val ml: Int,
    val heat: List<Int>,
    val times: List<List<Int>>,
    val source: String,
    val quote: List<String>,
    val more: Int? = null,
    val note: Told? = null,
)

@Serializable
internal data class BrewingProof(val source: String, val quote: String)

@Serializable
internal data class BrewingTip(val text: Told, val proof: List<BrewingProof>)

/** What the sources say about one tea type; the first way is the main one. */
@Serializable
internal data class BrewingAdvice(val slug: String, val ways: List<BrewingWay>, val tips: List<BrewingTip>) {
    val quotes get() = (ways.flatMap { way -> way.quote.map { way.source to it } } +
        tips.flatMap { tip -> tip.proof.map { it.source to it.quote } })
        .distinct().groupBy({ it.first }, { it.second })
}

/** Advice on brewing each tea type, bundled with the app. */
@Serializable
internal data class BrewingGuide(val sources: Map<String, BrewingSource>, val types: List<BrewingAdvice>) {
    fun advice(slug: String) = types.firstOrNull { it.slug == slug }

    companion object {
        fun load(context: Context): BrewingGuide = context.assets.open("brewing.json")
            .bufferedReader().use { format.decodeFromString(it.readText()) }
    }
}
