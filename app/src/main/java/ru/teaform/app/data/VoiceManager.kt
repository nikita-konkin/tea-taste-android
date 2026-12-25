package ru.teaform.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONObject
import ru.teaform.app.DeviceCapabilities
import ru.teaform.app.DeviceTier
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class RecordedAudio(val file: File, val durationSec: Int)

/** Records 16 kHz mono 16-bit PCM WAV compatible with both sherpa-onnx and server ffmpeg. */
class VoiceRecorder(private val context: Context) {
    private val recording = AtomicBoolean(false)
    private var thread: Thread? = null
    private var outputFile: File? = null
    private var startedAt: Long = 0L

    val isRecording: Boolean get() = recording.get()

    @SuppressLint("MissingPermission")
    fun start(sessionId: String, brewingNumber: Int): Boolean {
        if (!recording.compareAndSet(false, true)) return false
        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            recording.set(false)
            return false
        }
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2,
            )
        } catch (_: Exception) {
            recording.set(false)
            return false
        }
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            recording.set(false)
            return false
        }
        val dir = File(context.noBackupFilesDir, "voice/$sessionId").apply { mkdirs() }
        val file = File(dir, "brew-$brewingNumber-${UUID.randomUUID()}.wav")
        outputFile = file
        startedAt = System.currentTimeMillis()

        thread = Thread {
            var totalBytes = 0L
            try {
                FileOutputStream(file).use { out ->
                    out.write(ByteArray(44)) // WAV header placeholder
                    val buffer = ByteArray(minBuf)
                    recorder.startRecording()
                    while (recording.get()) {
                        val read = recorder.read(buffer, 0, buffer.size)
                        if (read > 0) {
                            out.write(buffer, 0, read)
                            totalBytes += read
                        }
                    }
                    recorder.stop()
                }
                writeWavHeader(file, totalBytes, sampleRate)
            } catch (_: Exception) {
                file.delete()
                outputFile = null
            } finally {
                recorder.release()
            }
        }.apply { start() }
        return true
    }

    fun stop(): RecordedAudio? {
        if (!recording.compareAndSet(true, false)) return null
        thread?.join(3000)
        thread = null
        val file = outputFile?.takeIf { it.isFile && it.length() > 44 } ?: return null
        val duration = ((System.currentTimeMillis() - startedAt) / 1000L).toInt().coerceAtLeast(1)
        outputFile = null
        return RecordedAudio(file, duration)
    }

    private fun writeWavHeader(file: File, pcmBytes: Long, sampleRate: Int) {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt((36 + pcmBytes).toInt())
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1) // PCM
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort((channels * bitsPerSample / 8).toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray())
            putInt(pcmBytes.toInt())
        }.array()
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(header)
        }
    }
}

/** Runs on-device speech recognition when supported and models are present, else falls back cleanly. */
object SpeechEngineBridge {
    suspend fun transcribeIfAvailable(context: Context, wav: File): String? = withContext(Dispatchers.IO) {
        val profile = DeviceCapabilities.detect(context)
        if (profile.tier == DeviceTier.SERVER_ONLY || !profile.speechModelReady) return@withContext null
        val dir = DeviceCapabilities.speechModelDir(context)
        runCatching {
            val asrJson = JSONObject(File(dir, "asr.json").readText())
            val vadJson = JSONObject(File(dir, "vad.json").readText())
            val config = ru.teaform.speech.SpeechConfig.parse(asrJson, vadJson) { File(dir, it) }
            ru.teaform.speech.Speech.load(config).use { speech ->
                speech.recognize(wav) { false }.text.trim().takeIf(String::isNotBlank)
            }
        }.getOrNull()
    }
}

/** Represents a single reviewable AI suggestion item. */
sealed interface FieldSuggestion {
    val id: String
    data class HeaderField(override val id: String, val key: String, val proposed: String) : FieldSuggestion
    data class DryAroma(override val id: String, val path: List<String>) : FieldSuggestion
    data class BrewingEntry(override val id: String, val brewing: ExtractedBrewing) : FieldSuggestion
}

fun buildFieldSuggestions(extracted: ExtractedForm): List<FieldSuggestion> {
    val items = mutableListOf<FieldSuggestion>()
    extracted.teaForm.forEach { (key, element) ->
        val text = runCatching { element.jsonPrimitive.contentOrNull }.getOrNull()?.trim().orEmpty()
        if (text.isNotEmpty() && text != "null") {
            items += FieldSuggestion.HeaderField("header:$key", key, text)
        }
    }
    extracted.dryAromas.forEachIndexed { idx, desc ->
        val path = desc.toPath()
        if (path.isNotEmpty()) items += FieldSuggestion.DryAroma("dry:$idx", path)
    }
    extracted.brewings.forEach { brew ->
        items += FieldSuggestion.BrewingEntry("brew:${brew.brewingCount}", brew)
    }
    return items
}

fun applyFieldSuggestions(content: SessionContent, accepted: List<FieldSuggestion>): SessionContent {
    val header = content.header.toMutableMap()
    val brews = content.brewings.associateBy { it.brewingCount }.toMutableMap()

    accepted.forEach { item ->
        when (item) {
            is FieldSuggestion.HeaderField -> {
                header[item.key] = JsonPrimitive(item.proposed)
            }
            is FieldSuggestion.DryAroma -> {
                val dry = brews[0L] ?: Brewing(0L)
                val existingPaths = dry.aromas.map { listOfNotNull(it.aromaStage1, it.aromaStage2, it.aromaStage3) }.toSet()
                if (item.path !in existingPaths) {
                    val nextCount = (dry.aromas.maxOfOrNull { it.aromaCount } ?: 0L) + 1L
                    val added = Aroma(nextCount, item.path[0], item.path.getOrNull(1), item.path.getOrNull(2))
                    brews[0L] = dry.copy(aromas = dry.aromas + added)
                }
            }
            is FieldSuggestion.BrewingEntry -> {
                val n = item.brewing.brewingCount.toLong()
                val existing = brews[n] ?: Brewing(n)
                var nextAroma = (existing.aromas.maxOfOrNull { it.aromaCount } ?: 0L) + 1L
                val existingAromas = existing.aromas.map { listOfNotNull(it.aromaStage1, it.aromaStage2, it.aromaStage3) }.toMutableSet()
                val mergedAromas = existing.aromas.toMutableList()
                item.brewing.aromas.map { it.toPath() }.filter { it.isNotEmpty() }.forEach { path ->
                    if (existingAromas.add(path)) {
                        mergedAromas += Aroma(nextAroma++, path[0], path.getOrNull(1), path.getOrNull(2))
                    }
                }
                var nextTaste = (existing.tastes.maxOfOrNull { it.tasteCount } ?: 0L) + 1L
                val existingTastes = existing.tastes.map { listOfNotNull(it.tasteStage1, it.tasteStage2, it.tasteStage3) }.toMutableSet()
                val mergedTastes = existing.tastes.toMutableList()
                item.brewing.tastes.map { it.toPath() }.filter { it.isNotEmpty() }.forEach { path ->
                    if (existingTastes.add(path)) {
                        mergedTastes += Taste(nextTaste++, path[0], path.getOrNull(1), path.getOrNull(2))
                    }
                }
                brews[n] = existing.copy(
                    description = item.brewing.description?.takeIf(String::isNotBlank) ?: existing.description,
                    brewingRating = item.brewing.brewingRating?.toLong() ?: existing.brewingRating,
                    brewingTime = item.brewing.brewingTime?.takeIf(String::isNotBlank) ?: existing.brewingTime,
                    aromas = mergedAromas,
                    tastes = mergedTastes,
                )
            }
        }
    }
    return content.copy(
        header = JsonObject(header),
        brewings = brews.values.sortedBy { it.brewingCount },
    )
}
