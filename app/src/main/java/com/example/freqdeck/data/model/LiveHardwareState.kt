package com.example.freqdeck.data.model

data class LiveHardwareState(
    val cpuCurFreqsKhz: Map<Int, Long>,
    val cpuMaxFreqsKhz: Map<Int, Long>,
    val gpuCurFreqHz: Long?,
    val gpuMaxFreqHz: Long? = null,
    val gpuMaxPwrlevel: Int?,
    val gpuThermalPwrlevel: Int?,
    val cpuUsagePercent: Int? = null,
    val gpuBusyPercent: Int? = null,
    val ramUsedMb: Long? = null,
    val ramTotalMb: Long? = null,
    val powerWatts: Float? = null,
    val batteryPercent: Int? = null,
    val batteryTempC: Float? = null,
    val cpuTempC: Float? = null,
    val gpuTempC: Float? = null,
    val socTempC: Float? = null,
    val currentFps: Float? = null,
    val isCharging: Boolean = false,
    val activeCoolingThrottles: List<ActiveCoolingThrottle> = emptyList()
) {
    val isOemThermalThrottling: Boolean
        get() = activeCoolingThrottles.any { it.isOemUserspace && it.curState > 0 } ||
            (gpuThermalPwrlevel ?: 0) > 0

    val isKernelThermalThrottling: Boolean
        get() = activeCoolingThrottles.any { !it.isOemUserspace && it.curState > 0 }
}
