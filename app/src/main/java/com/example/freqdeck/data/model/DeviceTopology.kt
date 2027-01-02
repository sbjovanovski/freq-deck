package com.example.freqdeck.data.model

data class ThermalCoolingDevice(
    val path: String,
    val type: String,
    val maxState: Int = 0
)

data class ActiveCoolingThrottle(
    val type: String,
    val curState: Int,
    val maxState: Int,
    val isOemUserspace: Boolean = true
)

data class DeviceTopology(
    val cpuPolicies: List<CpuPolicy>,
    val gpuTopology: GpuTopology,
    val socModel: String = "Unknown SoC",
    val supportedRefreshRates: List<Int> = emptyList(),
    val displayModeIdsByRefreshRate: Map<Int, Int> = emptyMap(),
    val oemThermalCoolingDevices: List<ThermalCoolingDevice> = emptyList(),
    val kernelThermalCoolingDevices: List<ThermalCoolingDevice> = emptyList()
)
