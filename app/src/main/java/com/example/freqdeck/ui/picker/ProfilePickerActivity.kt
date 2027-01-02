package com.example.freqdeck.ui.picker

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.freqdeck.MainActivity
import com.example.freqdeck.data.FreqDeckController
import com.example.freqdeck.data.backend.MockSysfsBackend
import com.example.freqdeck.data.backend.MockTopologyType
import com.example.freqdeck.data.model.BypassChargingStatus
import com.example.freqdeck.data.model.HudLayoutMode
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.data.model.ThermalGuardStatus
import com.example.freqdeck.data.preset.RecommendedPresetGenerator
import com.example.freqdeck.service.FloatingOverlayService
import com.example.freqdeck.ui.BackendType
import com.example.freqdeck.ui.theme.FreqDeckTheme
import com.example.freqdeck.util.FreqFormatter
import com.example.freqdeck.util.OverlayPermissionHelper
import kotlinx.coroutines.launch

/**
 * Translucent, recents-excluded floating Compose dialog launched from
 * [com.example.freqdeck.service.ClockForgeTileService] or
 * [com.example.freqdeck.service.FloatingOverlayService] for 1-tap profile switching
 * and quick Performance HUD toggling.
 */
class ProfilePickerActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val controller = FreqDeckController.getInstance(applicationContext)

        setContent {
            FreqDeckTheme {
                val profiles by controller.profiles.collectAsStateWithLifecycle()
                val activeProfile by controller.activeProfile.collectAsStateWithLifecycle()
                val backendType by controller.backendType.collectAsStateWithLifecycle()
                val overlaySettings by controller.overlaySettings.collectAsStateWithLifecycle()
                val bypassStatus by controller.bypassChargingStatus.collectAsStateWithLifecycle()
                val thermalStatus by controller.thermalGuardStatus.collectAsStateWithLifecycle()
                val liveState by controller.liveState.collectAsStateWithLifecycle()
                val isHudRunning by FloatingOverlayService.isHudRunning.collectAsStateWithLifecycle()
                val isApplying by controller.isApplyingProfile.collectAsStateWithLifecycle()
                val isRefreshing by controller.isRefreshing.collectAsStateWithLifecycle()
                val scope = rememberCoroutineScope()

                LaunchedEffect(Unit) {
                    runCatching { controller.ensureInitialized() }
                }

                ProfilePickerOverlay(
                    profiles = profiles,
                    activeProfile = activeProfile,
                    backendType = backendType,
                    isHudEnabled = isHudRunning,
                    hudLayoutMode = overlaySettings.hudLayoutMode,
                    bypassStatus = bypassStatus,
                    thermalStatus = thermalStatus,
                    maxBatteryTempC = overlaySettings.maxBatteryTempC,
                    overrideOemThermalCap = overlaySettings.overrideOemThermalCap,
                    isOemThermalThrottling = liveState?.isOemThermalThrottling == true,
                    oemThrottleLabel = liveState?.activeCoolingThrottles
                        ?.firstOrNull { it.isOemUserspace && it.curState > 0 }
                        ?.let { "${it.type} ${it.curState}/${it.maxState}" },
                    isBusy = isApplying || isRefreshing,
                    onSelectProfile = { profile ->
                        scope.launch {
                            try {
                                val result = controller.applyProfile(profile)
                                val toastText = if (result.warnings.isNotEmpty() && result.success) {
                                    "${result.message}\n${result.warnings.first()}"
                                } else {
                                    result.message
                                }
                                Toast.makeText(
                                    applicationContext,
                                    toastText,
                                    if (result.success) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
                                ).show()
                                if (result.success || result.actualCpuMaxFreqsKhz.isNotEmpty()) {
                                    finish()
                                }
                            } catch (e: Exception) {
                                Toast.makeText(
                                    applicationContext,
                                    "Failed to apply ${profile.name}: ${e.localizedMessage}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    },
                    onToggleHud = { enabled ->
                        val ok = controller.toggleHudOverlay(enabled)
                        if (!ok) {
                            Toast.makeText(
                                applicationContext,
                                "Grant 'Display over other apps' permission first",
                                Toast.LENGTH_SHORT
                            ).show()
                            startActivity(OverlayPermissionHelper.createOverlayPermissionIntent(this@ProfilePickerActivity))
                        }
                    },
                    onToggleHudLayout = {
                        val next = if (overlaySettings.hudLayoutMode == HudLayoutMode.VERTICAL) {
                            HudLayoutMode.HORIZONTAL
                        } else {
                            HudLayoutMode.VERTICAL
                        }
                        controller.overlaySettingsRepository.setHudLayoutMode(next)
                    },
                    onToggleBypassCharging = { enabled ->
                        scope.launch {
                            val status = controller.setBypassCharging(enabled)
                            Toast.makeText(
                                applicationContext,
                                status.message ?: if (status.isEnabled) "Bypass charging ON" else "Bypass charging OFF",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    onToggleThermalGuard = { enabled ->
                        scope.launch {
                            controller.setBatteryThermalGuardEnabled(enabled)
                            val targetC = overlaySettings.maxBatteryTempC.toInt()
                            Toast.makeText(
                                applicationContext,
                                if (enabled) "Thermal Guard ON (≤${targetC}°C)" else "Thermal Guard OFF",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    onToggleOverrideOemThermal = { enabled ->
                        scope.launch {
                            val result = controller.setOverrideOemThermalCap(enabled)
                            Toast.makeText(
                                applicationContext,
                                if (enabled) {
                                    result?.message ?: "OEM Thermal Override ON"
                                } else {
                                    "OEM Thermal Override OFF"
                                },
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    onApplyStock = {
                        scope.launch {
                            try {
                                val result = controller.applyStockProfile()
                                if (result != null) {
                                    Toast.makeText(
                                        applicationContext,
                                        result.message,
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                finish()
                            } catch (e: Exception) {
                                Toast.makeText(
                                    applicationContext,
                                    "Failed to restore Stock: ${e.localizedMessage}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    },
                    onOpenFullApp = {
                        val mainIntent = Intent(this@ProfilePickerActivity, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        }
                        startActivity(mainIntent)
                        finish()
                    },
                    onDismiss = { finish() }
                )
            }
        }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    companion object {
        fun createLaunchIntent(context: Context): Intent {
            return Intent(context, ProfilePickerActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            }
        }
    }
}

@Composable
fun ProfilePickerOverlay(
    profiles: List<Profile>,
    activeProfile: Profile?,
    backendType: BackendType,
    isHudEnabled: Boolean,
    hudLayoutMode: HudLayoutMode,
    bypassStatus: BypassChargingStatus = BypassChargingStatus(),
    thermalStatus: ThermalGuardStatus = ThermalGuardStatus(),
    maxBatteryTempC: Float = 40f,
    overrideOemThermalCap: Boolean = false,
    isOemThermalThrottling: Boolean = false,
    oemThrottleLabel: String? = null,
    isBusy: Boolean,
    onSelectProfile: (Profile) -> Unit,
    onToggleHud: (Boolean) -> Unit,
    onToggleHudLayout: () -> Unit,
    onToggleBypassCharging: (Boolean) -> Unit = {},
    onToggleThermalGuard: (Boolean) -> Unit = {},
    onToggleOverrideOemThermal: (Boolean) -> Unit = {},
    onApplyStock: () -> Unit,
    onOpenFullApp: () -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.35f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .padding(horizontal = 20.dp, vertical = 32.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.8f),
                    shape = RoundedCornerShape(28.dp)
                ),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Memory,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Quick Profile Switch",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = if (backendType == BackendType.ROOT) "Root (libsu)" else "Mock Mode",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (backendType == BackendType.ROOT) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.secondary
                                    }
                                )
                                if (activeProfile != null) {
                                    Text(
                                        text = " • ${activeProfile.name}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                Spacer(modifier = Modifier.height(12.dp))

                if (isBusy && profiles.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                } else if (profiles.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No profiles saved yet. Open FreqDeck to generate presets.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 250.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 2.dp)
                    ) {
                        items(profiles, key = { it.id }) { profile ->
                            ProfilePickerRow(
                                profile = profile,
                                isActive = profile.id == activeProfile?.id,
                                enabled = !isBusy,
                                onClick = { onSelectProfile(profile) }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Quick Performance HUD Toggle Row
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MonitorHeart,
                                contentDescription = null,
                                tint = if (isHudEnabled) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "Performance HUD",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (isHudEnabled) {
                                    Text(
                                        text = if (hudLayoutMode == HudLayoutMode.HORIZONTAL) {
                                            "Horizontal Bar • Tap mode to switch"
                                        } else {
                                            "Vertical Box • Tap mode to switch"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.clickable(onClick = onToggleHudLayout)
                                    )
                                }
                            }
                        }

                        if (isHudEnabled) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier
                                    .padding(end = 8.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onToggleHudLayout)
                            ) {
                                Text(
                                    text = if (hudLayoutMode == HudLayoutMode.HORIZONTAL) "Bar" else "Box",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Switch(
                            checked = isHudEnabled,
                            onCheckedChange = onToggleHud
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Quick Bypass Charging & Battery Thermal Guard Card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.BatteryChargingFull,
                                    contentDescription = null,
                                    tint = if (bypassStatus.isEnabled) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = "Bypass Charging",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (bypassStatus.isEnabled) {
                                            "Active • Direct USB power"
                                        } else {
                                            "Pause battery charge while plugged in"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (bypassStatus.isEnabled) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                            Switch(
                                checked = bypassStatus.isEnabled,
                                onCheckedChange = onToggleBypassCharging
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Thermostat,
                                    contentDescription = null,
                                    tint = if (thermalStatus.isEnabled) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = "Max Battery Temp (${maxBatteryTempC.toInt()}°C)",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = when {
                                            thermalStatus.isActivelyThrottling -> {
                                                val fpsTxt = thermalStatus.activeFpsCap?.let { " • ${it}FPS" }.orEmpty()
                                                "${thermalStatus.stageLabel} ${thermalStatus.clockScalePercent}%$fpsTxt"
                                            }
                                            thermalStatus.isEnabled -> "Guarding ≤${maxBatteryTempC.toInt()}°C • Nominal"
                                            else -> "Auto-scale clocks & FPS to stay cool"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (thermalStatus.isEnabled) {
                                            MaterialTheme.colorScheme.tertiary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                            Switch(
                                checked = thermalStatus.isEnabled,
                                onCheckedChange = onToggleThermalGuard
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Bolt,
                                    contentDescription = null,
                                    tint = when {
                                        overrideOemThermalCap -> MaterialTheme.colorScheme.primary
                                        isOemThermalThrottling -> MaterialTheme.colorScheme.error
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = "Override OEM Thermal",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = when {
                                            overrideOemThermalCap -> "Active • OEM caps cleared (die safety kept)"
                                            isOemThermalThrottling -> {
                                                val lbl = oemThrottleLabel?.let { " ($it)" }.orEmpty()
                                                "OEM capping clocks$lbl"
                                            }
                                            else -> "Lift OEM cpu-cluster/gpu caps in games"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = when {
                                            overrideOemThermalCap -> MaterialTheme.colorScheme.primary
                                            isOemThermalThrottling -> MaterialTheme.colorScheme.error
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                            Switch(
                                checked = overrideOemThermalCap,
                                onCheckedChange = onToggleOverrideOemThermal
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                Spacer(modifier = Modifier.height(12.dp))

                // Footer actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onApplyStock,
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Restore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Stock", maxLines = 1)
                    }

                    OutlinedButton(
                        onClick = onOpenFullApp,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Open App", maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfilePickerRow(
    profile: Profile,
    isActive: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val defaultPrimary = MaterialTheme.colorScheme.primary
    val accentColor = remember(profile.accentColorHex, defaultPrimary) {
        runCatching { Color(profile.accentColorHex.toColorInt()) }
            .getOrDefault(defaultPrimary)
    }

    val cpuSummary = remember(profile.cpuMaxFreqsKhz) {
        if (profile.cpuMaxFreqsKhz.isEmpty()) {
            "CPU: Default"
        } else {
            profile.cpuMaxFreqsKhz.entries
                .sortedBy { it.key }
                .joinToString(" / ") { (_, freqKhz) -> FreqFormatter.formatKhz(freqKhz) }
        }
    }

    val gpuSummary = remember(profile.gpuMaxFreqHz) {
        profile.gpuMaxFreqHz?.let { " • GPU ${FreqFormatter.formatHz(it)}" }.orEmpty()
    }

    val fpsSummary = remember(profile.fpsLimit, profile.isStock) {
        if (profile.isStock || profile.fpsLimit == null) {
            " • Max FPS"
        } else {
            " • ${profile.fpsLimit} FPS"
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .border(
                width = if (isActive) 1.5.dp else 1.dp,
                color = if (isActive) accentColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                shape = RoundedCornerShape(16.dp)
            )
            .clickable(enabled = enabled, onClick = onClick),
        color = if (isActive) {
            MaterialTheme.colorScheme.surfaceVariant
        } else {
            MaterialTheme.colorScheme.background.copy(alpha = 0.72f)
        },
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(accentColor)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = profile.name,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = cpuSummary + gpuSummary + fpsSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isActive) {
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Active Profile",
                    tint = accentColor,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Preview(name = "Quick Profile Picker Overlay", widthDp = 412, heightDp = 915)
@Composable
fun ProfilePickerOverlayPreview() {
    FreqDeckTheme {
        val topology = MockSysfsBackend.getMockTopology(MockTopologyType.THREE_CLUSTER)
        val presets = RecommendedPresetGenerator.generatePresets(topology)
        ProfilePickerOverlay(
            profiles = presets,
            activeProfile = presets.getOrNull(2),
            backendType = BackendType.ROOT,
            isHudEnabled = true,
            hudLayoutMode = HudLayoutMode.HORIZONTAL,
            isBusy = false,
            onSelectProfile = {},
            onToggleHud = {},
            onToggleHudLayout = {},
            onApplyStock = {},
            onOpenFullApp = {},
            onDismiss = {}
        )
    }
}
