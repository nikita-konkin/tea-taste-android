package ru.teaform.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.teaform.app.data.Aroma
import ru.teaform.app.data.Brewing
import ru.teaform.app.data.SessionContent
import ru.teaform.app.data.SessionItem
import ru.teaform.app.data.encodeContent
import ru.teaform.app.data.tea

/** Checks manual tasting rules independently of the Android UI. */
class TastingFormTest {
    @Test fun `A resumed stopwatch includes the time previously entered`() {
        assertEquals("00:01:04", stopwatchText(58, 2_000, 8_900))
    }

    @Test fun `The stopwatch stops at the last duration accepted by the API`() {
        assertEquals("23:59:59", stopwatchText(86_398, 0, 10_000))
    }

    @Test fun `Manual timings accept the short time format used by the site`() {
        assertEquals(62L, brewingSeconds("0:1:2"))
    }

    @Test fun `Manual timings reject sixty seconds`() {
        assertEquals(null, brewingSeconds("0:0:60"))
    }

    @Test fun `A new brewing number must fit the server's safe integer range`() {
        assertEquals(false, validBrewingNumber(9_007_199_254_740_992L, 1, emptySet()))
    }

    @Test fun `The suggested average excludes the dry leaf and unrated brewings`() {
        val brews = listOf(Brewing(0, brewingRating = 10), Brewing(1, brewingRating = 7),
            Brewing(2), Brewing(3, brewingRating = 8), Brewing(4, brewingRating = 8))
        assertEquals("7.7", averageRating(brews))
    }

    @Test fun `A tasting without rated brewings has no suggested average`() {
        assertEquals(null, averageRating(listOf(Brewing(0), Brewing(1))))
    }

    @Test fun `Frequently used aroma paths include dry leaf and exclude rare paths`() {
        val first = Aroma(1, "Floral", "Jasmine")
        val brews = listOf(Brewing(0, aromas = listOf(first)), Brewing(1, aromas = listOf(first, Aroma(2, "Fruit"))))
        assertEquals(listOf(listOf("Floral", "Jasmine")), frequentPaths(brews, true, limit = 1))
    }

    @Test fun `Descriptor autocomplete can match a translated leaf`() {
        val groups = listOf(DescriptorGroup("Flowers", listOf(DescriptorBranch("White", listOf("Jasmin")))))
        val dictionary = Dictionaries("", emptyList(), emptyMap(),
            DescriptorData(mapOf("Jasmin" to mapOf("zh" to "茉莉")), groups, emptyList()),
            emptyMap(), emptyMap(), emptyMap(), emptyMap())
        assertEquals(listOf(listOf("Flowers", "White", "Jasmin")), dictionary.searchDescriptors(true, "zh", "茉莉"))
    }

    @Test fun `Session search ignores case and sorts matching dates oldest first`() {
        val rows = listOf(
            SessionItem("new", encodeContent(tea("Oolong")), false, null, null, localCreatedAt = 45),
            SessionItem("other", encodeContent(tea("Black tea")), false, null, null, localCreatedAt = 10),
            SessionItem("old", encodeContent(tea("Mountain oolong")), false, null, null, localCreatedAt = 60,
                serverCreatedAt = 30),
        )
        assertEquals(listOf("old", "new"), visibleSessions(rows, "OOLONG", newestFirst = false).map { it.id })
    }

    @Test fun `Imported tastings without dates can sort by server sequence`() {
        val rows = listOf("older" to 1L, "newer" to 2L).map { (id, sequence) ->
            SessionItem(id, null, false, null, null, sequence = sequence)
        }
        assertEquals(listOf("newer", "older"), visibleSessions(rows, "", newestFirst = true).map { it.id })
    }

    @Test fun `A tasting that exceeds the API request limit cannot be sent`() {
        val brews = List(20) { Brewing(it + 1L, description = "茶".repeat(2000)) }
        assertEquals(false, fitsSyncRequest(SessionContent(brewings = brews)))
    }
}
