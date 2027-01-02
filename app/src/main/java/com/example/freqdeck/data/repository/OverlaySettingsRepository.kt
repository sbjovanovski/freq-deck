package com.example.freqdeck.data.repository

import android.content.Context
import com.example.freqdeck.data.model.HudLayoutMode
import com.example.freqdeck.data.model.OverlaySettings
import com.example.freqdeck.data.model.OverlayTapAction
import com.example.freqdeck.data.model.Profile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File

class OverlaySettingsRepository(private val storageDir: File) {

    constructor(context: Context) : this(context.filesDir)

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val settingsFile: File
        get() = File(storageDir, "overlay_settings.json")

    private val _settings = MutableStateFlow(OverlaySettings())
    val settings: StateFlow<OverlaySettings> = _settings.asStateFlow()

    init {
        loadSettings()
    }

    fun loadSettings(): OverlaySettings {
        if (!storageDir.exists()) {
            storageDir.mkdirs()
        }

        if (!settingsFile.exists()) {
            val defaults = OverlaySettings()
            _settings.value = defaults
            return defaults
        }

        val loaded = try {
            val content = settingsFile.readText()
            if (content.isBlank()) {
                OverlaySettings()
            } else {
                sanitize(json.decodeFromString<OverlaySettings>(content))
            }
        } catch (_: Exception) {
            OverlaySettings()
        }

        _settings.value = loaded
        return loaded
    }

    fun updateSettings(transform: (OverlaySettings) -> OverlaySettings): OverlaySettings {
        val updated = sanitize(transform(_settings.value))
        _settings.value = updated
        persistSettings(updated)
        return updated
    }

    fun setOverlayEnabled(enabled: Boolean) {
        updateSettings { it.copy(overlayEnabled = enabled) }
    }

    fun setBubbleSizeDp(sizeDp: Int) {
        updateSettings { it.copy(bubbleSizeDp = sizeDp) }
    }

    fun setBubbleOpacity(opacity: Float) {
        updateSettings { it.copy(bubbleOpacity = opacity) }
    }

    fun setEdgeSnapEnabled(enabled: Boolean) {
        updateSettings { it.copy(edgeSnapEnabled = enabled) }
    }

    fun setHapticFeedbackEnabled(enabled: Boolean) {
        updateSettings { it.copy(hapticFeedbackEnabled = enabled) }
    }

    fun setApplyOnBootEnabled(enabled: Boolean) {
        updateSettings { it.copy(applyOnBootEnabled = enabled) }
    }

    fun setBootProfileId(profileId: String?) {
        updateSettings { it.copy(bootProfileId = profileId) }
    }

    fun setAutoStartOverlayOnBoot(enabled: Boolean) {
        updateSettings { it.copy(autoStartOverlayOnBoot = enabled) }
    }

    fun setHudEnabled(enabled: Boolean) {
        updateSettings { it.copy(hudEnabled = enabled) }
    }

    fun setHudOpacity(opacity: Float) {
        updateSettings { it.copy(hudOpacity = opacity) }
    }

    fun setHudTouchThrough(enabled: Boolean) {
        updateSettings { it.copy(hudTouchThrough = enabled) }
    }

    fun setHudLayoutMode(mode: HudLayoutMode) {
        updateSettings { it.copy(hudLayoutMode = mode) }
    }

    fun updateHudPosition(x: Int, y: Int) {
        updateSettings { it.copy(lastHudX = x, lastHudY = y) }
    }

    fun setTapActionMode(mode: OverlayTapAction) {
        updateSettings { it.copy(tapActionMode = mode) }
    }

    fun toggleCycleProfileId(profileId: String) {
        updateSettings { current ->
            val updatedList = if (profileId in current.cycleProfileIds) {
                current.cycleProfileIds.filterNot { it == profileId }
            } else {
                current.cycleProfileIds + profileId
            }
            current.copy(cycleProfileIds = updatedList)
        }
    }

    fun setCycleProfileIds(profileIds: List<String>) {
        updateSettings { it.copy(cycleProfileIds = profileIds.distinct()) }
    }

    fun setOnlyShowInManagedApps(enabled: Boolean) {
        updateSettings { it.copy(onlyShowInManagedApps = enabled) }
    }

    fun toggleManagedAppPackage(packageName: String) {
        updateSettings { current ->
            val updated = if (packageName in current.managedAppPackages) {
                current.managedAppPackages - packageName
            } else {
                current.managedAppPackages + packageName
            }
            current.copy(managedAppPackages = updated)
        }
    }

    fun setManagedAppPackages(packages: Set<String>) {
        updateSettings { it.copy(managedAppPackages = packages) }
    }

    fun setPerAppAutoSwitchEnabled(enabled: Boolean) {
        updateSettings { it.copy(perAppAutoSwitchEnabled = enabled) }
    }

    fun setAppProfileRule(packageName: String, profileId: String?) {
        updateSettings { current ->
            val updated = current.perAppProfileRules.toMutableMap()
            if (profileId.isNullOrBlank()) {
                updated.remove(packageName)
            } else {
                updated[packageName] = profileId
            }
            current.copy(perAppProfileRules = updated)
        }
    }

    fun setPerAppDefaultProfileId(profileId: String?) {
        updateSettings { it.copy(perAppDefaultProfileId = profileId) }
    }

    fun setBatteryThermalGuardEnabled(enabled: Boolean) {
        updateSettings { it.copy(batteryThermalGuardEnabled = enabled) }
    }

    fun setMaxBatteryTempC(tempC: Float) {
        updateSettings { it.copy(maxBatteryTempC = tempC) }
    }

    fun setBypassChargingEnabled(enabled: Boolean) {
        updateSettings { it.copy(bypassChargingEnabled = enabled) }
    }

    fun setOverrideOemThermalCap(enabled: Boolean) {
        updateSettings { it.copy(overrideOemThermalCap = enabled) }
    }

    fun setHudShowFps(show: Boolean) {
        updateSettings { it.copy(hudShowFps = show) }
    }

    fun setHudShowCpu(show: Boolean) {
        updateSettings { it.copy(hudShowCpu = show) }
    }

    fun setHudShowGpu(show: Boolean) {
        updateSettings { it.copy(hudShowGpu = show) }
    }

    fun setHudShowBattery(show: Boolean) {
        updateSettings { it.copy(hudShowBattery = show) }
    }

    fun setHudShowPower(show: Boolean) {
        updateSettings { it.copy(hudShowPower = show) }
    }

    fun setHudShowRam(show: Boolean) {
        updateSettings { it.copy(hudShowRam = show) }
    }

    fun updateBubblePosition(x: Int, y: Int) {
        updateSettings { it.copy(lastBubbleX = x, lastBubbleY = y) }
    }

    /**
     * Resolves the next profile to apply when 1-tap cycling is triggered.
     * Uses the user-configured [OverlaySettings.cycleProfileIds] subset (preserving its order),
     * falling back to all available profiles if no valid cycle subset is configured.
     */
    fun resolveNextCycleProfile(
        allProfiles: List<Profile>,
        currentActiveProfileId: String?
    ): Profile? {
        if (allProfiles.isEmpty()) return null

        val profileById = allProfiles.associateBy { it.id }
        val configuredSubset = _settings.value.cycleProfileIds.mapNotNull { profileById[it] }
        val cycleList = if (configuredSubset.isNotEmpty()) configuredSubset else allProfiles

        if (cycleList.size == 1) return cycleList.first()

        val currentIndex = cycleList.indexOfFirst { it.id == currentActiveProfileId }
        val nextIndex = if (currentIndex < 0) 0 else (currentIndex + 1) % cycleList.size
        return cycleList[nextIndex]
    }

    private fun sanitize(settings: OverlaySettings): OverlaySettings {
        return settings.copy(
            bubbleSizeDp = settings.bubbleSizeDp.coerceIn(
                OverlaySettings.MIN_BUBBLE_SIZE_DP,
                OverlaySettings.MAX_BUBBLE_SIZE_DP
            ),
            bubbleOpacity = settings.bubbleOpacity.coerceIn(
                OverlaySettings.MIN_BUBBLE_OPACITY,
                OverlaySettings.MAX_BUBBLE_OPACITY
            ),
            hudOpacity = settings.hudOpacity.coerceIn(
                OverlaySettings.MIN_HUD_OPACITY,
                OverlaySettings.MAX_HUD_OPACITY
            ),
            maxBatteryTempC = settings.maxBatteryTempC.coerceIn(
                OverlaySettings.MIN_MAX_BATTERY_TEMP_C,
                OverlaySettings.MAX_MAX_BATTERY_TEMP_C
            )
        )
    }

    private fun persistSettings(settings: OverlaySettings) {
        try {
            if (!storageDir.exists()) storageDir.mkdirs()
            settingsFile.writeText(json.encodeToString(settings))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
