package ru.teaform.app

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File

enum class DeviceTier {
    SERVER_ONLY,
    HYBRID_ARM64,
    FLAGSHIP_ARM64,
}

data class DeviceProfile(
    val tier: DeviceTier,
    val totalRamGb: Double,
    val isArm64: Boolean,
    val sdkInt: Int,
    val speechModelReady: Boolean,
)

object DeviceCapabilities {
    fun speechModelDir(context: Context): File = File(context.noBackupFilesDir, "models/speech")

    fun detect(context: Context): DeviceProfile {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        manager?.getMemoryInfo(info)
        val totalRamGb = info.totalMem / (1024.0 * 1024.0 * 1024.0)
        val isArm64 = Build.SUPPORTED_ABIS.any { it == "arm64-v8a" }
        val sdkInt = Build.VERSION.SDK_INT
        val tier = classify(sdkInt, isArm64, totalRamGb)
        val dir = speechModelDir(context)
        val modelReady = tier != DeviceTier.SERVER_ONLY &&
            File(dir, "asr.json").isFile &&
            File(dir, "vad.json").isFile
        return DeviceProfile(tier, totalRamGb, isArm64, sdkInt, modelReady)
    }

    internal fun classify(sdkInt: Int, isArm64: Boolean, totalRamGb: Double): DeviceTier = when {
        sdkInt < 29 || !isArm64 || totalRamGb < 5.5 -> DeviceTier.SERVER_ONLY
        totalRamGb >= 7.5 -> DeviceTier.FLAGSHIP_ARM64
        else -> DeviceTier.HYBRID_ARM64
    }
}
