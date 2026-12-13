package ru.teaform.bench

import org.junit.Assert.assertEquals
import org.junit.Test

class TemplateTest {
    @Test
    fun `Inserted strings are copied literally even if they contain placeholders`() {
        val actual = fillTemplate(
            "Запись {number}\n{transcript} · {firstBrewing}",
            mapOf("number" to "17", "transcript" to "5 ₽, {number}\\чай\n🌱", "firstBrewing" to ""),
        )
        assertEquals("Запись 17\n5 ₽, {number}\\чай\n🌱 · ", actual)
    }
}
