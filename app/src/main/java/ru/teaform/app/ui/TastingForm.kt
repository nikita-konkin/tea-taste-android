package ru.teaform.app.ui

import ru.teaform.app.data.Brewing
import ru.teaform.app.data.PublicTastingRow
import ru.teaform.app.data.PutBody
import ru.teaform.app.data.SessionContent
import ru.teaform.app.data.SessionItem
import ru.teaform.app.data.encodePut
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Normalizer
import java.util.Locale

internal const val MAX_BREWING_SECONDS = 86_399L
private const val MAX_SAFE_COUNT = 9_007_199_254_740_991L
private val ignoredInSearch = Regex("[^\\p{L}\\p{N}]+")
private val brewingDuration = Regex("(2[0-3]|[01]?[0-9]):([0-5]?[0-9]):([0-5]?[0-9])")

internal fun brewingSeconds(text: String): Long? {
    val parts = brewingDuration.matchEntire(text)?.groupValues ?: return null
    return parts[1].toLong() * 3600 + parts[2].toLong() * 60 + parts[3].toLong()
}

internal fun validBrewingNumber(number: Long?, initial: Long, taken: Set<Long>): Boolean =
    number != null && number != 0L && number !in taken &&
        (number == initial || number in 1..MAX_SAFE_COUNT)

internal fun stopwatchText(previous: Long, started: Long, now: Long): String {
    val seconds = (previous + (now - started).coerceAtLeast(0) / 1000).coerceAtMost(MAX_BREWING_SECONDS)
    return String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
}

internal fun stepped(value: String, change: String, minimum: Int, maximum: Int): String =
    (value.replace(',', '.').toBigDecimalOrNull() ?: BigDecimal.ZERO).add(BigDecimal(change))
        .coerceIn(BigDecimal(minimum), BigDecimal(maximum)).stripTrailingZeros().toPlainString()

internal fun averageRating(brewings: List<Brewing>): String? {
    val ratings = brewings.filter { it.brewingCount > 0 }.mapNotNull { it.brewingRating?.takeIf { value -> value in 1..10 } }
    if (ratings.isEmpty()) return null
    return BigDecimal(ratings.sum()).divide(BigDecimal(ratings.size), 1, RoundingMode.HALF_UP)
        .stripTrailingZeros().toPlainString()
}

internal fun frequentPaths(brewings: List<Brewing>, aromas: Boolean, limit: Int = 5): List<List<String>> =
    brewings.flatMap { brewing ->
        if (aromas) brewing.aromas.map { it.path() } else brewing.tastes.map { it.path() }
    }.filter { path -> path.first().length in 2..30 && path.all { it.length <= 30 } }
        .groupingBy { it }.eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<List<String>, Int>> { it.value }.thenBy { it.key.joinToString("/") })
        .take(limit).map { it.key }

internal fun frequentValues(history: List<SessionContent>, key: String): List<String> =
    history.map { it.header[key].fieldText().trim() }.filter(String::isNotEmpty)
        .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }

private fun searchable(text: String) =
    Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(ignoredInSearch, "")

internal fun matching(options: List<Pair<String, String>>, query: String): List<Pair<String, String>> {
    val term = searchable(query)
    return options.filter { option -> option.toList().any { searchable(it).contains(term) } }
}

internal fun visibleTastings(
    items: List<PublicTastingRow>, query: String, teaType: String?, translated: (String) -> String,
): List<PublicTastingRow> {
    val term = searchable(query)
    return items.filter { row ->
        (teaType == null || row.teaType == teaType) &&
            listOfNotNull(row.title, row.teaType, row.teaType?.let(translated), row.author).any { searchable(it).contains(term) }
    }
}

internal fun visibleSessions(
    items: List<SessionItem>, query: String, newestFirst: Boolean,
    translated: (String, String) -> String = { _, value -> value },
): List<SessionItem> {
    val order = compareBy<SessionItem> { it.createdAt }.thenBy { it.sequence }
    val term = searchable(query)
    return items.filter {
        if (term.isEmpty()) true
        else {
            val header = (it.content() ?: it.siteVersion())?.header
            listOf("nameRU", "type", "country", "shop", "description").any { key ->
                val value = header?.get(key).fieldText()
                listOf(value, translated(key, value)).any { searchable(it).contains(term) }
            }
        }
    }.sortedWith(compareBy<SessionItem> { it.createdAt == null }.then(if (newestFirst) order.reversed() else order))
}

internal fun fitsSyncRequest(content: SessionContent): Boolean {
    val envelope = PutBody(Long.MAX_VALUE, "00000000-0000-4000-8000-000000000000", content)
    return encodePut(envelope).encodeToByteArray().size <= 100 * 1024
}
