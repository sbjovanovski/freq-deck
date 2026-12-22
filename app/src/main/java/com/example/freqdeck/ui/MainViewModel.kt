package com.example.freqdeck.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.freqdeck.data.FreqDeckController
import com.example.freqdeck.data.backend.MockTopologyType
import com.example.freqdeck.data.logging.CommandLogger
import com.example.freqdeck.data.model.BenchmarkResult
import com.example.freqdeck.data.model.CommandLogEntry
import com.example.freqdeck.data.model.DeviceTopology
import com.example.freqdeck.data.model.HudLayoutMode
import com.example.freqdeck.data.model.LiveHardwareState
import com.example.freqdeck.data.model.OverlaySettings
import com.example.freqdeck.data.model.OverlayTapAction
import com.example.freqdeck.data.model.Profile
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
            if (!controller.overlaySettings.value.hudEnabled) {
                FloatingOverlayService.stop(appContext)
            }
            _uiState.update { it.copy(toastMessage = "Floating switcher stopped") }
        }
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
