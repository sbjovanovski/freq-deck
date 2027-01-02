package com.example.freqdeck.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.freqdeck.BuildConfig
import com.example.freqdeck.data.FreqDeckController
import com.example.freqdeck.data.backend.MockTopologyType
import com.example.freqdeck.data.logging.CommandLogger
import com.example.freqdeck.data.model.BenchmarkResult
import com.example.freqdeck.data.model.BypassChargingStatus
import com.example.freqdeck.data.model.CommandLogEntry
import com.example.freqdeck.data.model.DeviceTopology
import com.example.freqdeck.data.model.HudLayoutMode
import com.example.freqdeck.data.model.LiveHardwareState
import com.example.freqdeck.data.model.OverlaySettings
import com.example.freqdeck.data.model.OverlayTapAction
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.data.model.ThermalGuardStatus
import com.example.freqdeck.data.update.GitHubUpdateChecker
import com.example.freqdeck.data.update.UpdateCheckResult
import com.example.freqdeck.data.update.UpdateInfo
import com.example.freqdeck.service.FloatingOverlayService
import com.example.freqdeck.util.InstalledAppInfo
import com.example.freqdeck.util.OverlayPermissionHelper
import com.example.freqdeck.util.OverlayPermissionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class BackendType {
    ROOT,
    MOCK
}

data class AppUpdateUiState(
    val currentGitTag: String = BuildConfig.APP_GIT_TAG,
    val isChecking: Boolean = false,
    val statusMessage: String? = null,
    val availableUpdate: UpdateInfo? = null,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f
)

data class MainUiState(
    val backendType: BackendType = BackendType.MOCK,
    val mockTopologyType: MockTopologyType = MockTopologyType.THREE_CLUSTER,
    val deviceTopology: DeviceTopology? = null,
    val liveState: LiveHardwareState? = null,
    val profiles: List<Profile> = emptyList(),
    val activeProfile: Profile? = null,
    val overlaySettings: OverlaySettings = OverlaySettings(),
    val isOverlayRunning: Boolean = false,
    val isHudRunning: Boolean = false,
    val benchmarkResults: List<BenchmarkResult> = emptyList(),
    val permissionStatus: OverlayPermissionStatus = OverlayPermissionStatus(
        canDrawOverlays = false,
        hasUsageStats = false,
        hasNotificationPermission = true
    ),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val isLoadingApps: Boolean = false,
    val isApplyingProfile: Boolean = false,
    val isRefreshing: Boolean = false,
    val isRootGranted: Boolean? = null,
    val bypassChargingStatus: BypassChargingStatus = BypassChargingStatus(),
    val thermalGuardStatus: ThermalGuardStatus = ThermalGuardStatus(),
    val updateState: AppUpdateUiState = AppUpdateUiState(),
    val toastMessage: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val controller = FreqDeckController.getInstance(appContext)

    private val _uiState = MutableStateFlow(
        MainUiState(
            backendType = controller.backendType.value,
            mockTopologyType = controller.mockTopologyType.value,
            overlaySettings = controller.overlaySettings.value,
            isOverlayRunning = FloatingOverlayService.isBubbleRunning.value,
            isHudRunning = FloatingOverlayService.isHudRunning.value,
            permissionStatus = OverlayPermissionHelper.checkAllPermissions(appContext)
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    val commandLogs: StateFlow<List<CommandLogEntry>> = CommandLogger.logs

    private var pollingJob: Job? = null

    init {
        observeController()
        initBackend(controller.backendType.value, controller.mockTopologyType.value)
    }

    private fun observeController() {
        viewModelScope.launch {
            controller.backendType.collect { type ->
                _uiState.update { it.copy(backendType = type) }
            }
        }
        viewModelScope.launch {
            controller.mockTopologyType.collect { mockType ->
                _uiState.update { it.copy(mockTopologyType = mockType) }
            }
        }
        viewModelScope.launch {
            controller.deviceTopology.collect { topology ->
                _uiState.update { it.copy(deviceTopology = topology) }
            }
        }
        viewModelScope.launch {
            controller.liveState.collect { live ->
                _uiState.update { it.copy(liveState = live) }
            }
        }
        viewModelScope.launch {
            controller.profiles.collect { list ->
                _uiState.update { it.copy(profiles = list) }
            }
        }
        viewModelScope.launch {
            controller.activeProfile.collect { active ->
                _uiState.update { it.copy(activeProfile = active) }
            }
        }
        viewModelScope.launch {
            controller.overlaySettings.collect { settings ->
                _uiState.update { it.copy(overlaySettings = settings) }
            }
        }
        viewModelScope.launch {
            controller.isApplyingProfile.collect { applying ->
                _uiState.update { it.copy(isApplyingProfile = applying) }
            }
        }
        viewModelScope.launch {
            controller.isRefreshing.collect { refreshing ->
                _uiState.update { it.copy(isRefreshing = refreshing) }
            }
        }
        viewModelScope.launch {
            controller.isRootGranted.collect { granted ->
                _uiState.update { it.copy(isRootGranted = granted) }
            }
        }
        viewModelScope.launch {
            FloatingOverlayService.isBubbleRunning.collect { running ->
                _uiState.update { it.copy(isOverlayRunning = running) }
            }
        }
        viewModelScope.launch {
            FloatingOverlayService.isHudRunning.collect { running ->
                _uiState.update { it.copy(isHudRunning = running) }
            }
        }
        viewModelScope.launch {
            controller.bypassChargingStatus.collect { status ->
                _uiState.update { it.copy(bypassChargingStatus = status) }
            }
        }
        viewModelScope.launch {
            controller.thermalGuardStatus.collect { status ->
                _uiState.update { it.copy(thermalGuardStatus = status) }
            }
        }
    }

    fun selectBackend(type: BackendType) {
        if (_uiState.value.backendType == type) return
        initBackend(type, _uiState.value.mockTopologyType)
    }

    fun setMockTopologyType(topologyType: MockTopologyType) {
        if (_uiState.value.backendType == BackendType.MOCK) {
            initBackend(BackendType.MOCK, topologyType)
        } else {
            _uiState.update { it.copy(mockTopologyType = topologyType) }
        }
    }

    private fun initBackend(type: BackendType, mockType: MockTopologyType) {
        viewModelScope.launch {
            try {
                controller.initializeBackend(type, mockType)
                startPolling()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        toastMessage = "Backend initialization error: ${e.localizedMessage}"
                    )
                }
            }
        }
    }

    fun refreshTopology() {
        val type = _uiState.value.backendType
        val mockType = _uiState.value.mockTopologyType
        initBackend(type, mockType)
    }

    private fun startPolling() {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            while (isActive) {
                controller.refreshLiveState()
                delay(2000)
            }
        }
    }

    fun applyProfile(profile: Profile) {
        viewModelScope.launch {
            try {
                val result = controller.applyProfile(profile)
                val msg = if (result.warnings.isNotEmpty()) {
                    "${result.message}\n${result.warnings.joinToString("\n")}"
                } else {
                    result.message
                }
                _uiState.update { it.copy(toastMessage = msg) }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(toastMessage = "Error applying profile: ${e.localizedMessage}")
                }
            }
        }
    }

    fun applyStockProfile() {
        viewModelScope.launch {
            try {
                val result = controller.applyStockProfile()
                if (result != null) {
                    val msg = if (result.warnings.isNotEmpty()) {
                        "${result.message}\n${result.warnings.joinToString("\n")}"
                    } else {
                        result.message
                    }
                    _uiState.update { it.copy(toastMessage = msg) }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(toastMessage = "Error restoring stock profile: ${e.localizedMessage}")
                }
            }
        }
    }

    fun saveProfile(profile: Profile) {
        controller.saveProfile(profile)
        _uiState.update { it.copy(toastMessage = "Profile '${profile.name}' saved") }
    }

    fun deleteProfile(id: String) {
        val profile = _uiState.value.profiles.find { it.id == id }
        controller.deleteProfile(id)
        _uiState.update { it.copy(toastMessage = "Profile '${profile?.name ?: id}' deleted") }
    }

    fun generateRecommendedPresets() {
        controller.generateRecommendedPresets()
        _uiState.update { it.copy(toastMessage = "Recommended presets re-generated") }
    }

    // --- Phase 2: Floating Overlay & Permissions ---

    fun refreshPermissionStatus() {
        val status = OverlayPermissionHelper.checkAllPermissions(appContext)
        _uiState.update { it.copy(permissionStatus = status) }
    }

    fun setOverlayEnabled(enabled: Boolean) {
        refreshPermissionStatus()
        if (enabled) {
            if (!OverlayPermissionHelper.canDrawOverlays(appContext)) {
                _uiState.update {
                    it.copy(toastMessage = "Grant 'Display over other apps' permission first")
                }
                return
            }
            controller.overlaySettingsRepository.setOverlayEnabled(true)
            FloatingOverlayService.start(appContext)
            _uiState.update { it.copy(toastMessage = "Floating switcher enabled") }
        } else {
            controller.overlaySettingsRepository.setOverlayEnabled(false)
            if (!controller.needsActiveBackgroundService()) {
                FloatingOverlayService.stop(appContext)
            }
            _uiState.update { it.copy(toastMessage = "Floating switcher stopped") }
        }
    }

    fun setPerAppAutoSwitchEnabled(enabled: Boolean) {
        refreshPermissionStatus()
        controller.overlaySettingsRepository.setPerAppAutoSwitchEnabled(enabled)
        if (enabled) {
            if (!OverlayPermissionHelper.hasUsageStatsPermission(appContext)) {
                _uiState.update {
                    it.copy(toastMessage = "Grant Usage Access permission for Per-App Auto-Profiles")
                }
            } else {
                FloatingOverlayService.start(appContext)
                _uiState.update { it.copy(toastMessage = "Per-app auto-profile switching enabled") }
            }
        } else {
            if (!controller.needsActiveBackgroundService()) {
                FloatingOverlayService.stop(appContext)
            }
            _uiState.update { it.copy(toastMessage = "Per-app auto-profile switching disabled") }
        }
    }

    fun setBatteryThermalGuardEnabled(enabled: Boolean) {
        viewModelScope.launch {
            controller.setBatteryThermalGuardEnabled(enabled)
            val targetC = controller.overlaySettings.value.maxBatteryTempC.toInt()
            _uiState.update {
                it.copy(
                    toastMessage = if (enabled) {
                        "Battery Thermal Guard ON (target ≤${targetC}°C)"
                    } else {
                        "Battery Thermal Guard OFF"
                    }
                )
            }
        }
    }

    fun setMaxBatteryTempC(tempC: Float) {
        viewModelScope.launch {
            controller.setMaxBatteryTempC(tempC)
        }
    }

    fun setBypassChargingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val status = controller.setBypassCharging(enabled)
            _uiState.update {
                it.copy(
                    toastMessage = status.message ?: if (status.isEnabled) {
                        "Bypass charging enabled"
                    } else {
                        "Bypass charging disabled"
                    }
                )
            }
        }
    }

    fun setOverrideOemThermalCap(enabled: Boolean) {
        viewModelScope.launch {
            val result = controller.setOverrideOemThermalCap(enabled)
            _uiState.update {
                it.copy(
                    toastMessage = if (enabled) {
                        result?.message ?: "OEM thermal cap override ON (die safety kept)"
                    } else {
                        "OEM thermal cap override OFF (stock thermal restored)"
                    }
                )
            }
        }
    }

    fun setAppProfileRule(packageName: String, profileId: String?) {
        controller.overlaySettingsRepository.setAppProfileRule(packageName, profileId)
    }

    fun setPerAppDefaultProfileId(profileId: String?) {
        controller.overlaySettingsRepository.setPerAppDefaultProfileId(profileId)
    }

    fun setHudEnabled(enabled: Boolean) {
        refreshPermissionStatus()
        if (!controller.toggleHudOverlay(enabled)) {
            _uiState.update {
                it.copy(toastMessage = "Grant 'Display over other apps' permission first")
            }
            return
        }
        _uiState.update {
            it.copy(toastMessage = if (enabled) "Floating Performance HUD enabled" else "Floating Performance HUD stopped")
        }
    }

    fun setHudOpacity(opacity: Float) {
        controller.overlaySettingsRepository.setHudOpacity(opacity)
    }

    fun setHudTouchThrough(enabled: Boolean) {
        controller.overlaySettingsRepository.setHudTouchThrough(enabled)
    }

    fun setHudLayoutMode(mode: HudLayoutMode) {
        controller.overlaySettingsRepository.setHudLayoutMode(mode)
    }

    fun setHudShowFps(show: Boolean) {
        controller.overlaySettingsRepository.setHudShowFps(show)
    }

    fun setHudShowCpu(show: Boolean) {
        controller.overlaySettingsRepository.setHudShowCpu(show)
    }

    fun setHudShowGpu(show: Boolean) {
        controller.overlaySettingsRepository.setHudShowGpu(show)
    }

    fun setHudShowBattery(show: Boolean) {
        controller.overlaySettingsRepository.setHudShowBattery(show)
    }

    fun setHudShowPower(show: Boolean) {
        controller.overlaySettingsRepository.setHudShowPower(show)
    }

    fun setHudShowRam(show: Boolean) {
        controller.overlaySettingsRepository.setHudShowRam(show)
    }

    // --- Profile Backup / Restore (JSON & ZIP) ---

    fun exportProfilesToUri(
        uri: Uri,
        asZip: Boolean,
        singleProfile: Profile? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val targets = if (singleProfile != null) {
                    listOf(singleProfile)
                } else {
                    controller.profiles.value
                }
                require(targets.isNotEmpty()) { "No profiles available to export." }
                val bytes = if (asZip) {
                    controller.exportProfilesZip(targets)
                } else {
                    controller.exportProfilesJson(targets).toByteArray(Charsets.UTF_8)
                }
                appContext.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: throw IllegalStateException("Unable to open destination file.")

                val label = if (singleProfile != null) {
                    "Exported '${singleProfile.name}'"
                } else {
                    "Exported ${targets.size} profiles"
                }
                val ext = if (asZip) "ZIP" else "JSON"
                "$label ($ext)"
            }.onSuccess { msg ->
                _uiState.update { it.copy(toastMessage = msg) }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(toastMessage = "Export failed: ${err.localizedMessage ?: "Unknown error"}")
                }
            }
        }
    }

    fun importProfilesFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Unable to read selected file.")
                controller.importProfilesFromBytes(bytes)
            }.onSuccess { imported ->
                val count = imported.profiles.size
                val plural = if (count == 1) "profile" else "profiles"
                val formatLabel = if (imported.fromZip) "ZIP" else "JSON"
                val adaptNote = if (imported.adaptedForDifferentDevice && imported.sourceSocModel != null) {
                    " (adapted from ${imported.sourceSocModel})"
                } else {
                    ""
                }
                _uiState.update {
                    it.copy(toastMessage = "Imported $count $plural from $formatLabel$adaptNote")
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(toastMessage = "Import failed: ${err.localizedMessage ?: "Invalid config file"}")
                }
            }
        }
    }

    fun recordBenchmarkResult(result: BenchmarkResult) {
        _uiState.update {
            it.copy(
                benchmarkResults = listOf(result) + it.benchmarkResults.take(19),
                toastMessage = "Benchmark completed for ${result.profileName}"
            )
        }
    }

    fun clearBenchmarkResults() {
        _uiState.update { it.copy(benchmarkResults = emptyList()) }
    }

    suspend fun refreshLiveStateNow() {
        controller.refreshLiveState()
    }

    // --- GitHub APK Updater ---

    fun checkForUpdates() {
        if (_uiState.value.updateState.isChecking || _uiState.value.updateState.isDownloading) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    updateState = it.updateState.copy(
                        isChecking = true,
                        statusMessage = "Checking ${GitHubUpdateChecker.REPO_SLUG}..."
                    )
                )
            }
            when (val result = GitHubUpdateChecker.checkForUpdates(BuildConfig.APP_GIT_TAG)) {
                is UpdateCheckResult.UpdateAvailable -> {
                    _uiState.update {
                        it.copy(
                            updateState = it.updateState.copy(
                                isChecking = false,
                                statusMessage = "Update available: ${result.info.latestVersion}",
                                availableUpdate = result.info
                            ),
                            toastMessage = "New FreqDeck update ${result.info.latestVersion} available!"
                        )
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    _uiState.update {
                        it.copy(
                            updateState = it.updateState.copy(
                                isChecking = false,
                                statusMessage = "Up to date (${result.currentVersion})",
                                availableUpdate = null
                            ),
                            toastMessage = "FreqDeck is up to date (${result.currentVersion})"
                        )
                    }
                }
                is UpdateCheckResult.NoReleasesYet -> {
                    _uiState.update {
                        it.copy(
                            updateState = it.updateState.copy(
                                isChecking = false,
                                statusMessage = "No GitHub releases published yet",
                                availableUpdate = null
                            ),
                            toastMessage = "No releases published yet on GitHub"
                        )
                    }
                }
                is UpdateCheckResult.Error -> {
                    _uiState.update {
                        it.copy(
                            updateState = it.updateState.copy(
                                isChecking = false,
                                statusMessage = result.message,
                                availableUpdate = null
                            ),
                            toastMessage = result.message
                        )
                    }
                }
            }
        }
    }

    fun downloadAndInstallUpdate() {
        val info = _uiState.value.updateState.availableUpdate ?: return
        val downloadUrl = info.apkDownloadUrl ?: return
        if (_uiState.value.updateState.isDownloading) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    updateState = it.updateState.copy(
                        isDownloading = true,
                        downloadProgress = 0f
                    )
                )
            }
            try {
                val apkFile = GitHubUpdateChecker.downloadApk(
                    context = appContext,
                    downloadUrl = downloadUrl,
                    fileName = info.apkFileName ?: "FreqDeck-${info.latestVersion}.apk",
                    onProgress = { progress ->
                        _uiState.update {
                            it.copy(updateState = it.updateState.copy(downloadProgress = progress))
                        }
                    }
                )
                _uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isDownloading = false,
                            downloadProgress = 1f,
                            availableUpdate = null,
                            statusMessage = "Downloaded ${apkFile.name} — opening installer"
                        )
                    )
                }
                appContext.startActivity(GitHubUpdateChecker.createInstallIntent(appContext, apkFile))
            } catch (e: Exception) {
                val msg = "APK download failed: ${e.localizedMessage}"
                _uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isDownloading = false,
                            downloadProgress = 0f,
                            statusMessage = msg
                        ),
                        toastMessage = msg
                    )
                }
            }
        }
    }

    fun dismissUpdateDialog() {
        _uiState.update {
            it.copy(updateState = it.updateState.copy(availableUpdate = null))
        }
    }

    fun setBubbleSizeDp(sizeDp: Int) {
        controller.overlaySettingsRepository.setBubbleSizeDp(sizeDp)
    }

    fun setBubbleOpacity(opacity: Float) {
        controller.overlaySettingsRepository.setBubbleOpacity(opacity)
    }

    fun setEdgeSnapEnabled(enabled: Boolean) {
        controller.overlaySettingsRepository.setEdgeSnapEnabled(enabled)
    }

    fun setHapticFeedbackEnabled(enabled: Boolean) {
        controller.overlaySettingsRepository.setHapticFeedbackEnabled(enabled)
    }

    fun setApplyOnBootEnabled(enabled: Boolean) {
        if (enabled && controller.overlaySettings.value.bootProfileId == null) {
            val fallbackId = controller.activeProfile.value?.id
                ?: controller.profiles.value.find { it.isStock }?.id
                ?: controller.profiles.value.firstOrNull()?.id
            if (fallbackId != null) {
                controller.overlaySettingsRepository.setBootProfileId(fallbackId)
            }
        }
        controller.overlaySettingsRepository.setApplyOnBootEnabled(enabled)
    }

    fun setBootProfileId(profileId: String?) {
        controller.overlaySettingsRepository.setBootProfileId(profileId)
    }

    fun setAutoStartOverlayOnBoot(enabled: Boolean) {
        refreshPermissionStatus()
        if (enabled && !OverlayPermissionHelper.canDrawOverlays(appContext)) {
            _uiState.update {
                it.copy(toastMessage = "Grant 'Display over other apps' permission so the floating button can start on boot")
            }
        }
        controller.overlaySettingsRepository.setAutoStartOverlayOnBoot(enabled)
    }

    fun setTapActionMode(mode: OverlayTapAction) {
        controller.overlaySettingsRepository.setTapActionMode(mode)
    }

    fun toggleCycleProfileId(profileId: String) {
        controller.overlaySettingsRepository.toggleCycleProfileId(profileId)
    }

    fun setOnlyShowInManagedApps(enabled: Boolean) {
        refreshPermissionStatus()
        if (enabled && !OverlayPermissionHelper.hasUsageStatsPermission(appContext)) {
            _uiState.update {
                it.copy(toastMessage = "Grant Usage Access permission for foreground app detection")
            }
        }
        controller.overlaySettingsRepository.setOnlyShowInManagedApps(enabled)
    }

    fun toggleManagedAppPackage(packageName: String) {
        controller.overlaySettingsRepository.toggleManagedAppPackage(packageName)
    }

    fun loadInstalledApps() {
        if (_uiState.value.isLoadingApps) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingApps = true) }
            val apps = withContext(Dispatchers.IO) {
                OverlayPermissionHelper.loadLaunchableApps(appContext)
            }
            _uiState.update {
                it.copy(installedApps = apps, isLoadingApps = false)
            }
        }
    }

    fun clearLogs() {
        CommandLogger.clear()
        _uiState.update { it.copy(toastMessage = "Command logs cleared") }
    }

    fun showToast(message: String) {
        _uiState.update { it.copy(toastMessage = message) }
    }

    fun clearToastMessage() {
        _uiState.update { it.copy(toastMessage = null) }
    }
}
