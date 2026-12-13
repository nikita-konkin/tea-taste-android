package ru.teaform.speech

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.HomophoneReplacerConfig
import com.k2fsa.sherpa.onnx.OfflineCtcFstDecoderConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.k2fsa.sherpa.onnx.WaveReader
import org.json.JSONObject
import java.io.Closeable
import java.io.File

class SpeechConfig(val recognizer: OfflineRecognizerConfig, val vad: VadModelConfig) {
    companion object {
        fun parse(asr: JSONObject, vad: JSONObject, path: (String) -> File): SpeechConfig {
            asr.fields("asr", "kind", "modelKind", "modelType", "model", "tokens", "sampleRate",
                "featureDim", "dither", "decodingMethod", "numThreads", "provider", "debug",
                "modelingUnit", "bpeVocab", "maxActivePaths", "hotwordsFile", "hotwordsScore",
                "ruleFsts", "ruleFars", "blankPenalty", "ctcFstDecoderConfig", "hr")
            vad.fields("vad", "model", "threshold", "minSilenceDuration", "minSpeechDuration",
                "maxSpeechDuration", "sampleRate", "numThreads", "provider", "debug", "windowSize")
            val kind = asr.optString("kind", asr.optString("modelKind", asr.optString("modelType")))
            require(kind in setOf("nemo_ctc", "nemo", "nemo_ctc_offline")) {
                "Unsupported asr model kind '$kind' (GigaAM uses nemo_ctc)"
            }
            fun optionalPath(json: JSONObject, name: String): String =
                json.optString(name).takeIf(String::isNotBlank)?.let { path(it).path }.orEmpty()
            fun paths(json: JSONObject, name: String): String =
                json.optString(name).split(',').filter(String::isNotBlank).joinToString(",") { path(it.trim()).path }

            val sampleRate = asr.optInt("sampleRate", 16000)
            require(sampleRate == 16000 && vad.optInt("sampleRate", sampleRate) == sampleRate) {
                "ASR and VAD sample rates must be 16000 Hz"
            }
            val featureDim = asr.optInt("featureDim", 80)
            val threads = asr.optInt("numThreads", 4)
            val vadThreads = vad.optInt("numThreads", 1)
            require(featureDim > 0 && threads > 0 && vadThreads > 0) { "Invalid speech dimensions or thread count" }
            val provider = asr.optString("provider", "cpu")
            val vadProvider = vad.optString("provider", "cpu")
            require(provider == "cpu" && vadProvider == "cpu") { "The bundled speech runtime uses the CPU provider" }
            val decoding = asr.optString("decodingMethod", "greedy_search")
            require(decoding == "greedy_search") { "The CTC benchmark requires greedy_search" }
            val fst = asr.child("ctcFstDecoderConfig")
            fst.fields("asr.ctcFstDecoderConfig", "graph", "maxActive")
            val hr = asr.child("hr")
            hr.fields("asr.hr", "dictDir", "lexicon", "ruleFsts")

            val recognizer = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate, featureDim, asr.optDouble("dither", 0.0).toFloat()),
                modelConfig = OfflineModelConfig(
                    nemo = OfflineNemoEncDecCtcModelConfig(path(asr.getString("model")).path),
                    numThreads = threads,
                    debug = asr.optBoolean("debug"),
                    provider = provider,
                    modelType = "nemo_ctc",
                    tokens = path(asr.getString("tokens")).path,
                    modelingUnit = asr.optString("modelingUnit"),
                    bpeVocab = optionalPath(asr, "bpeVocab"),
                ),
                hr = HomophoneReplacerConfig(hr.optString("dictDir"), optionalPath(hr, "lexicon"), paths(hr, "ruleFsts")),
                decodingMethod = decoding,
                maxActivePaths = asr.optInt("maxActivePaths", 4),
                hotwordsFile = optionalPath(asr, "hotwordsFile"),
                hotwordsScore = asr.optDouble("hotwordsScore", 1.5).toFloat(),
                ruleFsts = paths(asr, "ruleFsts"),
                ruleFars = paths(asr, "ruleFars"),
                blankPenalty = asr.optDouble("blankPenalty", 0.0).toFloat(),
                ctcFstDecoderConfig = OfflineCtcFstDecoderConfig(optionalPath(fst, "graph"), fst.optInt("maxActive", 3000)),
            )
            val silero = SileroVadModelConfig(
                model = path(vad.getString("model")).path,
                threshold = vad.optDouble("threshold", 0.5).toFloat(),
                minSilenceDuration = vad.optDouble("minSilenceDuration", 0.5).toFloat(),
                minSpeechDuration = vad.optDouble("minSpeechDuration", 0.25).toFloat(),
                windowSize = vad.optInt("windowSize", 512),
                maxSpeechDuration = vad.getDouble("maxSpeechDuration").toFloat(),
            )
            require(silero.threshold in 0f..1f && silero.windowSize > 0 &&
                silero.minSpeechDuration > 0f && silero.minSilenceDuration >= 0f &&
                silero.maxSpeechDuration.isFinite() && silero.maxSpeechDuration >= silero.minSpeechDuration) {
                "Invalid Silero VAD settings"
            }
            return SpeechConfig(recognizer, VadModelConfig(sileroVadModelConfig = silero,
                sampleRate = sampleRate, numThreads = vadThreads, provider = vadProvider, debug = vad.optBoolean("debug")))
        }
    }
}

private fun JSONObject.child(key: String) = if (has(key)) getJSONObject(key) else JSONObject()

private fun JSONObject.fields(label: String, vararg allowed: String) {
    val unknown = keys().asSequence().filter { it !in allowed }.sorted().toList()
    require(unknown.isEmpty()) { "Unknown $label field(s): ${unknown.joinToString()}" }
}

data class Transcript(val text: String, val tokens: Int)

class Speech private constructor(
    private val recognizer: OfflineRecognizer,
    private val vad: Vad,
    private val config: SpeechConfig,
) : Closeable {
    companion object {
        fun load(config: SpeechConfig): Speech {
            val recognizer = OfflineRecognizer(config = config.recognizer)
            try {
                return Speech(recognizer, Vad(config = config.vad), config)
            } catch (failure: Throwable) {
                recognizer.release()
                throw failure
            }
        }
    }

    private var closed = false

    fun recognize(wav: File, stopped: () -> Boolean): Transcript {
        check(!closed)
        val audio = WaveReader.readWave(wav.path)
        require(audio.sampleRate == config.vad.sampleRate && audio.samples.isNotEmpty()) {
            "Expected a nonempty 16 kHz mono PCM WAV: ${wav.name}"
        }
        vad.reset()
        val text = mutableListOf<String>()
        var tokens = 0
        fun drain() {
            while (!vad.empty() && !stopped()) {
                val segment = vad.front()
                vad.pop()
                recognizer.createStream().use { stream ->
                    stream.acceptWaveform(segment.samples, audio.sampleRate)
                    recognizer.decode(stream)
                    val result = recognizer.getResult(stream)
                    if (result.text.isNotBlank()) text += result.text.trim()
                    tokens += result.tokens.size
                }
            }
        }
        val windowSize = config.vad.sileroVadModelConfig.windowSize
        for (start in audio.samples.indices step windowSize) {
            if (stopped()) break
            val end = minOf(start + windowSize, audio.samples.size)
            val samples = audio.samples.copyOfRange(start, end).copyOf(windowSize)
            vad.acceptWaveform(samples)
            drain()
        }
        if (!stopped()) {
            vad.flush()
            drain()
        }
        return Transcript(text.joinToString(" "), tokens)
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            vad.release()
        } finally {
            recognizer.release()
        }
    }
}
