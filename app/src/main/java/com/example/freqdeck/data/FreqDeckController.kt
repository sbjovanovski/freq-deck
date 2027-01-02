package com.example.freqdeck.data

import android.content.Context
import com.example.freqdeck.data.backend.MockSysfsBackend
import com.example.freqdeck.data.backend.MockTopologyType
import com.example.freqdeck.data.backend.RootSysfsBackend
import com.example.freqdeck.data.backend.SysfsBackend
import com.example.freqdeck.data.backup.ImportedConfigResult
import com.example.freqdeck.data.backup.ProfileBackupManager
import com.example.freqdeck.data.model.ApplyResult
import com.example.freqdeck.data.model.BypassChargingStatus
import com.example.freqdeck.data.model.DeviceTopology
import com.example.freqdeck.data.model.LiveHardwareState
import com.example.freqdeck.data.model.OverlaySettings
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.data.model.ThermalGuardStatus
import com.example.freqdeck.data.preset.RecommendedPresetGenerator
import com.example.freqdeck.data.repository.OverlaySettingsRepository
import com.example.freqdeck.data.repository.ProfileRepository
import com.example.freqdeck.service.ClockForgeTileService
import com.example.freqdeck.service.FloatingOverlayService
import com.example.freqdeck.ui.BackendType
import com.example.freqdeck.util.OverlayPermissionHelper
import com.example.freqdeck.util.SystemTelemetryHelper
import com.example.freqdeck.util.ThermalGuardGovernor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-wide coordinator shared by [com.example.freqdeck.ui.MainViewModel],
 * [ClockForgeTileService], [com.example.freqdeck.ui.picker.ProfilePickerActivity],
 * and [com.example.freqdeck.service.FloatingOverlayService] so all entry points stay
 * synchronized on active profile, hardware topology, backend selection, and overlay settings.
 */
class FreqDeckController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val profileRepository = ProfileRepository(appContext)
    val overlaySettingsRepository = OverlaySettingsRepository(appContext)

    private val initMutex = Mutex()
    private val applyMutex = Mutex()
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val mockBackend = MockSysfsBackend(readSavedMockTopology())
    private val rootBackend = RootSysfsBackend()

    private val _backendType = MutableStateFlow(readSavedBackendType())
    val backendType: StateFlow<BackendType> = _backendType.asStateFlow()

    private val _mockTopologyType = MutableStateFlow(readSavedMockTopology())
    val mockTopologyType: StateFlow<MockTopologyType> = _mockTopologyType.asStateFlow()

    private val _deviceTopology = MutableStateFlow<DeviceTopology?>(null)
    val deviceTopology: StateFlow<DeviceTopology?> = _deviceTopology.asStateFlow()

    private val _liveState = MutableStateFlow<LiveHardwareState?>(null)
    val liveState: StateFlow<LiveHardwareState?> = _liveState.asStateFlow()

    private val _isApplyingProfile = MutableStateFlow(false)
    val isApplyingProfile: StateFlow<Boolean> = _isApplyingProfile.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _isRootGranted = MutableStateFlow<Boolean?>(null)
    val isRootGranted: StateFlow<Boolean?> = _isRootGranted.asStateFlow()

    private val _bypassChargingStatus = MutableStateFlow(BypassChargingStatus())
    val bypassChargingStatus: StateFlow<BypassChargingStatus> = _bypassChargingStatus.asStateFlow()

    private val thermalGuardGovernor = ThermalGuardGovernor()
    private val _thermalGuardStatus = MutableStateFlow(
        thermalGuardGovernor.buildStatus(
            enabled = overlaySettingsRepository.settings.value.batteryThermalGuardEnabled,
            targetTempC = overlaySettingsRepository.settings.value.maxBatteryTempC
        )
    )
    val thermalGuardStatus: StateFlow<ThermalGuardStatus> = _thermalGuardStatus.asStateFlow()

    @Volatile
    private var lastLiveRefreshMs: Long = 0L

    val profiles: StateFlow<List<Profile>> = profileRepository.profiles
    val activeProfile: StateFlow<Profile?> = profileRepository.activeProfile
    val overlaySettings: StateFlow<OverlaySettings> = overlaySettingsRepository.settings

    private var currentBackend: SysfsBackend = resolveBackend(_backendType.value, _mockTopologyType.value)

    private fun resolveBackend(type: BackendType, mockType: MockTopologyType): SysfsBackend {
        return when (type) {
            BackendType.MOCK -> {
                mockBackend.setTopologyType(mockType)
                mockBackend
            }
            BackendType.ROOT -> rootBackend
        }
    }

    private fun readSavedBackendType(): BackendType {
        val raw = prefs.getString(KEY_BACKEND_TYPE, BackendType.MOCK.name)
        return runCatching { BackendType.valueOf(raw ?: BackendType.MOCK.name) }
            .getOrDefault(BackendType.MOCK)
    }

    private fun readSavedMockTopology(): MockTopologyType {
        val raw = prefs.getString(KEY_MOCK_TOPOLOGY, MockTopologyType.THREE_CLUSTER.name)
        return runCatching { MockTopologyType.valueOf(raw ?: MockTopologyType.THREE_CLUSTER.name) }
            .getOrDefault(MockTopologyType.THREE_CLUSTER)
    }

    suspend fun ensureInitialized(): DeviceTopology {
        _deviceTopology.value?.let { return it }
        return initializeBackend(_backendType.value, _mockTopologyType.value)
    }

    suspend fun initializeBackend(type: BackendType, mockType: MockTopologyType): DeviceTopology {
        return initMutex.withLock {
            _isRefreshing.value = true
            _backendType.value = type
            _mockTopologyType.value = mockType
            prefs.edit()
                .putString(KEY_BACKEND_TYPE, type.name)
                .putString(KEY_MOCK_TOPOLOGY, mockType.name)
                .apply()

            currentBackend = resolveBackend(type, mockType)

            try {
                _isRootGranted.value = if (type == BackendType.ROOT) {
                    rootBackend.checkRootGranted(forceRetry = true)
                } else {
                    null
                }

                val topology = currentBackend.discoverTopology()
                _deviceTopology.value = topology

                val existingProfiles = profileRepository.loadProfiles()
                val allProfilesEmpty = existingProfiles.isNotEmpty() &&
                    existingProfiles.all { it.cpuMaxFreqsKhz.isEmpty() && it.gpuMaxFreqHz == null }
                if ((existingProfiles.isEmpty() || allProfilesEmpty) && topology.cpuPolicies.isNotEmpty()) {
                    profileRepository.initializeWithRecommendedPresets(topology)
                } else {
                    // One-time migration: backfill default FPS caps (30/60/90/120) onto existing saved built-in presets
                    val builtInCapped = existingProfiles.filter {
                        RecommendedPresetGenerator.defaultFpsLimitForPresetId(it.id) != null
                    }
                    if (builtInCapped.isNotEmpty() && builtInCapped.all { it.fpsLimit == null }) {
                        builtInCapped.forEach { preset ->
                            val defaultFps = RecommendedPresetGenerator.defaultFpsLimitForPresetId(preset.id)
                            if (defaultFps != null) {
                                profileRepository.saveProfile(preset.copy(fpsLimit = defaultFps))
                            }
                        }
                    } else {
                        // Migrate previous Ultra Low 45 FPS default to native 30 FPS if panel does not support 45 Hz
                        val ultraLow = existingProfiles.find { it.id == "preset_ultra_low" }
                        if (ultraLow != null && ultraLow.fpsLimit == 45 && 45 !in topology.supportedRefreshRates) {
                            profileRepository.saveProfile(ultraLow.copy(fpsLimit = 30))
                        }
                    }

                    // One-time migration: enable Lock Sysfs Nodes (chmod 444) by default on existing non-stock profiles
                    if (!prefs.getBoolean(KEY_MIGRATED_DEFAULT_LOCK_SYSFS, false)) {
                        profileRepository.profiles.value
                            .filter { !it.isStock && !it.lockSysfsNodes }
                            .forEach { profile ->
                                profileRepository.saveProfile(profile.copy(lockSysfsNodes = true))
                            }
                        prefs.edit().putBoolean(KEY_MIGRATED_DEFAULT_LOCK_SYSFS, true).apply()
                    }
                }

                // One-time migration: enable Override OEM Thermal Cap by default for upgraded installs
                if (!prefs.getBoolean(KEY_MIGRATED_DEFAULT_OEM_THERMAL_OVERRIDE, false)) {
                    if (!overlaySettingsRepository.settings.value.overrideOemThermalCap) {
                        overlaySettingsRepository.setOverrideOemThermalCap(true)
                    }
                    prefs.edit().putBoolean(KEY_MIGRATED_DEFAULT_OEM_THERMAL_OVERRIDE, true).apply()
                }

                // Seed default cycle subset if unset so 1-tap cycling works out-of-the-box
                val currentOverlay = overlaySettingsRepository.settings.value
                if (currentOverlay.cycleProfileIds.isEmpty()) {
                    val defaultCycleIds = profileRepository.profiles.value
                        .filter { it.id in DEFAULT_CYCLE_IDS }
                        .map { it.id }
                    if (defaultCycleIds.isNotEmpty()) {
                        overlaySettingsRepository.setCycleProfileIds(defaultCycleIds)
                    }
                }

                _liveState.value = runCatching { enrichLiveState(currentBackend.readCurrentState(topology)) }.getOrNull()
                lastLiveRefreshMs = System.currentTimeMillis()
                _bypassChargingStatus.value = runCatching { currentBackend.readBypassChargingStatus() }
                    .getOrDefault(BypassChargingStatus())
                overlaySettingsRepository.setBypassChargingEnabled(_bypassChargingStatus.value.isEnabled)

                val loadedSettings = overlaySettingsRepository.settings.value
                _thermalGuardStatus.value = thermalGuardGovernor.buildStatus(
                    enabled = loadedSettings.batteryThermalGuardEnabled,
                    targetTempC = loadedSettings.maxBatteryTempC,
                    batteryTempC = _liveState.value?.batteryTempC,
                    baseProfile = profileRepository.activeProfile.value,
                    topology = topology
                )
                if (loadedSettings.batteryThermalGuardEnabled ||
                    (loadedSettings.overrideOemThermalCap &&
                        type == BackendType.ROOT &&
                        profileRepository.activeProfile.value?.isStock == false)
                ) {
                    runCatching { FloatingOverlayService.start(appContext) }
                }

                ClockForgeTileService.requestTileUpdate(appContext)
                topology
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    suspend fun refreshLiveState(): LiveHardwareState? {
        val topology = _deviceTopology.value ?: return null
        return runCatching {
            val state = enrichLiveState(currentBackend.readCurrentState(topology))
            _liveState.value = state
            lastLiveRefreshMs = System.currentTimeMillis()
            state
        }.getOrNull()
    }

    private fun enrichLiveState(raw: LiveHardwareState): LiveHardwareState {
        val ram = SystemTelemetryHelper.readRamUsageMb(appContext)
        val battFallback = if (raw.powerWatts == null || raw.batteryTempC == null || raw.batteryPercent == null) {
            SystemTelemetryHelper.readBatteryFallback(appContext)
        } else {
            null
        }
        return raw.copy(
            ramUsedMb = raw.ramUsedMb ?: ram?.first,
            ramTotalMb = raw.ramTotalMb ?: ram?.second,
            powerWatts = raw.powerWatts ?: battFallback?.powerWatts,
            batteryPercent = raw.batteryPercent ?: battFallback?.batteryPercent,
            batteryTempC = raw.batteryTempC ?: battFallback?.batteryTempC,
            isCharging = raw.isCharging || (battFallback?.isCharging == true)
        )
    }

    suspend fun applyProfile(profile: Profile): ApplyResult {
        return applyMutex.withLock {
            _isApplyingProfile.value = true
            try {
                val topology = ensureInitialized()
                val overrideOem = overlaySettingsRepository.settings.value.overrideOemThermalCap
                val result = currentBackend.applyProfile(
                    profile = profile,
                    topology = topology,
                    overrideOemThermalCap = overrideOem
                )
                if (_backendType.value == BackendType.ROOT) {
                    val hasRoot = result.success || result.actualCpuMaxFreqsKhz.isNotEmpty()
                    _isRootGranted.value = hasRoot
                    if (!hasRoot) {
                        return@withLock result
                    }
                }
                profileRepository.setActiveProfileId(profile.id)
                // User explicitly chose a profile: reset thermal guard stepping back to level 0 on the new ceiling
                thermalGuardGovernor.reset()
                val curSettings = overlaySettingsRepository.settings.value
                _thermalGuardStatus.value = thermalGuardGovernor.buildStatus(
                    enabled = curSettings.batteryThermalGuardEnabled,
                    targetTempC = curSettings.maxBatteryTempC,
                    level = 0,
                    batteryTempC = _liveState.value?.batteryTempC,
                    baseProfile = profile,
                    topology = topology
                )
                // Immediately update cached max limits so UI/HUD reflects the switch with zero delay,
                // then refresh full telemetry asynchronously without blocking the picker close.
                _liveState.value?.let { prev ->
                    _liveState.value = prev.copy(
                        cpuMaxFreqsKhz = if (result.actualCpuMaxFreqsKhz.isNotEmpty()) {
                            result.actualCpuMaxFreqsKhz
                        } else {
                            prev.cpuMaxFreqsKhz
                        },
                        gpuMaxFreqHz = result.actualGpuMaxFreqHz ?: prev.gpuMaxFreqHz
                    )
                }
                ClockForgeTileService.requestTileUpdate(appContext)
                if (curSettings.overrideOemThermalCap &&
                    _backendType.value == BackendType.ROOT &&
                    !profile.isStock
                ) {
                    runCatching { FloatingOverlayService.start(appContext) }
                }
                backgroundScope.launch {
                    refreshLiveState()
                    // Re-assert display refresh rate after ProfilePickerActivity / window transitions finish
                    // so OEM DisplayModeDirector.onProcessChanged() (e.g. Lenovo ZUI) cannot revert peak_refresh_rate.
                    kotlinx.coroutines.delay(500L)
                    if (profileRepository.activeProfile.value?.id == profile.id &&
                        thermalGuardGovernor.currentLevel() == 0
                    ) {
                        runCatching { currentBackend.reapplyDisplayRefreshRate(profile, topology) }
                    }
                }
                result
            } finally {
                _isApplyingProfile.value = false
            }
        }
    }

    suspend fun reapplyActiveDisplayRefreshRate() {
        val topology = _deviceTopology.value ?: return
        val active = profileRepository.activeProfile.value ?: return
        val effective = if (overlaySettingsRepository.settings.value.batteryThermalGuardEnabled &&
            thermalGuardGovernor.currentLevel() > 0
        ) {
            thermalGuardGovernor.buildEffectiveProfile(active, topology)
        } else {
            active
        }
        runCatching { currentBackend.reapplyDisplayRefreshRate(effective, topology) }
    }

    suspend fun setBatteryThermalGuardEnabled(enabled: Boolean) {
        overlaySettingsRepository.setBatteryThermalGuardEnabled(enabled)
        val settings = overlaySettingsRepository.settings.value
        val topology = _deviceTopology.value
        val active = profileRepository.activeProfile.value

        if (enabled) {
            _thermalGuardStatus.value = thermalGuardGovernor.buildStatus(
                enabled = true,
                targetTempC = settings.maxBatteryTempC,
                batteryTempC = _liveState.value?.batteryTempC
                    ?: SystemTelemetryHelper.readBatteryFallback(appContext)?.batteryTempC,
                baseProfile = active,
                topology = topology
            )
            runCatching { FloatingOverlayService.start(appContext) }
            evaluateThermalGuardTick()
        } else {
            val wasThrottling = thermalGuardGovernor.currentLevel() > 0
            thermalGuardGovernor.reset()
            _thermalGuardStatus.value = thermalGuardGovernor.buildStatus(
                enabled = false,
                targetTempC = settings.maxBatteryTempC,
                level = 0,
                batteryTempC = _liveState.value?.batteryTempC,
                baseProfile = active,
                topology = topology
            )
            if (wasThrottling && active != null) {
                runCatching { applyProfile(active) }
            }
            if (!needsActiveBackgroundService()) {
                FloatingOverlayService.stop(appContext)
            }
        }
    }

    fun needsActiveBackgroundService(): Boolean {
        val settings = overlaySettingsRepository.settings.value
        return settings.needsBackgroundServiceFor(
            isRootBackend = _backendType.value == BackendType.ROOT,
            isNonStockProfileActive = profileRepository.activeProfile.value?.isStock == false
        )
    }

    suspend fun setOverrideOemThermalCap(enabled: Boolean): ApplyResult? {
        overlaySettingsRepository.setOverrideOemThermalCap(enabled)
        val topology = ensureInitialized()
        val active = profileRepository.activeProfile.value

        return if (enabled) {
            if (_backendType.value == BackendType.ROOT && active?.isStock == false) {
                runCatching { FloatingOverlayService.start(appContext) }
            }
            val result = if (active != null && !active.isStock) {
                applyProfile(active)
            } else {
                currentBackend.enforceOemThermalOverride(topology, lockNodes = false)
                refreshLiveState()
                null
            }
            result
        } else {
            currentBackend.restoreOemThermalDefaults(topology)
            if (!needsActiveBackgroundService()) {
                FloatingOverlayService.stop(appContext)
            }
            refreshLiveState()
            null
        }
    }

    /**
     * Periodic check called by [FloatingOverlayService] while [OverlaySettings.overrideOemThermalCap]
     * is enabled. If the OEM thermal daemon re-wrote a non-zero state into userspace cooling devices
     * (`cpu-cluster*` / `gpu`) or GPU `thermal_pwrlevel`, immediately clears it and re-asserts
     * the active (or Thermal-Guard-scaled) profile clocks.
     */
    suspend fun enforceOemThermalOverrideTick() {
        val settings = overlaySettingsRepository.settings.value
        if (!settings.overrideOemThermalCap) return
        val active = profileRepository.activeProfile.value ?: return
        if (active.isStock) return

        val topology = _deviceTopology.value ?: return
        val cleared = currentBackend.enforceOemThermalOverride(
            topology = topology,
            lockNodes = active.lockSysfsNodes
        )
        if (cleared) {
            val effectiveProfile = if (settings.batteryThermalGuardEnabled &&
                thermalGuardGovernor.currentLevel() > 0
            ) {
                thermalGuardGovernor.buildEffectiveProfile(active, topology)
            } else {
                active
            }
            applyMutex.withLock {
                val result = currentBackend.applyProfile(
                    profile = effectiveProfile,
                    topology = topology,
                    overrideOemThermalCap = true
                )
                _liveState.value?.let { prev ->
                    _liveState.value = prev.copy(
                        cpuMaxFreqsKhz = if (result.actualCpuMaxFreqsKhz.isNotEmpty()) {
                            result.actualCpuMaxFreqsKhz
                        } else {
                            prev.cpuMaxFreqsKhz
                        },
                        gpuMaxFreqHz = result.actualGpuMaxFreqHz ?: prev.gpuMaxFreqHz
                    )
                }
            }
        }
    }

    suspend fun setMaxBatteryTempC(tempC: Float) {
        overlaySettingsRepository.setMaxBatteryTempC(tempC)
        val settings = overlaySettingsRepository.settings.value
        _thermalGuardStatus.value = thermalGuardGovernor.buildStatus(
            enabled = settings.batteryThermalGuardEnabled,
            targetTempC = settings.maxBatteryTempC,
            batteryTempC = _liveState.value?.batteryTempC
                ?: SystemTelemetryHelper.readBatteryFallback(appContext)?.batteryTempC,
            baseProfile = profileRepository.activeProfile.value,
            topology = _deviceTopology.value
        )
        if (settings.batteryThermalGuardEnabled) {
            evaluateThermalGuardTick()
        }
    }

    /**
     * Periodic evaluation called by [FloatingOverlayService] every ~2.5s while Thermal Guard is ON.
     * Steps CPU/GPU clocks and (if needed) display FPS smoothly to keep battery temperature under
     * the configured ceiling, layered beneath the user's selected active profile.
     */
    suspend fun evaluateThermalGuardTick() {
        val settings = overlaySettingsRepository.settings.value
        if (!settings.batteryThermalGuardEnabled) return

        val topology = _deviceTopology.value ?: ensureInitialized()
        val baseProfile = profileRepository.activeProfile.value ?: return
        val nowMs = System.currentTimeMillis()

        // Prefer fresh live telemetry when HUD is polling, otherwise read zero-overhead Android BatteryManager
        val batteryTempC = if (_backendType.value == BackendType.MOCK) {
            if (nowMs - lastLiveRefreshMs > 2000L) refreshLiveState()?.batteryTempC else _liveState.value?.batteryTempC
        } else {
            val freshCached = if (nowMs - lastLiveRefreshMs <= 2000L) _liveState.value?.batteryTempC else null
            freshCached ?: SystemTelemetryHelper.readBatteryFallback(appContext)?.batteryTempC
                ?: _liveState.value?.batteryTempC
        }

        val decision = thermalGuardGovernor.evaluate(
            batteryTempC = batteryTempC,
            targetTempC = settings.maxBatteryTempC,
            nowMs = nowMs,
            baseProfile = baseProfile,
            topology = topology
        )
        _thermalGuardStatus.value = decision.status

        if (decision.levelChanged) {
            val effectiveProfile = thermalGuardGovernor.buildEffectiveProfile(
                baseProfile = baseProfile,
                topology = topology,
                level = decision.newLevel
            )
            applyMutex.withLock {
                val result = currentBackend.applyProfile(
                    profile = effectiveProfile,
                    topology = topology,
                    overrideOemThermalCap = settings.overrideOemThermalCap
                )
                _liveState.value?.let { prev ->
                    _liveState.value = prev.copy(
                        cpuMaxFreqsKhz = if (result.actualCpuMaxFreqsKhz.isNotEmpty()) {
                            result.actualCpuMaxFreqsKhz
                        } else {
                            prev.cpuMaxFreqsKhz
                        },
                        gpuMaxFreqHz = result.actualGpuMaxFreqHz ?: prev.gpuMaxFreqHz,
                        batteryTempC = batteryTempC ?: prev.batteryTempC
                    )
                }
            }
        }
    }

    suspend fun setBypassCharging(enabled: Boolean): BypassChargingStatus {
        ensureInitialized()
        // Optimistically update switch state for crisp 1-tap UI feedback, then settle with verified hardware state
        _bypassChargingStatus.value = _bypassChargingStatus.value.copy(isEnabled = enabled)
        val status = currentBackend.setBypassCharging(enabled)
        _bypassChargingStatus.value = status
        overlaySettingsRepository.setBypassChargingEnabled(status.isEnabled)
        backgroundScope.launch {
            kotlinx.coroutines.delay(1000L)
            refreshBypassChargingStatus()
            refreshLiveState()
        }
        return status
    }

    suspend fun refreshBypassChargingStatus(): BypassChargingStatus {
        val status = runCatching { currentBackend.readBypassChargingStatus() }
            .getOrDefault(BypassChargingStatus())
        _bypassChargingStatus.value = status
        overlaySettingsRepository.setBypassChargingEnabled(status.isEnabled)
        return status
    }

    /**
     * Toggles the Floating Performance HUD from any entry point (Settings or Floating Picker).
     * Returns false if overlay permission is missing.
     */
    fun toggleHudOverlay(enabled: Boolean): Boolean {
        if (enabled) {
            if (!OverlayPermissionHelper.canDrawOverlays(appContext)) {
                return false
            }
            overlaySettingsRepository.setHudEnabled(true)
            FloatingOverlayService.start(appContext)
        } else {
            overlaySettingsRepository.setHudEnabled(false)
            if (!needsActiveBackgroundService()) {
                FloatingOverlayService.stop(appContext)
            }
        }
        return true
    }

    suspend fun applyStockProfile(): ApplyResult? {
        val topology = ensureInitialized()
        val stockProfile = profiles.value.find { it.isStock }
            ?: RecommendedPresetGenerator.generatePresets(topology).find { it.isStock }
            ?: return null
        return applyProfile(stockProfile)
    }

    suspend fun cycleToNextProfile(): Pair<Profile, ApplyResult>? {
        ensureInitialized()
        val allProfiles = profileRepository.profiles.value
        val next = overlaySettingsRepository.resolveNextCycleProfile(
            allProfiles = allProfiles,
            currentActiveProfileId = profileRepository.activeProfile.value?.id
        ) ?: return null
        val result = applyProfile(next)
        return next to result
    }

    fun saveProfile(profile: Profile) {
        profileRepository.saveProfile(profile)
        ClockForgeTileService.requestTileUpdate(appContext)
    }

    fun deleteProfile(id: String) {
        profileRepository.deleteProfile(id)
        val currentSettings = overlaySettingsRepository.settings.value
        if (id in currentSettings.cycleProfileIds) {
            overlaySettingsRepository.setCycleProfileIds(currentSettings.cycleProfileIds.filterNot { it == id })
        }
        if (currentSettings.bootProfileId == id) {
            overlaySettingsRepository.setBootProfileId(null)
        }
        if (currentSettings.perAppDefaultProfileId == id) {
            overlaySettingsRepository.setPerAppDefaultProfileId(null)
        }
        if (currentSettings.perAppProfileRules.values.any { it == id }) {
            overlaySettingsRepository.updateSettings { s ->
                s.copy(perAppProfileRules = s.perAppProfileRules.filterValues { it != id })
            }
        }
        ClockForgeTileService.requestTileUpdate(appContext)
    }

    fun generateRecommendedPresets() {
        val topology = _deviceTopology.value ?: return
        profileRepository.initializeWithRecommendedPresets(topology)
        ClockForgeTileService.requestTileUpdate(appContext)
    }

    fun exportProfilesJson(profilesToExport: List<Profile> = profileRepository.profiles.value): String {
        val includeAppRules = profilesToExport.size > 1
        return ProfileBackupManager.exportToJson(
            profiles = profilesToExport,
            topology = _deviceTopology.value,
            overlaySettings = overlaySettingsRepository.settings.value,
            includeAppRules = includeAppRules
        )
    }

    fun exportProfilesZip(profilesToExport: List<Profile> = profileRepository.profiles.value): ByteArray {
        val includeAppRules = profilesToExport.size > 1
        return ProfileBackupManager.exportToZipBytes(
            profiles = profilesToExport,
            topology = _deviceTopology.value,
            overlaySettings = overlaySettingsRepository.settings.value,
            includeAppRules = includeAppRules
        )
    }

    suspend fun importProfilesFromBytes(bytes: ByteArray): ImportedConfigResult {
        val topology = ensureInitialized()
        val imported = ProfileBackupManager.importFromBytes(bytes = bytes, targetTopology = topology)
        imported.profiles.forEach { profile ->
            profileRepository.saveProfile(profile)
        }

        val validIds = profileRepository.profiles.value.map { it.id }.toSet()
        if (imported.perAppProfileRules.isNotEmpty() ||
            imported.cycleProfileIds.isNotEmpty() ||
            imported.perAppDefaultProfileId != null
        ) {
            overlaySettingsRepository.updateSettings { current ->
                val mergedRules = current.perAppProfileRules.toMutableMap()
                imported.perAppProfileRules
                    .filterValues { it in validIds }
                    .forEach { (pkg, id) -> mergedRules[pkg] = id }

                val mergedCycle = imported.cycleProfileIds
                    .filter { it in validIds }
                    .ifEmpty { current.cycleProfileIds }

                val mergedDefault = imported.perAppDefaultProfileId
                    ?.takeIf { it in validIds }
                    ?: current.perAppDefaultProfileId

                current.copy(
                    perAppProfileRules = mergedRules,
                    perAppDefaultProfileId = mergedDefault,
                    cycleProfileIds = mergedCycle
                )
            }
        }

        ClockForgeTileService.requestTileUpdate(appContext)
        return imported
    }

    companion object {
        private const val PREFS_NAME = "freqdeck_runtime_prefs"
        private const val KEY_BACKEND_TYPE = "backend_type"
        private const val KEY_MOCK_TOPOLOGY = "mock_topology"
        private const val KEY_MIGRATED_DEFAULT_LOCK_SYSFS = "migrated_default_lock_sysfs_v1"
        private const val KEY_MIGRATED_DEFAULT_OEM_THERMAL_OVERRIDE = "migrated_default_oem_thermal_override_v1"
        private val DEFAULT_CYCLE_IDS = setOf("preset_balanced", "preset_low", "preset_ultra_low")

        @Volatile
        private var instance: FreqDeckController? = null

        fun getInstance(context: Context): FreqDeckController {
            return instance ?: synchronized(this) {
                instance ?: FreqDeckController(context.applicationContext).also { instance = it }
            }
        }
    }
}
