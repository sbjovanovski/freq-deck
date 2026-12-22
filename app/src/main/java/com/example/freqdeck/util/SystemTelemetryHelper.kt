package com.example.freqdeck.util

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlin.math.abs
import kotlin.math.roundToInt

data class BatteryTelemetrySnapshot(
    val powerWatts: Float?,
    val batteryPercent: Int?,
    val batteryTempC: Float?,
    val isCharging: Boolean
)

object SystemTelemetryHelper {

    private val MEASURED_FPS_REGEX = Regex("""fps:\s*([0-9]+(?:\.[0-9]+)?)""", RegexOption.IGNORE_CASE)
    private val PARCEL_HEX_REGEX = Regex("""Parcel\(\s*([0-9a-fA-F]{1,8})\b""")

    fun readRamUsageMb(context: Context): Pair<Long, Long>? {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val totalMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(1L)
        val availMb = (memInfo.availMem / (1024L * 1024L)).coerceIn(0L, totalMb)
        val usedMb = (totalMb - availMb).coerceAtLeast(0L)
        return usedMb to totalMb
    }

    fun readBatteryFallback(context: Context): BatteryTelemetrySnapshot {
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPercent = if (level >= 0 && scale > 0) {
            ((level * 100f) / scale.toFloat()).roundToInt().coerceIn(0, 100)
        } else {
            null
        }

        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val batteryTempC = if (tempTenths != null && tempTenths != Int.MIN_VALUE && tempTenths > 0) {
            tempTenths / 10f
        } else {
            null
        }

        val voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)?.takeIf { it > 0 }?.toLong()
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val currentRaw = bm?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            ?.takeIf { it != Long.MIN_VALUE && it != 0L }

        val powerWatts = if (voltageMv != null && currentRaw != null) {
            computePowerWatts(voltageRaw = voltageMv, currentRaw = currentRaw)
        } else {
            null
        }

        return BatteryTelemetrySnapshot(
            powerWatts = powerWatts,
            batteryPercent = batteryPercent,
            batteryTempC = batteryTempC,
            isCharging = isCharging
        )
    }

    /**
     * Normalizes heterogeneous Android / Qualcomm sysfs power units into positive Watts.
     * Supports single-cell (~3.8V) and dual-cell (~7.6V) batteries, uV/mV voltages,
     * uA/mA currents, and optional direct power_now readings in uW/mW.
     */
    fun computePowerWatts(
        voltageRaw: Long? = null,
        currentRaw: Long? = null,
        powerNowRaw: Long? = null
    ): Float? {
        if (powerNowRaw != null && powerNowRaw != 0L) {
            val absPower = abs(powerNowRaw).toDouble()
            val watts = when {
                absPower >= 100_000.0 -> absPower / 1_000_000.0 // microwatts -> W
                absPower >= 100.0 -> absPower / 1_000.0         // milliwatts -> W
                else -> absPower                                // already W
            }
            if (watts in 0.05..150.0) {
                return watts.toFloat()
            }
        }

        if (voltageRaw == null || currentRaw == null || voltageRaw <= 0L || currentRaw == 0L) {
            return null
        }

        val volts = when {
            voltageRaw > 100_000L -> voltageRaw / 1_000_000.0 // microvolts -> V
            voltageRaw > 100L -> voltageRaw / 1_000.0         // millivolts -> V
            else -> voltageRaw.toDouble()
        }

        val absCurrent = abs(currentRaw).toDouble()
        // Modern Android kernels typically report microamps (~50,000 - 10,000,000 uA);
        // some devices report milliamps (~50 - 10,000 mA).
        val amps = if (absCurrent >= 20_000.0) {
            absCurrent / 1_000_000.0
        } else {
            absCurrent / 1_000.0
        }

        val watts = volts * amps
        return if (watts in 0.05..150.0) watts.toFloat() else null
    }

    /**
     * Parses the aggregate `cpu ...` line from `/proc/stat` into (totalTicks, idleTicks).
     */
    fun parseProcStatLine(line: String?): Pair<Long, Long>? {
        if (line.isNullOrBlank() || !line.startsWith("cpu")) return null
        val tokens = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        if (tokens.size < 4) return null
        val idle = tokens[3] + (tokens.getOrNull(4) ?: 0L) // idle + iowait
        val total = tokens.sum()
        return total to idle
    }

    fun computeCpuUsagePercent(
        prevTotal: Long,
        prevIdle: Long,
        currTotal: Long,
        currIdle: Long
    ): Int? {
        val deltaTotal = currTotal - prevTotal
        val deltaIdle = currIdle - prevIdle
        if (deltaTotal <= 0L) return null
        val busy = (deltaTotal - deltaIdle).coerceAtLeast(0L)
        return ((busy.toDouble() / deltaTotal.toDouble()) * 100.0)
            .roundToInt()
            .coerceIn(0, 100)
    }

    fun normalizeThermalTempC(raw: Long?): Float? {
        if (raw == null || raw <= 0L) return null
        val c = when {
            raw >= 1000L -> raw / 1000f
            raw >= 150L -> raw / 10f
            else -> raw.toFloat()
        }
        return if (c in 5f..125f) c else null
    }

    /**
     * Parses Qualcomm DRM `measured_fps` output such as
     * `fps: 59.9 duration:1001.2 frame_count:60` or plain numeric strings (`60.0`).
     */
    fun parseMeasuredFps(raw: String?): Float? {
        if (raw.isNullOrBlank()) return null
        val match = MEASURED_FPS_REGEX.find(raw)
        val value = match?.groupValues?.getOrNull(1)?.toFloatOrNull()
            ?: raw.trim().toFloatOrNull()
        return value?.takeIf { it in 0f..360f }
    }

    /**
     * Parses the hexadecimal page-flip count from `service call SurfaceFlinger 1013` output:
     * `Result: Parcel(0001a2b3 '....')`.
     */
    fun parseSurfaceFlingerFrameCount(raw: String?): Long? {
        if (raw.isNullOrBlank() || raw.contains("Error", ignoreCase = true)) return null
        val hex = PARCEL_HEX_REGEX.find(raw)?.groupValues?.getOrNull(1) ?: return null
        return hex.toLongOrNull(16)
    }
}
