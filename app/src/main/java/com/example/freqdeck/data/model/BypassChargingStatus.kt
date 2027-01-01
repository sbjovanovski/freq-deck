package com.example.freqdeck.data.model

data class BypassChargingStatus(
    val isSupported: Boolean = false,
    val isEnabled: Boolean = false,
    val backendLabel: String? = null,
    val message: String? = null
)

data class ThermalGuardStatus(
    val isEnabled: Boolean = false,
    val targetTempC: Float = OverlaySettings.DEFAULT_MAX_BATTERY_TEMP_C,
    val throttleLevel: Int = 0,
    val maxThrottleLevel: Int = 6,
    val stageLabel: String = "Standby",
    val activeFpsCap: Int? = null,
    val clockScalePercent: Int = 100,
    val lastBatteryTempC: Float? = null
) {
    val isActivelyThrottling: Boolean
        get() = isEnabled && throttleLevel > 0
}
