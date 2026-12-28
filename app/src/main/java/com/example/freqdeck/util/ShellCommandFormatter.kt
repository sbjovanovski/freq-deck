package com.example.freqdeck.util

import com.example.freqdeck.data.backend.snapFrequency
import com.example.freqdeck.data.model.DeviceTopology
import com.example.freqdeck.data.model.Profile

object ShellCommandFormatter {

    fun toTermuxOneShot(commands: List<String>): String {
        if (commands.isEmpty()) return "su -c ''"
        val joined = commands.joinToString("; ")
        val escaped = joined.replace("'", "'\\''")
        return "su -c '$escaped'"
    }

    fun toStandaloneScript(commands: List<String>, profileName: String): String {
        val sb = StringBuilder()
        sb.appendLine("#!/system/bin/sh")
        sb.appendLine("# ==============================================================================")
        sb.appendLine("# ClockForge / FreqDeck Sysfs Profile Script")
        sb.appendLine("# Profile: $profileName")
        sb.appendLine("# ==============================================================================")
        sb.appendLine()
        sb.appendLine("echo \"[+] Applying profile '$profileName'...\"")
        sb.appendLine()
        sb.appendLine("# --- Begin Sysfs Commands ---")
        for (cmd in commands) {
            sb.appendLine(cmd)
        }
        sb.appendLine("# --- End Sysfs Commands ---")
        sb.appendLine()
        sb.appendLine("echo \"[+] Profile '$profileName' applied successfully.\"")
        sb.appendLine("echo \"[+] Live Readback Verification:\"")
        sb.appendLine("for p in /sys/devices/system/cpu/cpufreq/policy*; do")
        sb.appendLine("  if [ -d \"\$p\" ]; then")
        sb.appendLine("    policy_name=\$(basename \"\$p\")")
        sb.appendLine("    max_freq=\$(cat \"\$p/scaling_max_freq\" 2>/dev/null || echo \"N/A\")")
        sb.appendLine("    min_freq=\$(cat \"\$p/scaling_min_freq\" 2>/dev/null || echo \"N/A\")")
        sb.appendLine("    cur_freq=\$(cat \"\$p/scaling_cur_freq\" 2>/dev/null || echo \"N/A\")")
        sb.appendLine("    echo \"    \$policy_name: cur=\${cur_freq}kHz, min=\${min_freq}kHz, max=\${max_freq}kHz\"")
        sb.appendLine("  fi")
        sb.appendLine("done")
        sb.appendLine("if [ -f /sys/class/kgsl/kgsl-3d0/max_gpuclk ]; then")
        sb.appendLine("  gpu_max=\$(cat /sys/class/kgsl/kgsl-3d0/max_gpuclk 2>/dev/null || echo \"N/A\")")
        sb.appendLine("  echo \"    GPU max_gpuclk: \${gpu_max}Hz\"")
        sb.appendLine("fi")
        return sb.toString()
    }

    /**
     * Resolves the optimal hardware display refresh rate (Hz) for a requested [targetFps]:
     * - `null` (Stock) -> highest supported device refresh rate (e.g. 165 Hz).
     * - Exact panel rate (e.g. 60, 90, 120) -> that exact rate.
     * - Sub-panel rate (e.g. 45 FPS on [30, 60, 90, 120, 144, 165]) -> lowest integer multiple
     *   (90 Hz, so SurfaceFlinger paces 45 FPS cleanly with even 2:1 cadence and zero judder),
     *   falling back to the lowest supported rate >= targetFps, or nearest supported rate.
     */
    fun resolvePanelRefreshRate(targetFps: Int?, supportedRefreshRates: List<Int>): Int? {
        val sorted = supportedRefreshRates.filter { it > 0 }.distinct().sorted()
        if (sorted.isEmpty()) return targetFps
        if (targetFps == null || targetFps <= 0) return sorted.last()
        if (targetFps in sorted) return targetFps

        // Prefer smallest exact integer multiple for tear-free / judder-free frame pacing (e.g. 45 -> 90Hz)
        val exactMultiple = sorted.firstOrNull { it > targetFps && it % targetFps == 0 }
        if (exactMultiple != null) return exactMultiple

        return sorted.firstOrNull { it >= targetFps } ?: sorted.last()
    }

    fun generateCommandsForProfile(
        profile: Profile,
        topology: DeviceTopology,
        fpsOverridePackages: Set<String> = emptySet()
    ): List<String> {
        val commands = mutableListOf<String>()

        val allCores = topology.cpuPolicies.flatMap { it.cpus }.distinct().sorted()
        if (allCores.isNotEmpty()) {
            val msmNode = "/sys/module/msm_performance/parameters/cpu_max_freq"
            val clearVal = allCores.joinToString(" ") { "$it:4294967295" }
            commands.add("[ -e $msmNode ] && chmod 664 $msmNode 2>/dev/null")
            commands.add("[ -e $msmNode ] && echo \"$clearVal\" > $msmNode 2>/dev/null")
        }

        for (policy in topology.cpuPolicies) {
            val policyPath = "/sys/devices/system/cpu/cpufreq/policy${policy.policyId}"
            val minNode = "$policyPath/scaling_min_freq"
            val maxNode = "$policyPath/scaling_max_freq"

            val reqMax = profile.cpuMaxFreqsKhz[policy.policyId] ?: policy.maxFreqKhz
            val reqMin = profile.cpuMinFreqsKhz[policy.policyId] ?: policy.minFreqKhz

            val snappedMax = snapFrequency(reqMax, policy.availableFreqsKhz)
            val snappedMin = snapFrequency(reqMin, policy.availableFreqsKhz).coerceAtMost(snappedMax)

            commands.add("[ -e $maxNode ] && chmod 644 $maxNode")
            commands.add("[ -e $minNode ] && chmod 644 $minNode")

            // Floor-before-ceiling (with silent first pass so raising/lowering never emits EINVAL)
            commands.add("[ -e $minNode ] && echo \"$snappedMin\" > $minNode 2>/dev/null")
            commands.add("[ -e $maxNode ] && echo \"$snappedMax\" > $maxNode")
            commands.add("[ -e $minNode ] && echo \"$snappedMin\" > $minNode")

            if (profile.lockSysfsNodes && !profile.isStock) {
                commands.add("[ -e $maxNode ] && chmod 444 $maxNode")
                commands.add("[ -e $minNode ] && chmod 444 $minNode")
            } else {
                commands.add("[ -e $maxNode ] && chmod 644 $maxNode")
                commands.add("[ -e $minNode ] && chmod 644 $minNode")
            }
        }

        if (profile.gpuMaxFreqHz != null && topology.gpuTopology.availableFreqsHz.isNotEmpty()) {
            val snappedGpu = snapFrequency(profile.gpuMaxFreqHz, topology.gpuTopology.availableFreqsHz)
            val minGpuHz = topology.gpuTopology.availableFreqsHz.minOrNull() ?: snappedGpu

            val gpuMaxClkNode = "/sys/class/kgsl/kgsl-3d0/max_gpuclk"
            val devfreqMaxNode = "/sys/class/kgsl/kgsl-3d0/devfreq/max_freq"
            val devfreqMinNode = "/sys/class/kgsl/kgsl-3d0/devfreq/min_freq"
            val minPwrNode = "/sys/class/kgsl/kgsl-3d0/min_pwrlevel"
            val maxPwrNode = "/sys/class/kgsl/kgsl-3d0/max_pwrlevel"
            val thermalPwrNode = "/sys/class/kgsl/kgsl-3d0/thermal_pwrlevel"

            val totalLevels = (topology.gpuTopology.numPwrlevels ?: topology.gpuTopology.availableFreqsHz.size)
                .coerceAtLeast(1)
            val rawIndex = topology.gpuTopology.availableFreqsHz.indexOf(snappedGpu)
            val clampedCeilingPwrLevel = if (rawIndex >= 0) {
                rawIndex.coerceIn(0, totalLevels - 1)
            } else {
                -1
            }
            val floorPwrLevel = (totalLevels - 1).coerceAtLeast(0)

            // On Qualcomm Adreno KGSL:
            // - pwrlevel 0 = highest clock, (num_pwrlevels - 1) = lowest clock.
            // - min_pwrlevel = frequency FLOOR (highest index, e.g., 17 = 160 MHz so GPU can idle).
            // - max_pwrlevel = frequency CEILING (lowest index, e.g., 0 = max clock, 3 = capped).
            // Write min_pwrlevel (floor) first so max_pwrlevel <= min_pwrlevel is always valid.
            if (clampedCeilingPwrLevel >= 0) {
                commands.add("[ -e $minPwrNode ] && chmod 644 $minPwrNode")
                commands.add("[ -e $maxPwrNode ] && chmod 644 $maxPwrNode")
                commands.add("[ -e $minPwrNode ] && echo \"$floorPwrLevel\" > $minPwrNode")
                commands.add("[ -e $maxPwrNode ] && echo \"$clampedCeilingPwrLevel\" > $maxPwrNode")
                if (profile.isStock) {
                    commands.add("[ -e $thermalPwrNode ] && chmod 644 $thermalPwrNode 2>/dev/null")
                    commands.add("[ -e $thermalPwrNode ] && echo \"0\" > $thermalPwrNode 2>/dev/null")
                }
            }

            commands.add("[ -e $devfreqMinNode ] && chmod 644 $devfreqMinNode")
            commands.add("[ -e $devfreqMinNode ] && echo \"$minGpuHz\" > $devfreqMinNode")

            commands.add("[ -e $devfreqMaxNode ] && chmod 644 $devfreqMaxNode")
            commands.add("[ -e $devfreqMaxNode ] && echo \"$snappedGpu\" > $devfreqMaxNode")

            commands.add("[ -e $gpuMaxClkNode ] && chmod 644 $gpuMaxClkNode")
            commands.add("[ -e $gpuMaxClkNode ] && echo \"$snappedGpu\" > $gpuMaxClkNode")

            if (profile.lockSysfsNodes && !profile.isStock) {
                commands.add("[ -e $gpuMaxClkNode ] && chmod 444 $gpuMaxClkNode")
                commands.add("[ -e $devfreqMaxNode ] && chmod 444 $devfreqMaxNode")
                if (clampedCeilingPwrLevel >= 0) {
                    commands.add("[ -e $maxPwrNode ] && chmod 444 $maxPwrNode")
                }
            }
        }

        // Display Refresh Rate & GameManager FPS Cap
        val effectiveFpsCap = if (profile.isStock) null else profile.fpsLimit
        val panelHz = resolvePanelRefreshRate(effectiveFpsCap, topology.supportedRefreshRates)
        val maxPanelHz = topology.supportedRefreshRates.maxOrNull() ?: panelHz
        if (panelHz != null && panelHz > 0) {
            val hzStr = "$panelHz.0"
            val maxHzStr = "${maxPanelHz ?: panelHz}.0"
            // On Lenovo ZUI, key_all_rates selects the OEM refresh mode (60=Normal, 120=Intelligent Auto,
            // max=Extreme). Writing 30/90/120 to key_all_rates causes ZUI's DisplayModeDirector to reject 30Hz
            // back to 60Hz or enable mIsIntelligent auto-downgrade. Keep key_all_rates at maxPanelHz so
            // standard Android peak_refresh_rate + min_refresh_rate govern the exact hardware mode cleanly.
            commands.add("[ -n \"\$(settings get system key_all_rates 2>/dev/null | grep -v null)\" ] && settings put system key_all_rates $maxHzStr 2>/dev/null")
            // Clear floor first so lowering peak_refresh_rate (e.g. 120 -> 30) never violates min <= peak
            commands.add("settings put system min_refresh_rate 0.0 2>/dev/null")
            commands.add("settings put system peak_refresh_rate $hzStr 2>/dev/null")
            if (effectiveFpsCap != null) {
                // Lock min_refresh_rate = peak_refresh_rate so DisplayModeDirector primaryRanges=[hz, hz]
                // and appRequestRanges=[0, hz], preventing touchTimer/idleTimer/ContentDetection snap-back to 60Hz.
                commands.add("settings put system min_refresh_rate $hzStr 2>/dev/null")
            } else {
                commands.add("cmd display clear-user-preferred-display-mode 2>/dev/null")
            }
        }

        // Apply or clear SurfaceFlinger/GameManager per-app FPS cap (essential for 45 FPS on 90Hz+ panels)
        val targetGameFps = effectiveFpsCap ?: 0
        for (pkg in fpsOverridePackages.sorted()) {
            val safePkg = pkg.trim()
            if (safePkg.isNotEmpty() && safePkg.matches(Regex("[a-zA-Z0-9._]+"))) {
                commands.add("cmd game set --fps $targetGameFps $safePkg 2>/dev/null")
            }
        }

        return commands
    }
}
