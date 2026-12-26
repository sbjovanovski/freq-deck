package com.example.freqdeck.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.freqdeck.data.backend.MockSysfsBackend
import com.example.freqdeck.data.backend.MockTopologyType
import com.example.freqdeck.data.backend.snapFrequency
import com.example.freqdeck.data.model.DeviceTopology
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.ui.theme.FreqDeckTheme
import com.example.freqdeck.util.FreqFormatter
import java.util.UUID

private val PresetColors = listOf(
    "#00E5FF", // Cyan
    "#00E676", // Green
    "#FFB300", // Amber
    "#FF9800", // Orange
    "#E91E63", // Pink
    "#9C27B0", // Purple
    "#00B0FF"  // Blue
)

@Composable
fun ProfileEditorDialog(
    profileToEdit: Profile? = null,
    topology: DeviceTopology,
    onDismiss: () -> Unit,
    onSave: (Profile) -> Unit
) {
    var name by remember { mutableStateOf(profileToEdit?.name ?: "Custom Profile") }
    var description by remember { mutableStateOf(profileToEdit?.description ?: "Custom user profile settings") }
    var accentColorHex by remember { mutableStateOf(profileToEdit?.accentColorHex ?: "#00E5FF") }
    var lockSysfsNodes by remember { mutableStateOf(profileToEdit?.lockSysfsNodes ?: false) }

    val initialCpuMaxMap = remember(profileToEdit, topology) {
        val map = mutableMapOf<Int, Long>()
        for (policy in topology.cpuPolicies) {
            val req = profileToEdit?.cpuMaxFreqsKhz?.get(policy.policyId) ?: policy.maxFreqKhz
            map[policy.policyId] = snapFrequency(req, policy.availableFreqsKhz)
        }
        map
    }
    var cpuMaxFreqs by remember { mutableStateOf(initialCpuMaxMap) }

    val initialGpuMax = remember(profileToEdit, topology) {
        val availableGpu = topology.gpuTopology.availableFreqsHz
        if (availableGpu.isNotEmpty()) {
            val req = profileToEdit?.gpuMaxFreqHz ?: availableGpu.first()
            snapFrequency(req, availableGpu)
        } else {
            null
        }
    }
    var gpuMaxFreqHz by remember { mutableStateOf(initialGpuMax) }
    var fpsLimit by remember { mutableStateOf(profileToEdit?.fpsLimit) }

    val fpsOptions = remember(topology.supportedRefreshRates) {
        val rates = if (topology.supportedRefreshRates.isNotEmpty()) {
            topology.supportedRefreshRates.distinct().sorted()
        } else {
            listOf(30, 60, 90, 120, 144, 165)
        }
        listOf<Int?>(null) + rates
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .padding(16.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = if (profileToEdit == null) "Create Profile" else "Edit Profile",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.height(16.dp))

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Profile Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline
                    )
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline
                    )
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "Accent Color",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    PresetColors.forEach { hex ->
                        val color = try {
                            Color(android.graphics.Color.parseColor(hex))
                        } catch (_: Exception) {
                            MaterialTheme.colorScheme.primary
                        }
                        val isSelected = accentColorHex.equals(hex, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(color)
                                .clickable { accentColorHex = hex }
                                .border(
                                    width = if (isSelected) 3.dp else 0.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "Selected",
                                    tint = Color.Black,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "Lock Sysfs Nodes (chmod 444)",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Prevent OEM thermal daemons from overwriting",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = lockSysfsNodes,
                            onCheckedChange = { lockSysfsNodes = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.primary,
                                checkedTrackColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                Text(
                    text = "CPU Cluster Max Frequencies",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))

                topology.cpuPolicies.forEach { policy ->
                    val availableFreqs = policy.availableFreqsKhz
                    if (availableFreqs.isNotEmpty()) {
                        val currentKhz = cpuMaxFreqs[policy.policyId] ?: policy.maxFreqKhz
                        val currentIndex = availableFreqs.indexOf(currentKhz).coerceAtLeast(0)

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val rankLabel = when (policy.rank) {
                                        0 -> "Efficiency Cluster"
                                        1 -> "Performance Cluster"
                                        2 -> "Prime Cluster"
                                        else -> "Policy ${policy.policyId}"
                                    }
                                    Text(
                                        text = "$rankLabel (${policy.cpus.joinToString(",") { "CPU$it" }})",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = FreqFormatter.formatKhz(currentKhz),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                Slider(
                                    value = currentIndex.toFloat(),
                                    onValueChange = { idx ->
                                        val targetIdx = idx.toInt().coerceIn(0, availableFreqs.size - 1)
                                        val newFreq = availableFreqs[targetIdx]
                                        cpuMaxFreqs = cpuMaxFreqs.toMutableMap().apply {
                                            put(policy.policyId, newFreq)
                                        }
                                    },
                                    valueRange = 0f..(availableFreqs.size - 1).toFloat(),
                                    steps = (availableFreqs.size - 2).coerceAtLeast(0),
                                    colors = SliderDefaults.colors(
                                        thumbColor = MaterialTheme.colorScheme.primary,
                                        activeTrackColor = MaterialTheme.colorScheme.primary
                                    )
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = FreqFormatter.formatKhz(availableFreqs.first()),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = FreqFormatter.formatKhz(availableFreqs.last()),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                val availableGpuFreqsAsc = remember(topology.gpuTopology.availableFreqsHz) {
                    topology.gpuTopology.availableFreqsHz.distinct().sorted()
                }
                if (availableGpuFreqsAsc.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "GPU Max Frequency",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    val currentGpuHz = gpuMaxFreqHz ?: availableGpuFreqsAsc.last()
                    val gpuIndex = availableGpuFreqsAsc.indexOf(currentGpuHz)
                        .takeIf { it >= 0 }
                        ?: (availableGpuFreqsAsc.size - 1)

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
                                        tint = MaterialTheme.colorScheme.secondary
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Adreno GPU Clock",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Text(
                                    text = FreqFormatter.formatHz(currentGpuHz),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Slider(
                                value = gpuIndex.toFloat(),
                                onValueChange = { idx ->
                                    val targetIdx = idx.toInt().coerceIn(0, availableGpuFreqsAsc.size - 1)
                                    gpuMaxFreqHz = availableGpuFreqsAsc[targetIdx]
                                },
                                valueRange = 0f..(availableGpuFreqsAsc.size - 1).toFloat(),
                                steps = (availableGpuFreqsAsc.size - 2).coerceAtLeast(0),
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.secondary,
                                    activeTrackColor = MaterialTheme.colorScheme.secondary
                                )
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = FreqFormatter.formatHz(availableGpuFreqsAsc.first()),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = FreqFormatter.formatHz(availableGpuFreqsAsc.last()),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Display FPS / Refresh Rate Limit",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        val maxHz = topology.supportedRefreshRates.maxOrNull()
                        Text(
                            text = if (fpsLimit == null) {
                                if (maxHz != null) "Max supported by device ($maxHz Hz)" else "Max supported by device"
                            } else {
                                "Cap FPS & display refresh rate to $fpsLimit FPS"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(fpsOptions) { option ->
                                val selected = fpsLimit == option
                                val labelText = if (option == null) {
                                    if (maxHz != null) "Max (${maxHz}Hz)" else "Max"
                                } else {
                                    "$option FPS"
                                }
                                FilterChip(
                                    selected = selected,
                                    onClick = { fpsLimit = option },
                                    label = { Text(labelText) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.tertiary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onTertiary
                                    )
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Button(
                        onClick = {
                            val newProfile = Profile(
                                id = profileToEdit?.id ?: UUID.randomUUID().toString(),
                                name = name.ifBlank { "Custom Profile" },
                                description = description,
                                accentColorHex = accentColorHex,
                                iconTag = profileToEdit?.iconTag ?: "tune",
                                cpuMaxFreqsKhz = cpuMaxFreqs,
                                cpuMinFreqsKhz = profileToEdit?.cpuMinFreqsKhz ?: emptyMap(),
                                gpuMaxFreqHz = gpuMaxFreqHz,
                                fpsLimit = if (profileToEdit?.isStock == true) null else fpsLimit,
                                lockSysfsNodes = lockSysfsNodes,
                                isStock = profileToEdit?.isStock ?: false
                            )
                            onSave(newProfile)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Text("Save Profile", color = MaterialTheme.colorScheme.onPrimary)
                    }
                }
            }
        }
    }
}

@Preview(name = "Profile Editor Preview", showBackground = true)
@Composable
fun ProfileEditorDialogPreview() {
    FreqDeckTheme {
        val mockTopology = MockSysfsBackend.getMockTopology(MockTopologyType.THREE_CLUSTER)
        ProfileEditorDialog(
            profileToEdit = null,
            topology = mockTopology,
            onDismiss = {},
            onSave = {}
        )
    }
}
