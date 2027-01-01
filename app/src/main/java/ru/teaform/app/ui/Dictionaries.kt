package ru.teaform.app.ui

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import ru.teaform.app.data.format
import java.math.BigDecimal

/** Describes the input accepted by the matching API field. */
@Serializable
data class FieldRules(
    val type: String,
    val min: Int? = null,
    val max: Int? = null,
    val precision: Int? = null,
    val integer: Boolean = false,
    val pattern: String? = null,
) {
    fun parse(text: String): JsonElement {
        if (text.isEmpty()) return JsonNull
        if (type == "string") {
            require(min == null || text.length >= min)
            require(max == null || text.length <= max)
            require(pattern == null || Regex(pattern).matches(text))
            return JsonPrimitive(text)
        }
        val normalized = text.trim().replace(',', '.')
        require(Regex("-?[0-9]+(?:\\.[0-9]+)?").matches(normalized))
        val value = BigDecimal(normalized)
        require(min == null || value >= BigDecimal(min))
        require(max == null || value <= BigDecimal(max))
        require(precision == null || value.stripTrailingZeros().scale() <= precision)
        return if (integer) JsonPrimitive(value.longValueExact()) else JsonPrimitive(value)
    }
}

/** Maps a stored tea type to its display names. */
@Serializable
data class TeaType(@SerialName("label") val value: String, val ru: String, val en: String, val zh: String, val slug: String) {
    fun display(locale: String) = when (locale) {
        "en" -> en
        "zh" -> zh
        else -> ru
    }
}

/** A top-level aroma or taste category. */
@Serializable
data class DescriptorGroup(val category: String, val subcategories: List<DescriptorBranch>)

/** A descriptor subcategory and its leaf entries. */
@Serializable
data class DescriptorBranch(val name: String, val descriptors: List<String>)

/** The canonical aroma and taste trees and their translations. */
@Serializable
data class DescriptorData(
    val translations: Map<String, Map<String, String>>,
    val aromas: List<DescriptorGroup>,
    val tastes: List<DescriptorGroup>,
)

/** Bundled site labels, taxonomies, and field rules for offline editing. */
@Serializable
data class Dictionaries(
    val sourceCommit: String,
    val teaTypes: List<TeaType>,
    val options: Map<String, Map<String, Map<String, String>>>,
    val descriptors: DescriptorData,
    val fields: Map<String, FieldRules>,
    val brewingFields: Map<String, FieldRules>,
    val fieldLabels: Map<String, String?>,
    val labels: Map<String, Map<String, String>>,
    val suggestions: Map<String, List<String>> = emptyMap(),
) {
    val aromas get() = descriptors.aromas
    val tastes get() = descriptors.tastes

    fun label(key: String, locale: String): String = labels[locale]?.get(key) ?: labels["ru"]?.get(key) ?: key
    fun option(field: String, value: String, locale: String): String = when (field) {
        "type" -> teaTypes.firstOrNull { it.value == value }?.display(locale) ?: value
        else -> options[field]?.get(value)?.get(locale) ?: value
    }

    fun descriptor(path: List<String>, locale: String) =
        path.joinToString(" / ") { descriptors.translations[it]?.get(locale) ?: it }

    fun choices(field: String, locale: String): List<Pair<String, String>> =
        when (field) {
            "type" -> teaTypes.map { it.value to it.display(locale) }
            in suggestions -> suggestions.getValue(field).map { it to it }
            else -> options[field].orEmpty().keys.map { it to option(field, it, locale) }
        }

    fun searchDescriptors(aroma: Boolean, locale: String, query: String): List<List<String>> {
        val groups = if (aroma) aromas else tastes
        val term = query.trim()
        return buildList {
            groups.forEach { group ->
                add(listOf(group.category))
                group.subcategories.forEach { branch ->
                    add(listOf(group.category, branch.name))
                    branch.descriptors.forEach { add(listOf(group.category, branch.name, it)) }
                }
            }
        }.filter { path ->
            descriptor(path, locale).contains(term, ignoreCase = true) ||
                path.joinToString(" / ").contains(term, ignoreCase = true)
        }
    }

    companion object {
        fun load(context: Context): Dictionaries = context.assets.open("site-form.json")
            .bufferedReader().use { format.decodeFromString(it.readText()) }
    }
}

internal fun JsonElement?.fieldText() = (this as? JsonPrimitive)?.contentOrNull.orEmpty()
