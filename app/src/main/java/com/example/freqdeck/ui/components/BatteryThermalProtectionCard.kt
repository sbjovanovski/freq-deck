package com.example.freqdeck.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.freqdeck.data.model.ActiveCoolingThrottle
import com.example.freqdeck.data.model.BypassChargingStatus
import com.example.freqdeck.data.model.OverlaySettings
import com.example.freqdeck.data.model.ThermalGuardStatus
import com.example.freqdeck.util.ThermalGuardGovernor
import java.util.Locale
import kotlin.math.roundToInt

private val QUICK_TEMP_PRESETS = listOf(36, 38, 40, 42)

@Composable
fun BatteryThermalProtectionCard(
    settings: OverlaySettings,
    bypassStatus: BypassChargingStatus,
    thermalStatus: ThermalGuardStatus,
    currentBatteryTempC: Float?,
    activeCoolingThrottles: List<ActiveCoolingThrottle> = emptyList(),
    isOemThermalThrottling: Boolean = false,
    onSetBypassChargingEnabled: (Boolean) -> Unit,
    onSetBatteryThermalGuardEnabled: (Boolean) -> Unit,
    onSetMaxBatteryTempC: (Float) -> Unit,
    onSetOverrideOemThermalCap: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val targetTemp = settings.maxBatteryTempC.roundToInt().toFloat()
    val earlyBrakeTemp = targetTemp - ThermalGuardGovernor.EARLY_BRAKE_MARGIN_C
    val recoveryTemp = targetTemp - ThermalGuardGovernor.RECOVERY_HYSTERESIS_C

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Thermostat,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Battery & Thermal Protection",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val liveTempLabel = currentBatteryTempC?.let {
                            String.format(Locale.US, "Battery %.1f°C", it)
                        } ?: "Battery sensor standby"
                        Text(
                            text = "$liveTempLabel • Stepped Governor & Bypass",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 1. Bypass Charging Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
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
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Bypass Charging",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (bypassStatus.isEnabled) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = "ACTIVE",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = bypassStatus.backendLabel?.let { label ->
                                "Pause cell charging while plugged in ($label)"
                            } ?: "Run directly from USB power to cut battery heat (root)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = bypassStatus.isEnabled,
                    onCheckedChange = onSetBypassChargingEnabled
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            Spacer(modifier = Modifier.height(12.dp))

            // 2. Max Battery Temp Guard Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Max Battery Temp Guard",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (settings.batteryThermalGuardEnabled) {
                            Spacer(modifier = Modifier.width(8.dp))
                            val activeBadgeColor = if (thermalStatus.isActivelyThrottling) {
                                MaterialTheme.colorScheme.tertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            }
                            val activeTextColor = if (thermalStatus.isActivelyThrottling) {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            }
                            val badgeText = if (thermalStatus.isActivelyThrottling) {
                                val fpsPart = thermalStatus.activeFpsCap?.let { " • ${it}FPS" }.orEmpty()
                                "${thermalStatus.stageLabel} ${thermalStatus.clockScalePercent}%$fpsPart"
                            } else {
                                "≤${targetTemp.toInt()}°C OK"
                            }
                            Surface(
                                color = activeBadgeColor,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = badgeText,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = activeTextColor,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = "Auto-adjusts clocks & FPS underneath your active profile to stay below ${targetTemp.toInt()}°C",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = settings.batteryThermalGuardEnabled,
                    onCheckedChange = onSetBatteryThermalGuardEnabled
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 3. Configurable Target Temperature Slider & Quick Presets
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Max Battery Temp Target",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${targetTemp.toInt()}°C",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.tertiary
                )
            }

            Slider(
                value = targetTemp,
                onValueChange = { onSetMaxBatteryTempC(it.roundToInt().toFloat()) },
                valueRange = OverlaySettings.MIN_MAX_BATTERY_TEMP_C..OverlaySettings.MAX_MAX_BATTERY_TEMP_C,
                steps = (OverlaySettings.MAX_MAX_BATTERY_TEMP_C - OverlaySettings.MIN_MAX_BATTERY_TEMP_C).toInt() - 1,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.tertiary,
                    activeTrackColor = MaterialTheme.colorScheme.tertiary
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QUICK_TEMP_PRESETS.forEach { presetC ->
                    val selected = targetTemp.toInt() == presetC
                    FilterChip(
                        selected = selected,
                        onClick = { onSetMaxBatteryTempC(presetC.toFloat()) },
                        label = { Text("${presetC}°C") },
                        modifier = Modifier.weight(1f),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = String.format(
                    Locale.US,
                    "Early gentle braking at %.1f°C • Auto-recovers FPS ≤%.1f°C & full clocks ≤%.1f°C",
                    earlyBrakeTemp,
                    targetTemp - ThermalGuardGovernor.PARTIAL_RECOVERY_MARGIN_C,
                    recoveryTemp
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            Spacer(modifier = Modifier.height(12.dp))

            // 4. Override OEM Thermal Cap Toggle
            val oemThrottleSummary = activeCoolingThrottles
                .filter { it.isOemUserspace && it.curState > 0 }
                .joinToString(", ") { "${it.type} ${it.curState}/${it.maxState}" }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = when {
                            settings.overrideOemThermalCap -> MaterialTheme.colorScheme.primary
                            isOemThermalThrottling -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Override OEM Thermal Cap",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (settings.overrideOemThermalCap) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = "ACTIVE",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            } else if (isOemThermalThrottling) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = "CAPPING",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = when {
                                settings.overrideOemThermalCap ->
                                    "Clears OEM cpu-cluster/gpu caps • Kernel die safety stays active"
                                oemThrottleSummary.isNotEmpty() ->
                                    "OEM daemon clamping clocks ($oemThrottleSummary) — enable to lift ceiling"
                                isOemThermalThrottling ->
                                    "OEM GPU thermal_pwrlevel capping clocks — enable to lift ceiling"
                                else ->
                                    "Prevents OEM daemon from clamping clocks below your profile (keeps kernel die safety)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (!settings.overrideOemThermalCap && isOemThermalThrottling) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = settings.overrideOemThermalCap,
                    onCheckedChange = onSetOverrideOemThermalCap
                )
            }
        }
    }
}
