package ru.teaform.bench

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock
import java.io.File

internal class Device(private val context: Context) {
    private val activity = context.getSystemService(ActivityManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val memory = ActivityManager.MemoryInfo()
    private var headroomAt = -10_000L
    private var headroom: Float? = null

    val ramKb: Long
        get() {
            activity.getMemoryInfo(memory)
            return memory.totalMem / 1024
        }

    val soc: String
        get() = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE

    fun sample(): Readings {
        val hwm = runCatching {
            File("/proc/self/status").useLines { lines ->
                lines.firstOrNull { it.startsWith("VmHWM:") }?.substringAfter(':')
                    ?.trim()?.substringBefore(' ')?.toLongOrNull()
            }
        }.getOrNull()
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        activity.getMemoryInfo(memory)
        val now = SystemClock.elapsedRealtime()
        if (Build.VERSION.SDK_INT >= 30 && now - headroomAt >= 10_000L) {
            headroom = power.getThermalHeadroom(0).takeIf(Float::isFinite)
            headroomAt = now
        }
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        return Readings(hwm, info.totalPss.toLong(), memory.availMem / 1024,
            power.currentThermalStatus, headroom, battery?.takeUnless { it == Int.MIN_VALUE }?.div(10f))
    }
}

internal fun Context.benchDir() = requireNotNull(getExternalFilesDir(null)) { "External app files are unavailable" }

internal fun Context.lastRun(results: File, recover: Boolean): String? {
    val file = results.listFiles { candidate -> candidate.extension == "jsonl" }?.maxByOrNull { it.name }
        ?: return null
    val rows = file.records()
    val start = rows.firstOrNull { it.optString("type") == "run-start" } ?: return null
    val end = rows.lastOrNull { it.optString("type") == "run-end" }
    if (end != null) {
        val status = end.getString("status")
        val steps = end.getLong("steps")
        val errors = end.getLong("errors")
        val message = end.optString("message").takeIf { it.isNotBlank() && it != "null" }
        return "$status · $steps steps · $errors errors\n${file.name}" + (message?.let { "\n$it" } ?: "")
    }

    var exitReason = rows.lastOrNull { it.optString("type") == "previous-exit" }?.optInt("reason")
    if (recover && Build.VERSION.SDK_INT >= 30 && exitReason == null) {
        val activity = getSystemService(ActivityManager::class.java)
        val pid = start.getInt("pid")
        val startedAt = start.getLong("timestamp")
        val exit = activity.getHistoricalProcessExitReasons(packageName, pid, 0)
            .filter { it.timestamp >= startedAt }.minByOrNull { it.timestamp }
        if (exit != null) {
            file.repairTail()
            Results(file, RunIdentity(start.getString("runId"), start.getString("device"), start.getString("android"))).use {
                it.event("previous-exit", "reason" to exit.reason, "description" to exit.description,
                    "pss" to exit.pss, "rss" to exit.rss, "timestamp" to exit.timestamp)
            }
            exitReason = exit.reason
        }
    }
    return "Interrupted\n${file.name}" + (exitReason?.let { "\nProcess exit reason $it" } ?: "")
}
