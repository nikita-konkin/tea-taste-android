package ru.teaform.bench

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ResultsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `Each JSONL step preserves multiline Unicode and includes nullable fields`() {
        val file = folder.newFile("r-37.jsonl")
        val run = RunIdentity("r-37", "Pixel test", "16")
        val text = "Первый \"запах\"\n樹・🍃"
        Results(file, run).use {
            it.event("run-start")
            it.step("tiny-ё", 7, "tea-12", Measurement(Step.HEADER, null, false, 0.0, 23.21,
                133.0, 161.0, 260, 40, "hit", text, null),
                Readings(989L, 295L, 9193L, 3, null, 34.7f))
            it.event("run-end")
        }
        val lines = file.readLines().map(::JSONObject)
        assertEquals(listOf("run-start", text, JSONObject.NULL, JSONObject.NULL, JSONObject.NULL, "run-end"),
            listOf(lines[0].get("type"), lines[1].get("text"), lines[1].get("note"),
                lines[1].get("thermalHeadroom"), lines[1].get("error"), lines[2].get("type")))
    }

    @Test
    fun `Appending an exit record removes a partial final line`() {
        val file = folder.newFile("interrupted.jsonl")
        file.writeText("{\"type\":\"run-start\"}\n{\"text\":\"半")
        file.repairTail()
        Results(file, RunIdentity("r-17", "device", "16")).use {
            it.event("previous-exit", "reason" to 3)
        }
        assertEquals(listOf("run-start", "previous-exit"), file.readLines().map { JSONObject(it).getString("type") })
    }
}
