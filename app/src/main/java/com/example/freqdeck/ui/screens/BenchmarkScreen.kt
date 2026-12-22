package com.example.freqdeck.ui.screens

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt
import com.example.freqdeck.data.model.BenchmarkMode
import com.example.freqdeck.data.model.BenchmarkResult
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.ui.MainUiState
import com.example.freqdeck.ui.components.GpuBenchmarkMetrics
import com.example.freqdeck.ui.components.GpuBenchmarkSurface
import com.example.freqdeck.util.CpuBenchmarkRunner
import com.example.freqdeck.util.FreqFormatter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BenchmarkScreen(
    state: MainUiState,
    results: List<BenchmarkResult>,
    onBack: () -> Unit,
    onApplyProfile: (Profile) -> Unit,
    onRecordResult: (BenchmarkResult) -> Unit,
    onClearResults: () -> Unit,
    onRefreshLiveState: suspend () -> Unit
) {
    val scope = rememberCoroutineScope()
    val cpuRunner = remember { CpuBenchmarkRunner() }
    val gpuMetrics = remember { GpuBenchmarkMetrics() }

    var selectedMode by remember { mutableStateOf(BenchmarkMode.COMBINED) }
    var durationSeconds by remember { mutableIntStateOf(15) }
    var isRunning by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var remainingSeconds by remember { mutableIntStateOf(0) }
    var liveFps by remember { mutableDoubleStateOf(0.0) }
    var liveMops by remember { mutableDoubleStateOf(0.0) }
    var livePeakCpuKhz by remember { mutableLongStateOf(0L) }
    var benchmarkJob by remember { mutableStateOf<Job?>(null) }

    fun stopBenchmark() {
        benchmarkJob?.cancel()
        benchmarkJob = null
        cpuRunner.stop()
        isRunning = false
        progress = 0f
        remainingSeconds = 0
    }

    DisposableEffect(Unit) {
        onDispose { stopBenchmark() }
    }

    fun startBenchmark() {
        stopBenchmark()
        val mode = selectedMode
        val totalSec = durationSeconds
        val activeProfile = state.activeProfile
        val profileName = activeProfile?.name ?: "Current"
        val profileAccent = activeProfile?.accentColorHex ?: "#00E5FF"

        isRunning = true
        progress = 0f
        remainingSeconds = totalSec
        liveFps = 0.0
        liveMops = 0.0
        livePeakCpuKhz = 0L
        gpuMetrics.reset()

        val runCpu = mode == BenchmarkMode.COMBINED ||
            mode == BenchmarkMode.CPU_ONLY ||
            mode == BenchmarkMode.CPU_SINGLE_CORE
        val runGpu = mode == BenchmarkMode.COMBINED || mode == BenchmarkMode.GPU_ONLY
        val cpuThreads = if (mode == BenchmarkMode.CPU_SINGLE_CORE) {
            1
        } else {
            Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
        }

        benchmarkJob = scope.launch {
            val startMs = System.currentTimeMillis()
            val endMs = startMs + totalSec * 1000L
            val powerSamples = mutableListOf<Float>()
            var peakTemp: Float? = null
            var peakCpuKhz = 0L

            if (runCpu) {
                cpuRunner.start(this, threadCount = cpuThreads)
            }

            try {
                while (isActive) {
                    val now = System.currentTimeMillis()
                    if (now >= endMs) break

                    onRefreshLiveState()

                    val elapsedSec = ((now - startMs) / 1000.0).coerceAtLeast(0.25)
                    progress = ((now - startMs).toFloat() / (totalSec * 1000f)).coerceIn(0f, 1f)
                    remainingSeconds = (((endMs - now) + 999L) / 1000L).toInt().coerceAtLeast(0)

                    if (runGpu) {
                        liveFps = gpuMetrics.latestFps
                    }
                    if (runCpu) {
                        liveMops = (cpuRunner.getTotalOps() / 1_000_000.0) / elapsedSec
                    }

                    state.liveState?.let { live ->
                        live.powerWatts?.let { w -> if (w > 0.1f) powerSamples.add(w) }
                        val t = live.socTempC ?: live.batteryTempC
                        val prevPeak = peakTemp
                        if (t != null && (prevPeak == null || t > prevPeak)) {
                            peakTemp = t
                        }
                        val maxCurKhz = live.cpuCurFreqsKhz.values.maxOrNull() ?: 0L
                        if (maxCurKhz > peakCpuKhz) {
                            peakCpuKhz = maxCurKhz
                            livePeakCpuKhz = maxCurKhz
                        }
                    }

                    delay(350)
                }

                val totalElapsedSec = ((System.currentTimeMillis() - startMs) / 1000.0).coerceAtLeast(1.0)
                val finalCpuMops = if (runCpu) {
                    (cpuRunner.getTotalOps() / 1_000_000.0) / totalElapsedSec
                } else {
                    null
                }
                val finalGpuFps = if (runGpu) gpuMetrics.getAverageFps() else null
                val finalFrameMs = if (finalGpuFps != null && finalGpuFps > 0.0) 1000.0 / finalGpuFps else null
                val avgWatts = if (powerSamples.isNotEmpty()) powerSamples.average().toFloat() else state.liveState?.powerWatts
                val fpsPerWatt = if (finalGpuFps != null && avgWatts != null && avgWatts > 0.1f) {
                    finalGpuFps / avgWatts.toDouble()
                } else {
                    null
                }

                onRecordResult(
                    BenchmarkResult(
                        profileName = profileName,
                        profileAccentHex = profileAccent,
                        mode = mode,
                        durationSeconds = totalSec,
                        cpuScoreMops = finalCpuMops,
                        gpuAvgFps = finalGpuFps,
                        gpuAvgFrameMs = finalFrameMs,
                        avgPowerWatts = avgWatts,
                        peakTempC = peakTemp ?: state.liveState?.socTempC ?: state.liveState?.batteryTempC,
                        peakCpuClockKhz = peakCpuKhz.takeIf { it > 0L },
                        fpsPerWatt = fpsPerWatt
                    )
                )
            } finally {
                cpuRunner.stop()
                isRunning = false
                progress = 0f
                remainingSeconds = 0
            }
        }
    }

    val live = state.liveState

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Profile Benchmark", fontWeight = FontWeight.Bold)
                        Text(
                            text = "Compare FPS, CPU score, Watts & thermals",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        stopBenchmark()
                        onBack()
                    }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    if (results.isNotEmpty()) {
                        IconButton(onClick = onClearResults) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteSweep,
                                contentDescription = "Clear Results",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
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
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Quick Profile Selector
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Test Profile (Tap to Switch)",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(state.profiles, key = { it.id }) { profile ->
                                val selected = state.activeProfile?.id == profile.id
                                FilterChip(
                                    selected = selected,
                                    enabled = !isRunning && !state.isApplyingProfile,
                                    onClick = { onApplyProfile(profile) },
                                    label = { Text(profile.name) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                    )
                                )
                            }
                        }
                    }
                }
            }

            // 2. Mode, Duration & Live Viewport Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(BenchmarkMode.entries) { mode ->
                                FilterChip(
                                    selected = selectedMode == mode,
                                    enabled = !isRunning,
                                    onClick = { selectedMode = mode },
                                    label = { Text(mode.label, maxLines = 1) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Duration:",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            listOf(10, 15, 30).forEach { sec ->
                                FilterChip(
                                    selected = durationSeconds == sec,
                                    enabled = !isRunning,
                                    onClick = { durationSeconds = sec },
                                    label = { Text("${sec}s") }
                                )
                            }
                        }

                        if (selectedMode == BenchmarkMode.COMBINED || selectedMode == BenchmarkMode.GPU_ONLY) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(170.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .border(
                                        1.dp,
                                        MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                                        RoundedCornerShape(16.dp)
                                    )
                            ) {
                                GpuBenchmarkSurface(
                                    isRunning = isRunning,
                                    metrics = gpuMetrics,
                                    modifier = Modifier.fillMaxSize()
                                )

                                Surface(
                                    color = Color.Black.copy(alpha = 0.65f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(10.dp)
                                ) {
                                    Text(
                                        text = if (isRunning) {
                                            String.format(Locale.US, "%.1f FPS • %ds left", liveFps, remainingSeconds)
                                        } else {
                                            "OpenGL ES 2.0 GPU Stress Shader"
                                        },
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // Live readout strip
                        val peakDisplay = if (livePeakCpuKhz > 0L) {
                            FreqFormatter.formatKhz(livePeakCpuKhz)
                        } else {
                            live?.cpuCurFreqsKhz?.values?.maxOrNull()?.let { FreqFormatter.formatKhz(it) } ?: "--"
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            LiveMiniMetric(
                                label = "Peak CPU",
                                value = peakDisplay,
                                color = MaterialTheme.colorScheme.primary
                            )
                            LiveMiniMetric(
                                label = if (live?.isCharging == true) "Chg In" else "Power",
                                value = live?.powerWatts?.let { String.format(Locale.US, "%.1f W", it) } ?: "-- W",
                                color = MaterialTheme.colorScheme.tertiary
                            )
                            LiveMiniMetric(
                                label = "Temp",
                                value = (live?.cpuTempC ?: live?.socTempC ?: live?.batteryTempC)?.let {
                                    String.format(Locale.US, "%.0f°C", it)
                                } ?: "--°C",
                                color = MaterialTheme.colorScheme.secondary
                            )
                            LiveMiniMetric(
                                label = "CPU MOPS",
                                value = if (isRunning && selectedMode != BenchmarkMode.GPU_ONLY) {
                                    String.format(Locale.US, "%.1f", liveMops)
                                } else {
                                    "--"
                                },
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        if (live != null && live.cpuCurFreqsKhz.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            val clusterReadout = live.cpuCurFreqsKhz.entries
                                .sortedBy { it.key }
                                .joinToString("   •   ") { (policyId, khz) ->
                                    "policy$policyId: ${FreqFormatter.formatKhz(khz)}"
                                }
                            Text(
                                text = clusterReadout,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (isRunning) {
                            Spacer(modifier = Modifier.height(12.dp))
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Button(
                            onClick = { if (isRunning) stopBenchmark() else startBenchmark() },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isRunning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                contentColor = if (isRunning) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(
                                imageVector = if (isRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (isRunning) {
                                    "Stop Benchmark (${remainingSeconds}s)"
                                } else {
                                    "Run ${selectedMode.label} (${durationSeconds}s)"
                                },
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // 3. Comparison Results History
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Comparison Results (${results.size})",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (results.isEmpty()) {
                        Text(
                            text = "Run across profiles to compare",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            items(results, key = { it.id }) { item ->
                BenchmarkResultCard(item)
            }
        }
    }
}

@Composable
private fun LiveMiniMetric(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = color
        )
    }
}

@Composable
private fun BenchmarkResultCard(result: BenchmarkResult) {
    val defaultPrimary = MaterialTheme.colorScheme.primary
    val accent = remember(result.profileAccentHex, defaultPrimary) {
        runCatching { Color(result.profileAccentHex.toColorInt()) }.getOrDefault(defaultPrimary)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(16.dp)),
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
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = result.profileName,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    text = "${result.mode.label} • ${result.durationSeconds}s",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (result.gpuAvgFps != null) {
                    LiveMiniMetric(
                        label = "Avg FPS",
                        value = String.format(Locale.US, "%.1f", result.gpuAvgFps),
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                if (result.cpuScoreMops != null) {
                    LiveMiniMetric(
                        label = "CPU MOPS",
                        value = String.format(Locale.US, "%.1f", result.cpuScoreMops),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (result.peakCpuClockKhz != null) {
                    LiveMiniMetric(
                        label = "Peak CPU",
                        value = FreqFormatter.formatKhz(result.peakCpuClockKhz),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                LiveMiniMetric(
                    label = "Avg Power",
                    value = result.avgPowerWatts?.let { String.format(Locale.US, "%.2f W", it) } ?: "--",
                    color = MaterialTheme.colorScheme.tertiary
                )
                if (result.fpsPerWatt != null) {
                    LiveMiniMetric(
                        label = "FPS / W",
                        value = String.format(Locale.US, "%.1f", result.fpsPerWatt),
                        color = accent
                    )
                }
                LiveMiniMetric(
                    label = "Peak Temp",
                    value = result.peakTempC?.let { String.format(Locale.US, "%.0f°C", it) } ?: "--",
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
