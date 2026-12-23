package app.murmur.voice

import android.app.ActivityManager
import android.content.Context

enum class DeviceTier { LOW, MID, HIGH }

/** Basic hardware capabilities used to recommend voice models that fit the phone. */
data class DeviceProfile(
    val totalRamMb: Long,
    val isLowRamDevice: Boolean,
    val cpuCores: Int,
    val freeStorageMb: Long,
) {
    val tier: DeviceTier = when {
        isLowRamDevice || totalRamMb < 4_000L -> DeviceTier.LOW
        totalRamMb >= 7_500L -> DeviceTier.HIGH
        else -> DeviceTier.MID
    }

    /** Thread count for ONNX CPU inference, kept conservative on smaller phones. */
    fun recommendedThreads(): Int = when (tier) {
        DeviceTier.LOW -> 2
        DeviceTier.MID -> cpuCores.coerceIn(2, 3)
        DeviceTier.HIGH -> cpuCores.coerceIn(2, 4)
    }

    /** True when [pkg] is likely to cause slow synthesis or memory pressure on this device. */
    fun isHeavyForDevice(pkg: VoicePackage): Boolean {
        val ram = pkg.minRamMb ?: return false
        return tier == DeviceTier.LOW && ram >= 250
    }

    companion object {
        fun from(context: Context): DeviceProfile {
            val am = context.getSystemService(ActivityManager::class.java)
            val mem = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mem)
            return DeviceProfile(
                totalRamMb = mem.totalMem / (1024L * 1024L),
                isLowRamDevice = am?.isLowRamDevice ?: false,
                cpuCores = Runtime.getRuntime().availableProcessors(),
                freeStorageMb = context.filesDir.usableSpace / (1024L * 1024L),
            )
        }
    }
}
