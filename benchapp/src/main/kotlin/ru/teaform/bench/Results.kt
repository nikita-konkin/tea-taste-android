package ru.teaform.bench

import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

internal data class RunIdentity(val runId: String, val device: String, val android: String)
internal data class Readings(
    val vmHwmKb: Long?, val pssKb: Long?, val availMemKb: Long?,
    val thermalStatus: Int, val thermalHeadroom: Float?, val batteryTempC: Float?,
)

internal fun json(vararg fields: Pair<String, Any?>): JSONObject = JSONObject().apply {
    for ((key, value) in fields) put(key, value ?: JSONObject.NULL)
}

internal class Results(file: File, private val run: RunIdentity) : Closeable {
    private val stream = FileOutputStream(file, true)

    fun event(type: String, vararg fields: Pair<String, Any?>) {
        write(json("type" to type, *fields))
    }

    fun step(model: String, rep: Int, tasting: String, m: Measurement, r: Readings) {
        write(json("model" to model, "rep" to rep, "tasting" to tasting, "note" to m.note, "step" to m.step.wire,
            "cold" to m.cold, "loadMs" to m.loadMs, "prefillMs" to m.prefillMs, "generateMs" to m.generateMs,
            "totalMs" to m.totalMs, "tokensIn" to m.tokensIn, "tokensOut" to m.tokensOut,
            "prefixCache" to m.prefixCache, "text" to m.text, "vmHwmKb" to r.vmHwmKb, "pssKb" to r.pssKb,
            "availMemKb" to r.availMemKb, "thermalStatus" to r.thermalStatus,
            "thermalHeadroom" to r.thermalHeadroom, "batteryTempC" to r.batteryTempC, "error" to m.error))
    }

    private fun write(row: JSONObject) {
        row.put("runId", run.runId).put("device", run.device).put("android", run.android)
        stream.write((row.toString() + "\n").encodeToByteArray())
        stream.fd.sync()
    }

    override fun close() = stream.close()
}

internal fun File.records(): List<JSONObject> = useLines { lines ->
    lines.mapNotNull { line -> runCatching { JSONObject(line) }.getOrNull() }.toList()
}

/** Removes only an interrupted final line, or terminates it if its JSON was fully written. */
internal fun File.repairTail() {
    RandomAccessFile(this, "rw").use { file ->
        val end = file.length()
        var position = end - 1
        while (position >= 0) {
            file.seek(position)
            if (file.read() == '\n'.code) break
            position--
        }
        val start = position + 1
        if (start == end) return
        val tail = ByteArray((end - start).toInt())
        file.seek(start)
        file.readFully(tail)
        if (runCatching { JSONObject(tail.decodeToString()) }.isSuccess) {
            file.write('\n'.code)
        } else {
            file.setLength(start)
        }
    }
}
