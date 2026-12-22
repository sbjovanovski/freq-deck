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
        val isStock: Boolean
    )

    private val presetSpecs = listOf(
        PresetSpec(
            id = "preset_ultra_low",
            name = "Ultra Low",
            description = "Maximum battery savings, ~35% cap across all clusters",
            accentColorHex = "#4CAF50",
            iconTag = "battery_saver",
            targetRatio = 0.35,
            isStock = false
        ),
        PresetSpec(
            id = "preset_low",
            name = "Low Power",
            description = "Cool & efficient for light daily usage (~50% cap)",
            accentColorHex = "#8BC34A",
            iconTag = "eco",
            targetRatio = 0.50,
            isStock = false
        ),
        PresetSpec(
            id = "preset_balanced",
            name = "Balanced",
            description = "Optimal balance between performance and battery life (~65% cap)",
            accentColorHex = "#00BCD4",
            iconTag = "balance",
            targetRatio = 0.65,
            isStock = false
        ),
        PresetSpec(
            id = "preset_performance",
            name = "Performance",
            description = "Sustained gaming & heavy workloads (~85% cap)",
            accentColorHex = "#FF9800",
            iconTag = "speed",
            targetRatio = 0.85,
            isStock = false
        ),
        PresetSpec(
            id = "preset_stock",
            name = "Stock (Default)",
            description = "Restores factory 100% max frequencies",
            accentColorHex = "#9C27B0",
            iconTag = "restore",
            targetRatio = 1.0,
            isStock = true
        )
    )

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
                lockSysfsNodes = false,
                isStock = spec.isStock,
                normalizedRatios = ratiosMap
            )
        }
    }
}
