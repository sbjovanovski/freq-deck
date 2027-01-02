package com.example.freqdeck.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.freqdeck.data.backend.MockSysfsBackend
import com.example.freqdeck.data.backend.MockTopologyType
import com.example.freqdeck.data.model.OverlaySettings
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.data.preset.RecommendedPresetGenerator
import com.example.freqdeck.data.update.GitHubUpdateChecker
import com.example.freqdeck.ui.BackendType
import com.example.freqdeck.ui.MainUiState
import com.example.freqdeck.ui.components.BatteryThermalProtectionCard
import com.example.freqdeck.ui.theme.FreqDeckTheme
import com.example.freqdeck.util.InstalledAppInfo
import com.example.freqdeck.util.OverlayPermissionHelper
import com.example.freqdeck.util.OverlayPermissionStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: MainUiState,
    onBack: () -> Unit,
    onRefreshPermissions: () -> Unit,
    onSetPerAppAutoSwitchEnabled: (Boolean) -> Unit,
    onSetAppProfileRule: (String, String?) -> Unit,
    onSetPerAppDefaultProfileId: (String?) -> Unit,
    onSetBatteryThermalGuardEnabled: (Boolean) -> Unit = {},
    onSetMaxBatteryTempC: (Float) -> Unit = {},
    onSetBypassChargingEnabled: (Boolean) -> Unit = {},
    onSetOverrideOemThermalCap: (Boolean) -> Unit = {},
    onLoadInstalledApps: () -> Unit,
    onSetApplyOnBootEnabled: (Boolean) -> Unit,
    onSetBootProfileId: (String?) -> Unit,
    onSetAutoStartOverlayOnBoot: (Boolean) -> Unit,
    onExportProfiles: (Uri, Boolean) -> Unit = { _, _ -> },
    onImportProfiles: (Uri) -> Unit = {},
    onCheckForUpdates: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var showPerAppDialog by remember { mutableStateOf(false) }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) onExportProfiles(uri, false)
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) onExportProfiles(uri, true)
    }

    val importConfigLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportProfiles(uri)
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        onRefreshPermissions()
        onShowMessage(
            if (granted) "Notification permission granted"
            else "Notification permission denied"
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                onRefreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        if (state.installedApps.isEmpty() && state.overlaySettings.perAppProfileRules.isNotEmpty()) {
            onLoadInstalledApps()
        }
    }

    val overlaySettings = state.overlaySettings
    val permissions = state.permissionStatus
    val appLabelByPackage = remember(state.installedApps) {
        state.installedApps.associate { it.packageName to it.label }
    }
    val profileById = remember(state.profiles) {
        state.profiles.associateBy { it.id }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Settings", fontWeight = FontWeight.Bold)
                        Text(
                            text = "Permissions, Per-App Profiles, Boot & Updates",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Required Permissions Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        SettingsSectionHeader(
                            icon = Icons.Rounded.Layers,
                            title = "Required Permissions",
                            subtitle = "Enable overlay, usage access, and notifications for full functionality"
                        )
                        Spacer(modifier = Modifier.height(14.dp))

                        SettingsPermissionRow(
                            icon = Icons.Rounded.Layers,
                            title = "Display Over Other Apps",
                            description = "Required for the floating profile bubble and Performance HUD.",
                            granted = permissions.canDrawOverlays,
                            requiredBadge = "Required",
                            onGrantClick = {
                                context.startActivity(
                                    OverlayPermissionHelper.createOverlayPermissionIntent(context)
                                )
                            }
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                        Spacer(modifier = Modifier.height(10.dp))

                        SettingsPermissionRow(
                            icon = Icons.Rounded.QueryStats,
                            title = "Usage Access",
                            description = "Detects foreground games/apps for Per-App Auto-Profiles and overlay filtering.",
                            granted = permissions.hasUsageStats,
                            requiredBadge = "Per-App",
                            onGrantClick = {
                                context.startActivity(
                                    OverlayPermissionHelper.createUsageStatsPermissionIntent(context)
                                )
                            }
                        )

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            Spacer(modifier = Modifier.height(10.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                            Spacer(modifier = Modifier.height(10.dp))

                            SettingsPermissionRow(
                                icon = Icons.Rounded.Notifications,
                                title = "Notifications",
                                description = "Shows active overlay status, boot profile confirmation, and quick stop controls.",
                                granted = permissions.hasNotificationPermission,
                                requiredBadge = "Recommended",
                                onGrantClick = {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            )
                        }
                    }
                }
            }

            // 1b. Battery Thermal Guard & Bypass Charging Card
            item {
                BatteryThermalProtectionCard(
                    settings = overlaySettings,
                    bypassStatus = state.bypassChargingStatus,
                    thermalStatus = state.thermalGuardStatus,
                    currentBatteryTempC = state.liveState?.batteryTempC,
                    activeCoolingThrottles = state.liveState?.activeCoolingThrottles.orEmpty(),
                    isOemThermalThrottling = state.liveState?.isOemThermalThrottling == true,
                    onSetBypassChargingEnabled = onSetBypassChargingEnabled,
                    onSetBatteryThermalGuardEnabled = onSetBatteryThermalGuardEnabled,
                    onSetMaxBatteryTempC = onSetMaxBatteryTempC,
                    onSetOverrideOemThermalCap = onSetOverrideOemThermalCap
                )
            }

            // 2. Per-App Profile Management Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        SettingsSectionHeader(
                            icon = Icons.Rounded.Apps,
                            title = "Per-App Profile Management",
                            subtitle = "Auto-apply a chosen profile when launching specific games/apps"
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Auto-switch profiles per app",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Preserves manual mid-game changes; restores default on app exit",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = overlaySettings.perAppAutoSwitchEnabled,
                                onCheckedChange = onSetPerAppAutoSwitchEnabled
                            )
                        }

                        if (overlaySettings.perAppAutoSwitchEnabled && !permissions.hasUsageStats) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Warning,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Grant Usage Access above so FreqDeck can detect foreground apps.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Profile on App Exit",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                FilterChip(
                                    selected = overlaySettings.perAppDefaultProfileId == null,
                                    onClick = { onSetPerAppDefaultProfileId(null) },
                                    label = { Text("Stock (Default)") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                )
                            }
                            items(state.profiles.filterNot { it.isStock }, key = { it.id }) { profile ->
                                FilterChip(
                                    selected = overlaySettings.perAppDefaultProfileId == profile.id,
                                    onClick = { onSetPerAppDefaultProfileId(profile.id) },
                                    label = { Text(profile.name) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        if (overlaySettings.perAppProfileRules.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                overlaySettings.perAppProfileRules.entries
                                    .sortedBy { appLabelByPackage[it.key] ?: it.key }
                                    .forEach { (pkg, profileId) ->
                                        val assignedProfile = profileById[profileId]
                                        val appTitle = appLabelByPackage[pkg] ?: pkg
                                        val defaultPrimary = MaterialTheme.colorScheme.primary
                                        val accent = remember(assignedProfile?.accentColorHex, defaultPrimary) {
                                            val hex = assignedProfile?.accentColorHex
                                            if (!hex.isNullOrBlank()) {
                                                runCatching { Color(hex.toColorInt()) }.getOrDefault(defaultPrimary)
                                            } else {
                                                defaultPrimary
                                            }
                                        }

                                        Surface(
                                            modifier = Modifier.fillMaxWidth(),
                                            color = MaterialTheme.colorScheme.surfaceVariant,
                                            shape = RoundedCornerShape(12.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = appTitle,
                                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    if (appTitle != pkg) {
                                                        Text(
                                                            text = pkg,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                                Surface(
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = accent.copy(alpha = 0.2f)
                                                ) {
                                                    Text(
                                                        text = assignedProfile?.name ?: "Unknown",
                                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                        color = accent,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                    )
                                                }
                                                IconButton(
                                                    onClick = { onSetAppProfileRule(pkg, null) },
                                                    modifier = Modifier.size(32.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Close,
                                                        contentDescription = "Remove rule",
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${overlaySettings.perAppProfileRules.size} app rule(s) configured",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = {
                                    onLoadInstalledApps()
                                    showPerAppDialog = true
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Apps,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Manage App Rules")
                            }
                        }
                    }
                }
            }

            // 3. Startup & Boot Automation Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        SettingsSectionHeader(
                            icon = Icons.Rounded.PowerSettingsNew,
                            title = "Startup & Boot Automation",
                            subtitle = "Automatically apply a profile and/or show the floating button on boot"
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Show floating switcher on boot",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Automatically displays the floating profile button after reboot",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = overlaySettings.autoStartOverlayOnBoot,
                                onCheckedChange = onSetAutoStartOverlayOnBoot
                            )
                        }

                        if (overlaySettings.autoStartOverlayOnBoot && !permissions.canDrawOverlays) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Requires 'Display Over Other Apps' permission to appear on boot.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Apply profile on device boot",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = overlaySettings.applyOnBootEnabled,
                                onCheckedChange = onSetApplyOnBootEnabled
                            )
                        }

                        if (overlaySettings.applyOnBootEnabled) {
                            if (state.backendType == BackendType.MOCK) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Note: Switch Backend Mode to Root (libsu) on the Dashboard for boot profile writes to apply to hardware.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "Select Boot Profile",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(8.dp))

                            val resolvedBootId = overlaySettings.bootProfileId
                                ?: state.profiles.find { it.isStock }?.id
                                ?: state.profiles.firstOrNull()?.id

                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                state.profiles.forEach { profile ->
                                    val isSelected = profile.id == resolvedBootId
                                    val defaultPrimary = MaterialTheme.colorScheme.primary
                                    val accent = remember(profile.accentColorHex, defaultPrimary) {
                                        runCatching { Color(profile.accentColorHex.toColorInt()) }
                                            .getOrDefault(defaultPrimary)
                                    }

                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .border(
                                                width = if (isSelected) 1.5.dp else 1.dp,
                                                color = if (isSelected) accent else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                                                shape = RoundedCornerShape(14.dp)
                                            )
                                            .clickable { onSetBootProfileId(profile.id) },
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.background.copy(alpha = 0.6f)
                                        },
                                        shape = RoundedCornerShape(14.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .clip(CircleShape)
                                                    .background(accent)
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = profile.name,
                                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    text = profile.description,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (isSelected) {
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Icon(
                                                    imageVector = Icons.Rounded.CheckCircle,
                                                    contentDescription = "Selected boot profile",
                                                    tint = accent,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3b. Cross-Device Profile Backup & Restore Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        SettingsSectionHeader(
                            icon = Icons.Rounded.FolderZip,
                            title = "Profile Backup & Restore",
                            subtitle = "Export/import profiles (.json or .zip) — auto-adapts clocks on new devices"
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { exportJsonLauncher.launch("freqdeck-profiles.json") },
                                enabled = state.profiles.isNotEmpty(),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Upload,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("JSON", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { exportZipLauncher.launch("freqdeck-profiles.zip") },
                                enabled = state.profiles.isNotEmpty(),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FolderZip,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("ZIP", maxLines = 1)
                            }
                            Button(
                                onClick = {
                                    importConfigLauncher.launch(
                                        arrayOf("application/json", "application/zip", "application/octet-stream", "*/*")
                                    )
                                },
                                modifier = Modifier.weight(1.2f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Import", maxLines = 1)
                            }
                        }
                    }
                }
            }

            // 4. App Updates (GitHub Tag) Card
            item {
                val updateState = state.updateState
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        SettingsSectionHeader(
                            icon = Icons.Rounded.SystemUpdate,
                            title = "App Updates (GitHub)",
                            subtitle = "Installed tag ${updateState.currentGitTag} • ${GitHubUpdateChecker.REPO_SLUG}"
                        )
                        if (!updateState.statusMessage.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = updateState.statusMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = onCheckForUpdates,
                                enabled = !updateState.isChecking && !updateState.isDownloading,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            ) {
                                Text(
                                    text = if (updateState.isChecking) "Checking..." else "Check for Updates",
                                    maxLines = 1
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    val intent = Intent(
                                        Intent.ACTION_VIEW,
                                        GitHubUpdateChecker.RELEASES_PAGE_URL.toUri()
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    context.startActivity(intent)
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Releases Page", maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPerAppDialog) {
        PerAppRulesDialog(
            apps = state.installedApps,
            profiles = state.profiles,
            rules = overlaySettings.perAppProfileRules,
            isLoading = state.isLoadingApps,
            onAssignRule = onSetAppProfileRule,
            onDismiss = { showPerAppDialog = false }
        )
    }
}

@Composable
private fun SettingsSectionHeader(
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SettingsPermissionRow(
    icon: ImageVector,
    title: String,
    description: String,
    granted: Boolean,
    requiredBadge: String,
    onGrantClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (granted) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (granted) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        }
                    ) {
                        Text(
                            text = if (granted) "Granted" else requiredBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (granted) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        if (granted) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = "Granted",
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(22.dp)
            )
        } else {
            OutlinedButton(
                onClick = onGrantClick,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text("Grant", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun PerAppRulesDialog(
    apps: List<InstalledAppInfo>,
    profiles: List<Profile>,
    rules: Map<String, String>,
    isLoading: Boolean,
    onAssignRule: (String, String?) -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var expandedPkg by remember { mutableStateOf<String?>(null) }

    val profileById = remember(profiles) { profiles.associateBy { it.id } }
    val filteredApps = remember(apps, searchQuery, rules) {
        val base = if (searchQuery.isBlank()) {
            apps
        } else {
            val q = searchQuery.trim().lowercase()
            apps.filter {
                it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
        // Show already-mapped apps first for quick editing
        base.sortedWith(compareByDescending<InstalledAppInfo> { it.packageName in rules }.thenBy { it.label.lowercase() })
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Per-App Profile Rules") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search games or apps...") },
                    leadingIcon = {
                        Icon(imageVector = Icons.Rounded.Search, contentDescription = null)
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))

                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                } else if (filteredApps.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No matching apps found",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filteredApps, key = { it.packageName }) { app ->
                            val assignedId = rules[app.packageName]
                            val assignedProfile = assignedId?.let { profileById[it] }
                            val isExpanded = expandedPkg == app.packageName

                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        expandedPkg = if (isExpanded) null else app.packageName
                                    },
                                color = if (assignedProfile != null) {
                                    MaterialTheme.colorScheme.surfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.background.copy(alpha = 0.5f)
                                },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = app.label,
                                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = app.packageName,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (assignedProfile != null) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surfaceVariant
                                            }
                                        ) {
                                            Text(
                                                text = assignedProfile?.name ?: "None",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (assignedProfile != null) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }

                                    if (isExpanded) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            item {
                                                FilterChip(
                                                    selected = assignedId == null,
                                                    onClick = {
                                                        onAssignRule(app.packageName, null)
                                                        expandedPkg = null
                                                    },
                                                    label = { Text("None") }
                                                )
                                            }
                                            items(profiles, key = { it.id }) { profile ->
                                                FilterChip(
                                                    selected = assignedId == profile.id,
                                                    onClick = {
                                                        onAssignRule(app.packageName, profile.id)
                                                        expandedPkg = null
                                                    },
                                                    label = { Text(profile.name) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}

@Preview(name = "Settings Screen Preview", showBackground = true)
@Composable
fun SettingsScreenPreview() {
    FreqDeckTheme {
        val topology = MockSysfsBackend.getMockTopology(MockTopologyType.THREE_CLUSTER)
        val presets = RecommendedPresetGenerator.generatePresets(topology)
        SettingsScreen(
            state = MainUiState(
                profiles = presets,
                activeProfile = presets[2],
                overlaySettings = OverlaySettings(
                    perAppAutoSwitchEnabled = true,
                    perAppProfileRules = mapOf("com.miHoYo.GenshinImpact" to "preset_performance"),
                    applyOnBootEnabled = true,
                    bootProfileId = "preset_stock",
                    autoStartOverlayOnBoot = true
                ),
                permissionStatus = OverlayPermissionStatus(
                    canDrawOverlays = true,
                    hasUsageStats = true,
                    hasNotificationPermission = true
                )
            ),
            onBack = {},
            onRefreshPermissions = {},
            onSetPerAppAutoSwitchEnabled = {},
            onSetAppProfileRule = { _, _ -> },
            onSetPerAppDefaultProfileId = {},
            onLoadInstalledApps = {},
            onSetApplyOnBootEnabled = {},
            onSetBootProfileId = {},
            onSetAutoStartOverlayOnBoot = {},
            onCheckForUpdates = {},
            onShowMessage = {}
        )
    }
}
