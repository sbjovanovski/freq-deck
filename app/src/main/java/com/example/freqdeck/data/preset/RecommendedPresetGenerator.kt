package com.example.freqdeck.data.preset

import com.example.freqdeck.data.backend.snapFrequency
import com.example.freqdeck.data.model.DeviceTopology
import com.example.freqdeck.data.model.Profile

object RecommendedPresetGenerator {

    private data class PresetSpec(
        val id: String,
        val name: String,
        val description: String,
        val accentColorHex: String,
        val iconTag: String,
        val targetRatio: Double,
        val fpsLimit: Int?,
        val isStock: Boolean
    )

    private val presetSpecs = listOf(
        PresetSpec(
            id = "preset_ultra_low",
            name = "Ultra Low",
            description = "Maximum battery savings, ~35% cap, 30 FPS limit",
            accentColorHex = "#4CAF50",
            iconTag = "battery_saver",
            targetRatio = 0.35,
            fpsLimit = 30,
            isStock = false
        ),
        PresetSpec(
            id = "preset_low",
            name = "Low Power",
            description = "Cool & efficient for light daily usage (~50% cap, 60 FPS)",
            accentColorHex = "#8BC34A",
            iconTag = "eco",
            targetRatio = 0.50,
            fpsLimit = 60,
            isStock = false
        ),
        PresetSpec(
            id = "preset_balanced",
            name = "Balanced",
            description = "Optimal balance between performance and battery (~65% cap, 90 FPS)",
            accentColorHex = "#00BCD4",
            iconTag = "balance",
            targetRatio = 0.65,
            fpsLimit = 90,
            isStock = false
        ),
        PresetSpec(
            id = "preset_performance",
            name = "Performance",
            description = "Sustained gaming & heavy workloads (~85% cap, 120 FPS)",
            accentColorHex = "#FF9800",
            iconTag = "speed",
            targetRatio = 0.85,
            fpsLimit = 120,
            isStock = false
        ),
        PresetSpec(
            id = "preset_stock",
            name = "Stock (Default)",
            description = "Restores factory 100% clocks & max supported display FPS",
            accentColorHex = "#9C27B0",
            iconTag = "restore",
            targetRatio = 1.0,
            fpsLimit = null,
            isStock = true
        )
    )

    fun defaultFpsLimitForPresetId(id: String): Int? {
        return presetSpecs.find { it.id == id }?.fpsLimit
    }

    fun generatePresets(topology: DeviceTopology): List<Profile> {
        return presetSpecs.map { spec ->
            val cpuMaxFreqs = mutableMapOf<Int, Long>()
            val cpuMinFreqs = mutableMapOf<Int, Long>()
            val ratiosMap = mutableMapOf<Int, Double>()

            for (policy in topology.cpuPolicies) {
                val minKhz = policy.minFreqKhz
                val maxKhz = policy.maxFreqKhz

                val targetKhz = if (spec.isStock || spec.targetRatio >= 1.0) {
                    maxKhz
                } else {
                    (minKhz + spec.targetRatio * (maxKhz - minKhz)).toLong()
                }

                val snappedKhz = snapFrequency(targetKhz, policy.availableFreqsKhz)
                cpuMaxFreqs[policy.policyId] = snappedKhz
                cpuMinFreqs[policy.policyId] = minKhz
                ratiosMap[policy.rank] = spec.targetRatio
            }

            val gpuMaxFreqHz = if (topology.gpuTopology.availableFreqsHz.isNotEmpty()) {
                val gpuMin = topology.gpuTopology.availableFreqsHz.minOrNull() ?: 0L
                val gpuMax = topology.gpuTopology.availableFreqsHz.maxOrNull() ?: 0L
                val targetGpu = if (spec.isStock || spec.targetRatio >= 1.0) {
                    gpuMax
                } else {
                    (gpuMin + spec.targetRatio * (gpuMax - gpuMin)).toLong()
                }
                snapFrequency(targetGpu, topology.gpuTopology.availableFreqsHz)
            } else {
                null
            }

            Profile(
                id = spec.id,
                name = spec.name,
                description = spec.description,
                accentColorHex = spec.accentColorHex,
                iconTag = spec.iconTag,
                cpuMaxFreqsKhz = cpuMaxFreqs,
                cpuMinFreqsKhz = cpuMinFreqs,
                gpuMaxFreqHz = gpuMaxFreqHz,
                fpsLimit = spec.fpsLimit,
                lockSysfsNodes = !spec.isStock,
                isStock = spec.isStock,
                normalizedRatios = ratiosMap
            )
        }
    }
}
