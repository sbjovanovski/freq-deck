package com.example.freqdeck.data.model

data class DeviceTopology(
    val cpuPolicies: List<CpuPolicy>,
    val gpuTopology: GpuTopology,
    val socModel: String = "Unknown SoC",
    val supportedRefreshRates: List<Int> = emptyList(),
    val displayModeIdsByRefreshRate: Map<Int, Int> = emptyMap()
)
