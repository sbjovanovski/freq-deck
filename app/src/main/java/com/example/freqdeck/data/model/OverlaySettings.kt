package com.example.freqdeck.data.model

import kotlinx.serialization.Serializable

@Serializable
enum class OverlayTapAction {
    DIALOG,
    CYCLE_PROFILES
}

@Serializable
enum class HudLayoutMode {
    VERTICAL,
    HORIZONTAL
}

@Serializable
data class OverlaySettings(
    val overlayEnabled: Boolean = false,
    val bubbleSizeDp: Int = DEFAULT_BUBBLE_SIZE_DP,
    val bubbleOpacity: Float = DEFAULT_BUBBLE_OPACITY,
    val edgeSnapEnabled: Boolean = true,
    val hapticFeedbackEnabled: Boolean = true,
    val tapActionMode: OverlayTapAction = OverlayTapAction.DIALOG,
    val cycleProfileIds: List<String> = emptyList(),
    val onlyShowInManagedApps: Boolean = false,
    val managedAppPackages: Set<String> = emptySet(),
    val perAppAutoSwitchEnabled: Boolean = false,
    val perAppProfileRules: Map<String, String> = emptyMap(),
    val perAppDefaultProfileId: String? = null,
    val applyOnBootEnabled: Boolean = false,
    val bootProfileId: String? = null,
    val autoStartOverlayOnBoot: Boolean = false,
    val hudEnabled: Boolean = false,
    val hudOpacity: Float = DEFAULT_HUD_OPACITY,
    val hudTouchThrough: Boolean = false,
    val hudLayoutMode: HudLayoutMode = HudLayoutMode.VERTICAL,
    val hudShowFps: Boolean = true,
    val hudShowCpu: Boolean = true,
    val hudShowGpu: Boolean = true,
    val hudShowBattery: Boolean = true,
    val hudShowPower: Boolean = true,
    val hudShowRam: Boolean = true,
    val batteryThermalGuardEnabled: Boolean = false,
    val maxBatteryTempC: Float = DEFAULT_MAX_BATTERY_TEMP_C,
    val bypassChargingEnabled: Boolean = false,
    val overrideOemThermalCap: Boolean = true,
    val lastBubbleX: Int = 24,
    val lastBubbleY: Int = 320,
    val lastHudX: Int = 24,
    val lastHudY: Int = 0
) {
    val needsBackgroundService: Boolean
        get() = overlayEnabled ||
            hudEnabled ||
            perAppAutoSwitchEnabled ||
            batteryThermalGuardEnabled

    fun needsBackgroundServiceFor(
        isRootBackend: Boolean,
        isNonStockProfileActive: Boolean
    ): Boolean = needsBackgroundService ||
        (overrideOemThermalCap && isRootBackend && isNonStockProfileActive)

    companion object {
        const val MIN_BUBBLE_SIZE_DP = 40
        const val MAX_BUBBLE_SIZE_DP = 76
        const val DEFAULT_BUBBLE_SIZE_DP = 56

        const val MIN_BUBBLE_OPACITY = 0.30f
        const val MAX_BUBBLE_OPACITY = 1.0f
        const val DEFAULT_BUBBLE_OPACITY = 0.88f

        const val MIN_HUD_OPACITY = 0.35f
        const val MAX_HUD_OPACITY = 1.0f
        const val DEFAULT_HUD_OPACITY = 0.88f

        const val MIN_MAX_BATTERY_TEMP_C = 32.0f
        const val MAX_MAX_BATTERY_TEMP_C = 48.0f
        const val DEFAULT_MAX_BATTERY_TEMP_C = 40.0f
    }
}
