package com.example.freqdeck.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BubbleChart
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

import com.example.freqdeck.data.backend.MockSysfsBackend
import com.example.freqdeck.data.backend.MockTopologyType
import com.example.freqdeck.data.model.BypassChargingStatus
import com.example.freqdeck.data.model.LiveHardwareState
import com.example.freqdeck.data.model.OverlaySettings
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.ui.BackendType
import com.example.freqdeck.ui.MainUiState
import com.example.freqdeck.ui.components.BatteryThermalProtectionCard
import com.example.freqdeck.ui.theme.FreqDeckTheme
import com.example.freqdeck.util.FreqFormatter
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    state: MainUiState,
    logCount: Int,
    onSelectBackend: (BackendType) -> Unit,
    onSelectMockTopology: (MockTopologyType) -> Unit,
    onApplyStock: () -> Unit,
    onOpenProfileManager: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenBenchmark: () -> Unit,
    onOpenLogSheet: () -> Unit,
    onRefreshTopology: () -> Unit,
    onSetBatteryThermalGuardEnabled: (Boolean) -> Unit = {},
    onSetMaxBatteryTempC: (Float) -> Unit = {},
    onSetBypassChargingEnabled: (Boolean) -> Unit = {},
    onSetOverrideOemThermalCap: (Boolean) -> Unit = {}
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "FreqDeck",
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = state.deviceTopology?.socModel ?: "Hardware Discovery",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onOpenOverlaySettings) {
                        Box {
                            Icon(
                                imageVector = Icons.Rounded.BubbleChart,
                                contentDescription = "Overlay & Quick Settings",
                                tint = if (state.isOverlayRunning || state.isHudRunning) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.primary
                                }
                            )
                            if (state.isOverlayRunning || state.isHudRunning) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.secondary)
                                        .align(Alignment.TopEnd)
                                )
                            }
                        }
                    }
                    IconButton(onClick = onOpenLogSheet) {
                        Box {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Notes,
                                contentDescription = "Logs",
                                tint = MaterialTheme.colorScheme.primary
                            )
                            if (logCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.secondary)
                                        .align(Alignment.TopEnd)
                                )
                            }
                        }
                    }
                    IconButton(onClick = onRefreshTopology) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Settings",
                            tint = MaterialTheme.colorScheme.onSurface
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
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Backend selection & Mock Topology Control Row
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.DeveloperBoard,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Backend Mode",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Row {
                                FilterChip(
                                    selected = state.backendType == BackendType.ROOT,
                                    onClick = { onSelectBackend(BackendType.ROOT) },
                                    label = { Text("Root (libsu)") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                    )
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                FilterChip(
                                    selected = state.backendType == BackendType.MOCK,
                                    onClick = { onSelectBackend(BackendType.MOCK) },
                                    label = { Text("Mock") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.secondary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onSecondary
                                    )
                                )
                            }
                        }

                        if (state.backendType == BackendType.ROOT) {
                            Spacer(modifier = Modifier.height(8.dp))
                            val granted = state.isRootGranted
                            if (granted == false) {
                                Surface(
                                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Warning,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "Root not granted. Enable FreqDeck in KernelSU / Magisk Manager, then tap Retry.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        OutlinedButton(
                                            onClick = onRefreshTopology,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) {
                                            Text("Retry", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            } else if (granted == true) {
                                Text(
                                    text = "Root shell active (uid=0)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }

                        if (state.backendType == BackendType.MOCK) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Mock Topology:",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row {
                                    FilterChip(
                                        selected = state.mockTopologyType == MockTopologyType.THREE_CLUSTER,
                                        onClick = { onSelectMockTopology(MockTopologyType.THREE_CLUSTER) },
                                        label = { Text("3-Cluster (SD8Gen2)") }
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    FilterChip(
                                        selected = state.mockTopologyType == MockTopologyType.TWO_CLUSTER,
                                        onClick = { onSelectMockTopology(MockTopologyType.TWO_CLUSTER) },
                                        label = { Text("2-Cluster (SD870)") }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Active Profile Banner Card
            item {
                val active = state.activeProfile
                val defaultPrimary = MaterialTheme.colorScheme.primary
                val accentColor = remember(active?.accentColorHex, defaultPrimary) {
                    val hex = active?.accentColorHex
                    if (!hex.isNullOrBlank()) {
                        try {
                            Color(android.graphics.Color.parseColor(hex))
                        } catch (_: Exception) {
                            defaultPrimary
                        }
                    } else {
                        defaultPrimary
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(20.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(accentColor)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = active?.name ?: "No Profile Active",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (state.liveState?.isOemThermalThrottling == true &&
                                    !state.overlaySettings.overrideOemThermalCap
                                ) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = "OEM THROTTLED",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                                if (active?.isStock == true) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = "STOCK",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                } else if (active?.lockSysfsNodes == true) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Lock,
                                                contentDescription = null,
                                                modifier = Modifier.size(12.dp),
                                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "LOCKED",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = active?.description ?: "Select or create a profile to manage clock frequencies.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = onApplyStock,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                                enabled = !state.isApplyingProfile
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Restore,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "1-Tap Stock",
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }

                            OutlinedButton(
                                onClick = onOpenProfileManager,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Profiles")
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onOpenOverlaySettings,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.BubbleChart,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = if (state.isOverlayRunning || state.isHudRunning) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    }
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (state.isOverlayRunning || state.isHudRunning) {
                                        "Overlay / HUD"
                                    } else {
                                        "Overlay & HUD"
                                    },
                                    maxLines = 1
                                )
                            }

                            OutlinedButton(
                                onClick = onOpenBenchmark,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Bolt,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.tertiary
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Benchmark", maxLines = 1)
                            }
                        }
                    }
                }
            }

            // Battery Thermal Guard & Bypass Charging Card
            item {
                BatteryThermalProtectionCard(
                    settings = state.overlaySettings,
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

            // Section Header: Live Gauges
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Live Hardware Monitors",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (state.isRefreshing || state.isApplyingProfile) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.AutoMode,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Polling 2s",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
            }

            // Live CPU Cluster Cards
            val topology = state.deviceTopology
            val liveState = state.liveState

            // System Power, Thermal, Battery, FPS & RAM Summary Strip
            if (liveState != null) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(
                                        text = if (liveState.isCharging) "Charging In" else "Power Draw",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = liveState.powerWatts?.let {
                                            if (liveState.isCharging) {
                                                String.format(Locale.US, "+%.1f W", it)
                                            } else {
                                                String.format(Locale.US, "%.1f W", it)
                                            }
                                        } ?: "-- W",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = if (liveState.isCharging) {
                                            MaterialTheme.colorScheme.secondary
                                        } else {
                                            MaterialTheme.colorScheme.tertiary
                                        }
                                    )
                                }
                                Column {
                                    Text(
                                        text = "Battery",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    val pct = liveState.batteryPercent?.let { "$it%" } ?: "--%"
                                    val bTemp = liveState.batteryTempC?.let { String.format(Locale.US, " %.0f°C", it) }.orEmpty()
                                    Text(
                                        text = "$pct$bTemp",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Column {
                                    Text(
                                        text = "FPS / Frame",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    val fpsText = when {
                                        liveState.currentFps != null && liveState.currentFps > 0.5f -> {
                                            val ms = 1000f / liveState.currentFps
                                            String.format(Locale.US, "%d (%.1fms)", liveState.currentFps.roundToInt(), ms)
                                        }
                                        liveState.currentFps != null -> "0 (--ms)"
                                        else -> "--"
                                    }
                                    Text(
                                        text = fpsText,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = "RAM",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    val ramText = if (liveState.ramUsedMb != null && liveState.ramTotalMb != null && liveState.ramTotalMb > 0L) {
                                        val usedG = liveState.ramUsedMb / 1024.0
                                        val totalG = liveState.ramTotalMb / 1024.0
                                        String.format(Locale.US, "%.1f/%.0fG", usedG, totalG)
                                    } else {
                                        "--"
                                    }
                                    Text(
                                        text = ramText,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(
                                        text = "CPU Temp",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = liveState.cpuTempC?.let { String.format(Locale.US, "%.1f°C", it) } ?: "--°C",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Column {
                                    Text(
                                        text = "GPU Temp",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = liveState.gpuTempC?.let { String.format(Locale.US, "%.1f°C", it) } ?: "--°C",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                                Column {
                                    Text(
                                        text = "SoC Temp",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = liveState.socTempC?.let { String.format(Locale.US, "%.1f°C", it) } ?: "--°C",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = "CPU / GPU",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    val cpuPct = liveState.cpuUsagePercent?.let { "$it%" } ?: "--"
                                    val gpuPct = liveState.gpuBusyPercent?.let { "$it%" } ?: "--"
                                    Text(
                                        text = "$cpuPct / $gpuPct",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (topology != null) {
                items(topology.cpuPolicies.size) { index ->
                    val policy = topology.cpuPolicies[index]
                    val curKhz = liveState?.cpuCurFreqsKhz?.get(policy.policyId) ?: policy.maxFreqKhz
                    val maxKhz = liveState?.cpuMaxFreqsKhz?.get(policy.policyId) ?: policy.maxFreqKhz
                    val policyMax = policy.maxFreqKhz
                    val policyMin = policy.minFreqKhz

                    val progressRatio = if (policyMax > policyMin) {
                        ((curKhz - policyMin).toFloat() / (policyMax - policyMin).toFloat()).coerceIn(0f, 1f)
                    } else {
                        1f
                    }

                    val animatedProgress by animateFloatAsState(
                        targetValue = progressRatio,
                        animationSpec = tween(durationMillis = 500),
                        label = "CpuGaugeProgress"
                    )

                    val rankName = when (policy.rank) {
                        0 -> "Efficiency Cluster"
                        1 -> "Performance Cluster"
                        2 -> "Prime Cluster"
                        else -> "Policy ${policy.policyId}"
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "$rankName (policy${policy.policyId})",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "CPUs ${policy.cpus.joinToString(", ")}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = FreqFormatter.formatKhz(curKhz),
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Max Limit: ${FreqFormatter.formatKhz(maxKhz)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            LinearProgressIndicator(
                                progress = { animatedProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(10.dp)
                                    .clip(RoundedCornerShape(5.dp)),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surface
                            )

                            Spacer(modifier = Modifier.height(6.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Min: ${FreqFormatter.formatKhz(policyMin)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "Max: ${FreqFormatter.formatKhz(policyMax)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Live GPU Stats Card
                item {
                    val gpuTopology = topology.gpuTopology
                    val gpuHwMaxHz = gpuTopology.availableFreqsHz.maxOrNull() ?: 0L
                    val gpuHwMinHz = gpuTopology.availableFreqsHz.minOrNull() ?: 0L
                    val gpuCurHz = liveState?.gpuCurFreqHz ?: gpuHwMinHz
                    val gpuAppliedMaxHz = liveState?.gpuMaxFreqHz ?: gpuHwMaxHz
                    val profileGpuTargetHz = state.activeProfile?.gpuMaxFreqHz
                    val gpuThermalPwr = liveState?.gpuThermalPwrlevel

                    val gpuCapProgress = if (gpuHwMaxHz > gpuHwMinHz && gpuAppliedMaxHz > 0L) {
                        ((gpuAppliedMaxHz - gpuHwMinHz).toFloat() / (gpuHwMaxHz - gpuHwMinHz).toFloat())
                            .coerceIn(0f, 1f)
                    } else if (gpuHwMaxHz > 0L) {
                        1f
                    } else {
                        0f
                    }

                    val animatedGpuProgress by animateFloatAsState(
                        targetValue = gpuCapProgress,
                        animationSpec = tween(durationMillis = 500),
                        label = "GpuCapGaugeProgress"
                    )

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Rounded.Speed,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column {
                                        Text(
                                            text = "Adreno GPU Stats",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "Live Clock & Applied Ceiling",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = FreqFormatter.formatHz(gpuCurHz),
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                    Text(
                                        text = if (gpuAppliedMaxHz > 0L) {
                                            "Max Limit: ${FreqFormatter.formatHz(gpuAppliedMaxHz)}"
                                        } else {
                                            "Max Limit: N/A"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            LinearProgressIndicator(
                                progress = { animatedGpuProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(10.dp)
                                    .clip(RoundedCornerShape(5.dp)),
                                color = MaterialTheme.colorScheme.secondary,
                                trackColor = MaterialTheme.colorScheme.surface
                            )

                            Spacer(modifier = Modifier.height(6.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (gpuHwMinHz > 0L) "Min: ${FreqFormatter.formatHz(gpuHwMinHz)}" else "Min: N/A",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = if (gpuHwMaxHz > 0L) "Hardware Max: ${FreqFormatter.formatHz(gpuHwMaxHz)}" else "Hardware Max: N/A",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(
                                        text = "Profile Cap",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = profileGpuTargetHz?.let { FreqFormatter.formatHz(it) } ?: "Default",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Column {
                                    Text(
                                        text = "Thermal Pwrlevel",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = gpuThermalPwr?.toString() ?: "N/A",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Column {
                                    Text(
                                        text = "Available Clocks",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "${gpuTopology.availableFreqsHz.size} steps",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface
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

@Preview(name = "Dashboard Dark Preview", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
fun DashboardScreenPreview() {
    FreqDeckTheme {
        val mockTopology = MockSysfsBackend.getMockTopology(MockTopologyType.THREE_CLUSTER)
        val mockState = MainUiState(
            backendType = BackendType.ROOT,
            isRootGranted = true,
            mockTopologyType = MockTopologyType.THREE_CLUSTER,
            deviceTopology = mockTopology,
            liveState = LiveHardwareState(
                cpuCurFreqsKhz = mapOf(0 to 1200000L, 4 to 1800000L, 7 to 2400000L),
                cpuMaxFreqsKhz = mapOf(0 to 1800000L, 4 to 2500000L, 7 to 2800000L),
                gpuCurFreqHz = 540000000L,
                gpuMaxFreqHz = 600000000L,
                gpuMaxPwrlevel = 1,
                gpuThermalPwrlevel = 0,
                batteryTempC = 36.4f,
                powerWatts = 4.2f,
                batteryPercent = 82
            ),
            activeProfile = Profile(
                id = "balanced",
                name = "Balanced",
                description = "Optimal balance between performance and battery (~65% cap, 90 FPS)",
                accentColorHex = "#00BCD4",
                iconTag = "balance",
                cpuMaxFreqsKhz = mapOf(0 to 1800000L, 4 to 2500000L, 7 to 2800000L),
                gpuMaxFreqHz = 600000000L,
                fpsLimit = 90,
                lockSysfsNodes = true,
                isStock = false
            ),
            overlaySettings = OverlaySettings(
                batteryThermalGuardEnabled = true,
                maxBatteryTempC = 40.0f,
                bypassChargingEnabled = true
            ),
            bypassChargingStatus = BypassChargingStatus(
                isSupported = true,
                isEnabled = true,
                backendLabel = "qcom-battery/restrict_chg",
                message = "Bypass charging ON via qcom-battery/restrict_chg"
            )
        )
        DashboardScreen(
            state = mockState,
            logCount = 3,
            onSelectBackend = {},
            onSelectMockTopology = {},
            onApplyStock = {},
            onOpenProfileManager = {},
            onOpenOverlaySettings = {},
            onOpenSettings = {},
            onOpenBenchmark = {},
            onOpenLogSheet = {},
            onRefreshTopology = {}
        )
    }
}
