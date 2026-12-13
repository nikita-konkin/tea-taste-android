package ru.teaform.bench

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import ru.teaform.llm.Extraction
import ru.teaform.speech.Transcript
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class SimulationTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `Engines alternate in recording order and the header reuses the last model load`() {
        val bundle = BenchBundle.read(fixture(folder.newFolder()))
        val calls = mutableListOf<String>()
        val text = object : TextEngine {
            override fun load(model: Model) { calls += "llm load" }
            override fun unload() { calls += "llm release" }
            override fun extract(model: Model, system: String, user: String, grammar: String, limit: Int): Extraction {
                calls += user
                return Extraction("{}", 16, 2, 7.0, 8.0, "miss", null)
            }
        }
        val simulation = Simulation({
            object : SpeechEngine {
                override fun load() { calls += "speech load" }
                override fun close() { calls += "speech release" }
                override fun recognize(wav: File): Transcript {
                    calls += wav.name
                    return Transcript(wav.nameWithoutExtension, 3)
                }
            }
        }, text, AtomicBoolean())
        simulation.run(bundle, bundle.models.single(), bundle.tastings.single()) {
            if (it.step != Step.ASR) calls += "${it.step.wire} cold=${it.cold}"
        }
        assertEquals(listOf(
            "speech load", "dry.wav", "speech release", "llm load", "Dry 0: dry", "dryLeaf cold=true",
            "llm release", "speech load", "basic.wav", "speech release",
            "speech load", "first.wav", "speech release", "llm load", "Brew 1: first", "brewing cold=true",
            "Header basic and first", "header cold=false", "llm release",
        ), calls)
    }
}
