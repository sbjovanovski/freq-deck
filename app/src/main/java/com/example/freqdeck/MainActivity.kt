package com.example.freqdeck

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.freqdeck.data.backend.MockSysfsBackend
import com.example.freqdeck.data.backend.MockTopologyType
import com.example.freqdeck.data.model.BenchmarkResult
import com.example.freqdeck.data.model.CommandLogEntry
import com.example.freqdeck.data.model.HudLayoutMode
import com.example.freqdeck.data.model.LiveHardwareState
import com.example.freqdeck.data.model.OverlayTapAction
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.ui.BackendType
import com.example.freqdeck.ui.MainUiState
import com.example.freqdeck.ui.MainViewModel
import com.example.freqdeck.ui.components.ProfileEditorDialog
import com.example.freqdeck.ui.components.UpdateAvailableDialog
import com.example.freqdeck.ui.screens.BenchmarkScreen
import com.example.freqdeck.ui.screens.CommandLogSheet
import com.example.freqdeck.ui.screens.DashboardScreen
import com.example.freqdeck.ui.screens.OverlaySettingsScreen
import com.example.freqdeck.ui.screens.ProfileManagerScreen
import com.example.freqdeck.ui.screens.SettingsScreen
import com.example.freqdeck.ui.theme.FreqDeckTheme

enum class AppScreen {
    DASHBOARD,
    PROFILE_MANAGER,
    OVERLAY_SETTINGS,
    SETTINGS,
    BENCHMARK
}

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            FreqDeckTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                val commandLogs by viewModel.commandLogs.collectAsStateWithLifecycle()
                val context = LocalContext.current

                LaunchedEffect(uiState.toastMessage) {
                    val msg = uiState.toastMessage
                    if (!msg.isNullOrBlank()) {
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        viewModel.clearToastMessage()
                    }
                }

                MainAppContent(
                    uiState = uiState,
                    commandLogs = commandLogs,
                    onSelectBackend = viewModel::selectBackend,
                    onSelectMockTopology = viewModel::setMockTopologyType,
                    onApplyProfile = viewModel::applyProfile,
                    onApplyStock = viewModel::applyStockProfile,
                    onSaveProfile = viewModel::saveProfile,
                    onDeleteProfile = viewModel::deleteProfile,
                    onGeneratePresets = viewModel::generateRecommendedPresets,
                    onClearLogs = viewModel::clearLogs,
                    onRefreshTopology = viewModel::refreshTopology,
                    onRefreshPermissions = viewModel::refreshPermissionStatus,
                    onSetOverlayEnabled = viewModel::setOverlayEnabled,
                    onSetBubbleSizeDp = viewModel::setBubbleSizeDp,
                    onSetBubbleOpacity = viewModel::setBubbleOpacity,
                    onSetEdgeSnapEnabled = viewModel::setEdgeSnapEnabled,
                    onSetHapticFeedbackEnabled = viewModel::setHapticFeedbackEnabled,
                    onSetHudEnabled = viewModel::setHudEnabled,
                    onSetHudOpacity = viewModel::setHudOpacity,
                    onSetHudTouchThrough = viewModel::setHudTouchThrough,
                    onSetHudLayoutMode = viewModel::setHudLayoutMode,
                    onSetHudShowFps = viewModel::setHudShowFps,
                    onSetHudShowCpu = viewModel::setHudShowCpu,
                    onSetHudShowGpu = viewModel::setHudShowGpu,
                    onSetHudShowBattery = viewModel::setHudShowBattery,
                    onSetHudShowPower = viewModel::setHudShowPower,
                    onSetHudShowRam = viewModel::setHudShowRam,
                    onSetPerAppAutoSwitchEnabled = viewModel::setPerAppAutoSwitchEnabled,
                    onSetAppProfileRule = viewModel::setAppProfileRule,
                    onSetPerAppDefaultProfileId = viewModel::setPerAppDefaultProfileId,
                    onSetBatteryThermalGuardEnabled = viewModel::setBatteryThermalGuardEnabled,
                    onSetMaxBatteryTempC = viewModel::setMaxBatteryTempC,
                    onSetBypassChargingEnabled = viewModel::setBypassChargingEnabled,
                    onSetOverrideOemThermalCap = viewModel::setOverrideOemThermalCap,
                    onExportProfiles = viewModel::exportProfilesToUri,
                    onImportProfiles = viewModel::importProfilesFromUri,
                    onSetApplyOnBootEnabled = viewModel::setApplyOnBootEnabled,
                    onSetBootProfileId = viewModel::setBootProfileId,
                    onSetAutoStartOverlayOnBoot = viewModel::setAutoStartOverlayOnBoot,
                    onSetTapActionMode = viewModel::setTapActionMode,
                    onToggleCycleProfileId = viewModel::toggleCycleProfileId,
                    onSetOnlyShowInManagedApps = viewModel::setOnlyShowInManagedApps,
                    onToggleManagedAppPackage = viewModel::toggleManagedAppPackage,
                    onLoadInstalledApps = viewModel::loadInstalledApps,
                    onRecordBenchmarkResult = viewModel::recordBenchmarkResult,
                    onClearBenchmarkResults = viewModel::clearBenchmarkResults,
                    onRefreshLiveState = viewModel::refreshLiveStateNow,
                    onCheckForUpdates = viewModel::checkForUpdates,
                    onDownloadAndInstallUpdate = viewModel::downloadAndInstallUpdate,
                    onDismissUpdateDialog = viewModel::dismissUpdateDialog,
                    onShowMessage = viewModel::showToast
                )
            }
        }
    }
}

@Composable
fun MainAppContent(
    uiState: MainUiState,
    commandLogs: List<CommandLogEntry>,
    onSelectBackend: (BackendType) -> Unit,
    onSelectMockTopology: (MockTopologyType) -> Unit,
    onApplyProfile: (Profile) -> Unit,
    onApplyStock: () -> Unit,
    onSaveProfile: (Profile) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onGeneratePresets: () -> Unit,
    onClearLogs: () -> Unit,
    onRefreshTopology: () -> Unit,
    onRefreshPermissions: () -> Unit,
    onSetOverlayEnabled: (Boolean) -> Unit,
    onSetBubbleSizeDp: (Int) -> Unit,
    onSetBubbleOpacity: (Float) -> Unit,
    onSetEdgeSnapEnabled: (Boolean) -> Unit,
    onSetHapticFeedbackEnabled: (Boolean) -> Unit,
    onSetHudEnabled: (Boolean) -> Unit,
    onSetHudOpacity: (Float) -> Unit,
    onSetHudTouchThrough: (Boolean) -> Unit,
    onSetHudLayoutMode: (HudLayoutMode) -> Unit,
    onSetHudShowFps: (Boolean) -> Unit,
    onSetHudShowCpu: (Boolean) -> Unit,
    onSetHudShowGpu: (Boolean) -> Unit,
    onSetHudShowBattery: (Boolean) -> Unit,
    onSetHudShowPower: (Boolean) -> Unit,
    onSetHudShowRam: (Boolean) -> Unit,
    onSetPerAppAutoSwitchEnabled: (Boolean) -> Unit,
    onSetAppProfileRule: (String, String?) -> Unit,
    onSetPerAppDefaultProfileId: (String?) -> Unit,
    onSetBatteryThermalGuardEnabled: (Boolean) -> Unit,
    onSetMaxBatteryTempC: (Float) -> Unit,
    onSetBypassChargingEnabled: (Boolean) -> Unit,
    onSetOverrideOemThermalCap: (Boolean) -> Unit,
    onExportProfiles: (Uri, Boolean, Profile?) -> Unit,
    onImportProfiles: (Uri) -> Unit,
    onSetApplyOnBootEnabled: (Boolean) -> Unit,
    onSetBootProfileId: (String?) -> Unit,
    onSetAutoStartOverlayOnBoot: (Boolean) -> Unit,
    onSetTapActionMode: (OverlayTapAction) -> Unit,
    onToggleCycleProfileId: (String) -> Unit,
    onSetOnlyShowInManagedApps: (Boolean) -> Unit,
    onToggleManagedAppPackage: (String) -> Unit,
    onLoadInstalledApps: () -> Unit,
    onRecordBenchmarkResult: (BenchmarkResult) -> Unit,
    onClearBenchmarkResults: () -> Unit,
    onRefreshLiveState: suspend () -> Unit,
    onCheckForUpdates: () -> Unit,
    onDownloadAndInstallUpdate: () -> Unit,
    onDismissUpdateDialog: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    var currentScreen by remember { mutableStateOf(AppScreen.DASHBOARD) }
    var showLogSheet by remember { mutableStateOf(false) }
    var showProfileEditor by remember { mutableStateOf(false) }
    var profileToEdit by remember { mutableStateOf<Profile?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { _ ->
            when (currentScreen) {
                AppScreen.DASHBOARD -> {
                    DashboardScreen(
                        state = uiState,
                        logCount = commandLogs.size,
                        onSelectBackend = onSelectBackend,
                        onSelectMockTopology = onSelectMockTopology,
                        onApplyStock = onApplyStock,
                        onOpenProfileManager = { currentScreen = AppScreen.PROFILE_MANAGER },
                        onOpenOverlaySettings = {
                            onRefreshPermissions()
                            currentScreen = AppScreen.OVERLAY_SETTINGS
                        },
                        onOpenSettings = {
                            onRefreshPermissions()
                            currentScreen = AppScreen.SETTINGS
                        },
                        onOpenBenchmark = { currentScreen = AppScreen.BENCHMARK },
                        onOpenLogSheet = { showLogSheet = true },
                        onRefreshTopology = onRefreshTopology,
                        onSetBatteryThermalGuardEnabled = onSetBatteryThermalGuardEnabled,
                        onSetMaxBatteryTempC = onSetMaxBatteryTempC,
                        onSetBypassChargingEnabled = onSetBypassChargingEnabled,
                        onSetOverrideOemThermalCap = onSetOverrideOemThermalCap
                    )
                }
                AppScreen.PROFILE_MANAGER -> {
                    ProfileManagerScreen(
                        profiles = uiState.profiles,
                        activeProfile = uiState.activeProfile,
                        topology = uiState.deviceTopology,
                        onBack = { currentScreen = AppScreen.DASHBOARD },
                        onApplyProfile = onApplyProfile,
                        onCreateProfile = {
                            profileToEdit = null
                            showProfileEditor = true
                        },
                        onEditProfile = { profile ->
                            profileToEdit = profile
                            showProfileEditor = true
                        },
                        onDeleteProfile = onDeleteProfile,
                        onGeneratePresets = onGeneratePresets,
                        onExportProfiles = onExportProfiles,
                        onImportProfiles = onImportProfiles
                    )
                }
                AppScreen.OVERLAY_SETTINGS -> {
                    OverlaySettingsScreen(
                        state = uiState,
                        onBack = { currentScreen = AppScreen.DASHBOARD },
                        onOpenSettings = {
                            onRefreshPermissions()
                            currentScreen = AppScreen.SETTINGS
                        },
                        onRefreshPermissions = onRefreshPermissions,
                        onSetOverlayEnabled = onSetOverlayEnabled,
                        onSetBubbleSizeDp = onSetBubbleSizeDp,
                        onSetBubbleOpacity = onSetBubbleOpacity,
                        onSetEdgeSnapEnabled = onSetEdgeSnapEnabled,
                        onSetHapticFeedbackEnabled = onSetHapticFeedbackEnabled,
                        onSetHudEnabled = onSetHudEnabled,
                        onSetHudOpacity = onSetHudOpacity,
                        onSetHudTouchThrough = onSetHudTouchThrough,
                        onSetHudLayoutMode = onSetHudLayoutMode,
                        onSetHudShowFps = onSetHudShowFps,
                        onSetHudShowCpu = onSetHudShowCpu,
                        onSetHudShowGpu = onSetHudShowGpu,
                        onSetHudShowBattery = onSetHudShowBattery,
                        onSetHudShowPower = onSetHudShowPower,
                        onSetHudShowRam = onSetHudShowRam,
                        onSetTapActionMode = onSetTapActionMode,
                        onToggleCycleProfileId = onToggleCycleProfileId,
                        onSetOnlyShowInManagedApps = onSetOnlyShowInManagedApps,
                        onToggleManagedAppPackage = onToggleManagedAppPackage,
                        onLoadInstalledApps = onLoadInstalledApps,
                        onShowMessage = onShowMessage
                    )
                }
                AppScreen.SETTINGS -> {
                    SettingsScreen(
                        state = uiState,
                        onBack = { currentScreen = AppScreen.DASHBOARD },
                        onRefreshPermissions = onRefreshPermissions,
                        onSetPerAppAutoSwitchEnabled = onSetPerAppAutoSwitchEnabled,
                        onSetAppProfileRule = onSetAppProfileRule,
                        onSetPerAppDefaultProfileId = onSetPerAppDefaultProfileId,
                        onSetBatteryThermalGuardEnabled = onSetBatteryThermalGuardEnabled,
                        onSetMaxBatteryTempC = onSetMaxBatteryTempC,
                        onSetBypassChargingEnabled = onSetBypassChargingEnabled,
                        onSetOverrideOemThermalCap = onSetOverrideOemThermalCap,
                        onLoadInstalledApps = onLoadInstalledApps,
                        onSetApplyOnBootEnabled = onSetApplyOnBootEnabled,
                        onSetBootProfileId = onSetBootProfileId,
                        onSetAutoStartOverlayOnBoot = onSetAutoStartOverlayOnBoot,
                        onExportProfiles = { uri, asZip -> onExportProfiles(uri, asZip, null) },
                        onImportProfiles = onImportProfiles,
                        onCheckForUpdates = onCheckForUpdates,
                        onShowMessage = onShowMessage
                    )
                }
                AppScreen.BENCHMARK -> {
                    BenchmarkScreen(
                        state = uiState,
                        results = uiState.benchmarkResults,
                        onBack = { currentScreen = AppScreen.DASHBOARD },
                        onApplyProfile = onApplyProfile,
                        onRecordResult = onRecordBenchmarkResult,
                        onClearResults = onClearBenchmarkResults,
                        onRefreshLiveState = onRefreshLiveState
                    )
                }
            }

            if (showLogSheet) {
                CommandLogSheet(
                    logs = commandLogs,
                    onClose = { showLogSheet = false },
                    onClearLogs = onClearLogs
                )
            }

            if (showProfileEditor && uiState.deviceTopology != null) {
                ProfileEditorDialog(
                    profileToEdit = profileToEdit,
                    topology = uiState.deviceTopology,
                    onDismiss = {
                        showProfileEditor = false
                        profileToEdit = null
                    },
                    onSave = { newProfile ->
                        onSaveProfile(newProfile)
                        showProfileEditor = false
                        profileToEdit = null
                    }
                )
            }

            val availableUpdate = uiState.updateState.availableUpdate
            if (availableUpdate != null) {
                UpdateAvailableDialog(
                    updateInfo = availableUpdate,
                    isDownloading = uiState.updateState.isDownloading,
                    downloadProgress = uiState.updateState.downloadProgress,
                    onDownloadAndInstall = onDownloadAndInstallUpdate,
                    onOpenGitHubRelease = {
                        val intent = Intent(Intent.ACTION_VIEW, availableUpdate.releaseUrl.toUri())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(intent)
                        onDismissUpdateDialog()
                    },
                    onDismiss = onDismissUpdateDialog
                )
            }
        }
    }
}

@Preview(name = "Main App Content Preview", showBackground = true)
@Composable
fun MainAppContentPreview() {
    FreqDeckTheme {
        val mockTopology = MockSysfsBackend.getMockTopology(MockTopologyType.THREE_CLUSTER)
        val mockState = MainUiState(
            backendType = BackendType.MOCK,
            mockTopologyType = MockTopologyType.THREE_CLUSTER,
            deviceTopology = mockTopology,
            liveState = LiveHardwareState(
                cpuCurFreqsKhz = mapOf(0 to 1200000L, 4 to 1800000L, 7 to 2400000L),
                cpuMaxFreqsKhz = mapOf(0 to 2000000L, 4 to 2800000L, 7 to 3360000L),
                gpuCurFreqHz = 680000000L,
                gpuMaxPwrlevel = 0,
                gpuThermalPwrlevel = 0
            ),
            activeProfile = Profile(
                id = "balanced",
                name = "Balanced Profile",
                description = "Optimal balance between performance and battery life",
                accentColorHex = "#00E5FF",
                iconTag = "balance",
                cpuMaxFreqsKhz = mapOf(0 to 1800000L, 4 to 2500000L, 7 to 2800000L),
                isStock = false
            )
        )

        MainAppContent(
            uiState = mockState,
            commandLogs = emptyList(),
            onSelectBackend = {},
            onSelectMockTopology = {},
            onApplyProfile = {},
            onApplyStock = {},
            onSaveProfile = {},
            onDeleteProfile = {},
            onGeneratePresets = {},
            onClearLogs = {},
            onRefreshTopology = {},
            onRefreshPermissions = {},
            onSetOverlayEnabled = {},
            onSetBubbleSizeDp = {},
            onSetBubbleOpacity = {},
            onSetEdgeSnapEnabled = {},
            onSetHapticFeedbackEnabled = {},
            onSetHudEnabled = {},
            onSetHudOpacity = {},
            onSetHudTouchThrough = {},
            onSetHudLayoutMode = {},
            onSetHudShowFps = {},
            onSetHudShowCpu = {},
            onSetHudShowGpu = {},
            onSetHudShowBattery = {},
            onSetHudShowPower = {},
            onSetHudShowRam = {},
            onSetPerAppAutoSwitchEnabled = {},
            onSetAppProfileRule = { _, _ -> },
            onSetPerAppDefaultProfileId = {},
            onSetBatteryThermalGuardEnabled = {},
            onSetMaxBatteryTempC = {},
            onSetBypassChargingEnabled = {},
            onSetOverrideOemThermalCap = {},
            onExportProfiles = { _, _, _ -> },
            onImportProfiles = {},
            onSetApplyOnBootEnabled = {},
            onSetBootProfileId = {},
            onSetAutoStartOverlayOnBoot = {},
            onSetTapActionMode = {},
            onToggleCycleProfileId = {},
            onSetOnlyShowInManagedApps = {},
            onToggleManagedAppPackage = {},
            onLoadInstalledApps = {},
            onRecordBenchmarkResult = {},
            onClearBenchmarkResults = {},
            onRefreshLiveState = {},
            onCheckForUpdates = {},
            onDownloadAndInstallUpdate = {},
            onDismissUpdateDialog = {},
            onShowMessage = {}
        )
    }
}
