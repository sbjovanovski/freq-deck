package com.example.freqdeck.data.model

import java.util.UUID

enum class BenchmarkMode(val label: String) {
    COMBINED("CPU + GPU"),
    GPU_ONLY("GPU Stress"),
    CPU_ONLY("All-Core CPU"),
    CPU_SINGLE_CORE("1-Core Boost")
}

data class BenchmarkResult(
    val id: String = UUID.randomUUID().toString(),
    val timestampMs: Long = System.currentTimeMillis(),
    val profileName: String,
    val profileAccentHex: String,
    val mode: BenchmarkMode,
    val durationSeconds: Int,
    val cpuScoreMops: Double?,
    val gpuAvgFps: Double?,
    val gpuAvgFrameMs: Double?,
    val avgPowerWatts: Float?,
    val peakTempC: Float?,
    val peakCpuClockKhz: Long? = null,
    val fpsPerWatt: Double?
)
