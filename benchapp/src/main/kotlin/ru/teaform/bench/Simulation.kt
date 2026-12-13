package ru.teaform.bench

import ru.teaform.llm.Extraction
import ru.teaform.speech.Transcript
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

internal interface SpeechEngine : Closeable {
    fun load()
    fun recognize(wav: File): Transcript
}

internal interface TextEngine {
    fun load(model: Model)
    fun extract(model: Model, system: String, user: String, grammar: String, limit: Int): Extraction
    fun unload()
}

internal data class Measurement(
    val step: Step, val note: String?, val cold: Boolean, val loadMs: Double,
    val prefillMs: Double, val generateMs: Double, val totalMs: Double, val tokensIn: Int,
    val tokensOut: Int, val prefixCache: String, val text: String, val error: String?,
)

internal fun msSince(start: Long) = (System.nanoTime() - start) / 1_000_000.0

internal class Simulation(
    private val speechFactory: () -> SpeechEngine,
    private val llm: TextEngine,
    private val stop: AtomicBoolean,
) {
    fun run(bundle: BenchBundle, model: Model, tasting: Tasting, record: (Measurement) -> Unit) {
        var loaded = false
        var about: String? = null
        var firstBrewing: String? = null

        fun unload() {
            if (loaded) {
                llm.unload()
                loaded = false
            }
        }

        fun extract(step: Step, note: String?, values: Map<String, String>) {
            if (stop.get()) return
            val start = System.nanoTime()
            val cold = !loaded
            var loadMs = 0.0
            var output: Extraction? = null
            var error: String? = null
            try {
                if (cold) {
                    val loadStart = System.nanoTime()
                    try {
                        llm.load(model)
                        loaded = true
                    } finally {
                        loadMs = msSince(loadStart)
                    }
                }
                val prompt = bundle.prompts.getValue(step)
                output = llm.extract(model, bundle.system, fillTemplate(prompt.template, values),
                    prompt.grammar, model.maxTokens.getValue(step))
                error = output.error
            } catch (failure: Exception) {
                error = failure.message ?: failure.javaClass.simpleName
            }
            record(Measurement(step, note, cold, loadMs, output?.prefillMs ?: 0.0, output?.generateMs ?: 0.0,
                msSince(start), output?.tokensIn ?: 0, output?.tokensOut ?: 0, output?.prefixCache ?: "off",
                output?.text.orEmpty(), error))
        }

        try {
            for (note in tasting.notes) {
                if (stop.get()) break
                unload()
                val start = System.nanoTime()
                var loadMs = 0.0
                var decodeMs = 0.0
                var transcript = Transcript("", 0)
                speechFactory().use { speech ->
                    val error = try {
                        val loadStart = System.nanoTime()
                        try {
                            speech.load()
                        } finally {
                            loadMs = msSince(loadStart)
                        }
                        val decodeStart = System.nanoTime()
                        try {
                            transcript = speech.recognize(note.wav)
                        } finally {
                            decodeMs = msSince(decodeStart)
                        }
                        if (stop.get()) "Stopped" else null
                    } catch (failure: Exception) {
                        failure.message ?: failure.javaClass.simpleName
                    }
                    record(Measurement(Step.ASR, note.id, true, loadMs, 0.0, decodeMs, msSince(start),
                        0, transcript.tokens, "off", transcript.text, error))
                }
                when (note.kind) {
                    "about" -> if (about == null) about = transcript.text
                    "dryLeaf", "brewing" -> {
                        if (note.number == 1 && firstBrewing == null) firstBrewing = transcript.text
                        val step = if (note.kind == "dryLeaf") Step.DRY_LEAF else Step.BREWING
                        extract(step, note.id, mapOf("transcript" to transcript.text, "number" to note.number.toString()))
                    }
                }
            }
            extract(Step.HEADER, null, mapOf("about" to about.orEmpty(), "firstBrewing" to firstBrewing.orEmpty()))
        } finally {
            unload()
        }
    }
}
