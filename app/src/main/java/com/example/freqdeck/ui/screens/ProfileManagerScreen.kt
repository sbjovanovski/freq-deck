package com.example.freqdeck.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.freqdeck.data.backend.MockSysfsBackend
import com.example.freqdeck.data.backend.MockTopologyType
import com.example.freqdeck.data.model.DeviceTopology
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.ui.theme.FreqDeckTheme
import com.example.freqdeck.util.FreqFormatter
import com.example.freqdeck.util.ShellCommandFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileManagerScreen(
    profiles: List<Profile>,
    activeProfile: Profile?,
    topology: DeviceTopology?,
    onBack: () -> Unit,
    onApplyProfile: (Profile) -> Unit,
    onCreateProfile: () -> Unit,
    onEditProfile: (Profile) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onGeneratePresets: () -> Unit,
    onExportProfiles: (Uri, Boolean, Profile?) -> Unit = { _, _, _ -> },
    onImportProfiles: (Uri) -> Unit = {}
) {
    val context = LocalContext.current
    var showExportFormatDialog by remember { mutableStateOf(false) }
    var pendingSingleExport by remember { mutableStateOf<Profile?>(null) }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val single = pendingSingleExport
        pendingSingleExport = null
        if (uri != null) {
            onExportProfiles(uri, false, single)
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val single = pendingSingleExport
        pendingSingleExport = null
        if (uri != null) {
            onExportProfiles(uri, true, single)
        }
    }

    val importConfigLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onImportProfiles(uri)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Profile Manager", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            importConfigLauncher.launch(
                                arrayOf("application/json", "application/zip", "application/octet-stream", "*/*")
                            )
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = "Import Profiles (.json / .zip)",
                            tint = MaterialTheme.colorScheme.secondary
                        )
                    }
                    IconButton(
                        onClick = {
                            pendingSingleExport = null
                            showExportFormatDialog = true
                        },
                        enabled = profiles.isNotEmpty()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Upload,
                            contentDescription = "Export All Profiles",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(onClick = onGeneratePresets) {
                        Icon(
                            imageVector = Icons.Rounded.AutoFixHigh,
                            contentDescription = "Generate Presets",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onCreateProfile,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ) {
                Icon(imageVector = Icons.Rounded.Add, contentDescription = "Create Profile")
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 80.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Saved Profiles (${profiles.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    OutlinedButton(onClick = onGeneratePresets) {
                        Icon(
                            imageVector = Icons.Rounded.AutoFixHigh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Reset Presets", style = MaterialTheme.typography.labelSmall)
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            importConfigLauncher.launch(
                                arrayOf("application/json", "application/zip", "application/octet-stream", "*/*")
                            )
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Import JSON / ZIP", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = {
                            pendingSingleExport = null
                            showExportFormatDialog = true
                        },
                        enabled = profiles.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Upload,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Export All", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            items(profiles, key = { it.id }) { profile ->
                val isActive = activeProfile?.id == profile.id
                val defaultPrimary = MaterialTheme.colorScheme.primary
                val accentColor = remember(profile.accentColorHex, defaultPrimary) {
                    try {
                        Color(android.graphics.Color.parseColor(profile.accentColorHex))
                    } catch (_: Exception) {
                        defaultPrimary
                    }
                }

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            width = if (isActive) 2.dp else 0.dp,
                            color = if (isActive) MaterialTheme.colorScheme.primary else Color.Transparent,
                            shape = RoundedCornerShape(20.dp)
                        ),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isActive) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface
                    ),
                    shape = RoundedCornerShape(20.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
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
                                    text = profile.name,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (profile.isStock) {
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
                                    Spacer(modifier = Modifier.width(6.dp))
                                }

                                if (profile.lockSysfsNodes && !profile.isStock) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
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

                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = profile.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        // Per-cluster frequencies summary chips
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            profile.cpuMaxFreqsKhz.forEach { (policyId, maxKhz) ->
                                Text(
                                    text = "• CPU Policy $policyId Max: ${FreqFormatter.formatKhz(maxKhz)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            profile.gpuMaxFreqHz?.let { gpuHz ->
                                Text(
                                    text = "• GPU Max: ${FreqFormatter.formatHz(gpuHz)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            val maxDeviceHz = topology?.supportedRefreshRates?.maxOrNull()
                            val fpsLabel = if (profile.isStock || profile.fpsLimit == null) {
                                if (maxDeviceHz != null) "Max ($maxDeviceHz Hz)" else "Max Supported"
                            } else {
                                "${profile.fpsLimit} FPS"
                            }
                            Text(
                                text = "• FPS Limit: $fpsLabel",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isActive) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Active Profile",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            } else {
                                Button(
                                    onClick = { onApplyProfile(profile) },
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                                ) {
                                    Text("Apply", color = MaterialTheme.colorScheme.onPrimary)
                                }
                            }

                            Row {
                                IconButton(
                                    onClick = {
                                        if (topology != null) {
                                            val cmds = ShellCommandFormatter.generateCommandsForProfile(profile, topology)
                                            val termuxCmd = ShellCommandFormatter.toTermuxOneShot(cmds)
                                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            clipboard.setPrimaryClip(ClipData.newPlainText("Termux Command", termuxCmd))
                                            Toast.makeText(context, "Copied shell command to clipboard", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, "Topology missing", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentCopy,
                                        contentDescription = "Copy Shell Command",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        pendingSingleExport = profile
                                        val slug = profile.name
                                            .lowercase()
                                            .replace(Regex("[^a-z0-9]+"), "-")
                                            .trim('-')
                                            .ifBlank { "profile" }
                                        exportJsonLauncher.launch("freqdeck-$slug.json")
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Upload,
                                        contentDescription = "Export Profile JSON",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                IconButton(onClick = { onEditProfile(profile) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Edit,
                                        contentDescription = "Edit Profile",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                if (!profile.isStock) {
                                    IconButton(onClick = { onDeleteProfile(profile.id) }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Delete,
                                            contentDescription = "Delete Profile",
                                            tint = MaterialTheme.colorScheme.error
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

    if (showExportFormatDialog) {
        AlertDialog(
            onDismissRequest = { showExportFormatDialog = false },
            title = { Text("Export Profiles Config") },
            text = {
                Text(
                    "Export all ${profiles.size} profiles (including per-app rules & cross-device frequency ratios) " +
                        "so you can import them onto another device."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showExportFormatDialog = false
                        pendingSingleExport = null
                        exportJsonLauncher.launch("freqdeck-profiles.json")
                    }
                ) {
                    Text("Export JSON")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            showExportFormatDialog = false
                            pendingSingleExport = null
                            exportZipLauncher.launch("freqdeck-profiles.zip")
                        }
                    ) {
                        Text("Export ZIP")
                    }
                    TextButton(onClick = { showExportFormatDialog = false }) {
                        Text("Cancel")
                    }
                }
            }
        )
    }
}

@Preview(name = "Profile Manager Preview", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
fun ProfileManagerScreenPreview() {
    FreqDeckTheme {
        val mockTopology = MockSysfsBackend.getMockTopology(MockTopologyType.THREE_CLUSTER)
        val mockProfiles = listOf(
            Profile(
                id = "preset_balanced",
                name = "Balanced",
                description = "Optimal balance between performance and battery (~65% cap, 90 FPS)",
                accentColorHex = "#00BCD4",
                iconTag = "balance",
                cpuMaxFreqsKhz = mapOf(0 to 1800000L, 4 to 2500000L, 7 to 2800000L),
                gpuMaxFreqHz = 600000000L,
                fpsLimit = 90,
                isStock = false,
                lockSysfsNodes = true
            ),
            Profile(
                id = "preset_performance",
                name = "Performance",
                description = "Sustained gaming & heavy workloads (~85% cap, 120 FPS)",
                accentColorHex = "#FF9800",
                iconTag = "speed",
                cpuMaxFreqsKhz = mapOf(0 to 1900000L, 4 to 2600000L, 7 to 3000000L),
                gpuMaxFreqHz = 650000000L,
                fpsLimit = 120,
                isStock = false,
                lockSysfsNodes = true
            ),
            Profile(
                id = "preset_stock",
                name = "Stock (Default)",
                description = "Restores factory 100% clocks & max supported display FPS",
                accentColorHex = "#9C27B0",
                iconTag = "restore",
                cpuMaxFreqsKhz = mapOf(0 to 2000000L, 4 to 2800000L, 7 to 3360000L),
                gpuMaxFreqHz = 680000000L,
                isStock = true,
                lockSysfsNodes = false
            )
        )
        ProfileManagerScreen(
            profiles = mockProfiles,
            activeProfile = mockProfiles[0],
            topology = mockTopology,
            onBack = {},
            onApplyProfile = {},
            onCreateProfile = {},
            onEditProfile = {},
            onDeleteProfile = {},
            onGeneratePresets = {}
        )
    }
}
