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

    fun generateOemThermalClearCommands(
        topology: DeviceTopology,
        lockNodes: Boolean
    ): List<String> {
        val commands = mutableListOf<String>()
        for (cdev in topology.oemThermalCoolingDevices) {
            val stateNode = "${cdev.path}/cur_state"
            commands.add("[ -e $stateNode ] && chmod 644 $stateNode 2>/dev/null")
            commands.add("[ -e $stateNode ] && echo \"0\" > $stateNode 2>/dev/null")
            if (lockNodes) {
                commands.add("[ -e $stateNode ] && chmod 444 $stateNode 2>/dev/null")
            }
        }
        val thermalPwrNode = "/sys/class/kgsl/kgsl-3d0/thermal_pwrlevel"
        commands.add("[ -e $thermalPwrNode ] && chmod 644 $thermalPwrNode 2>/dev/null")
        commands.add("[ -e $thermalPwrNode ] && echo \"0\" > $thermalPwrNode 2>/dev/null")
        if (lockNodes) {
            commands.add("[ -e $thermalPwrNode ] && chmod 444 $thermalPwrNode 2>/dev/null")
        }
        return commands
    }

    fun generateOemThermalRestoreCommands(topology: DeviceTopology): List<String> {
        val commands = mutableListOf<String>()
        for (cdev in topology.oemThermalCoolingDevices) {
            val stateNode = "${cdev.path}/cur_state"
            commands.add("[ -e $stateNode ] && chmod 644 $stateNode 2>/dev/null")
        }
        val thermalPwrNode = "/sys/class/kgsl/kgsl-3d0/thermal_pwrlevel"
        commands.add("[ -e $thermalPwrNode ] && chmod 644 $thermalPwrNode 2>/dev/null")
        return commands
    }

    fun generateCommandsForProfile(
        profile: Profile,
        topology: DeviceTopology,
        fpsOverridePackages: Set<String> = emptySet(),
        overrideOemThermalCap: Boolean = false
    ): List<String> {
        val commands = mutableListOf<String>()

        // Clear OEM userspace thermal cooling caps (cpu-cluster* / gpu) BEFORE writing clocks so
        // kernel FREQ_QOS_MAX doesn't immediately clamp higher profiles back down.
        // Kernel die-safety cooling devices (cpufreq-cpu*, kgsl, pause-cpu*, hotplug, battery) are never touched.
        if (overrideOemThermalCap && !profile.isStock) {
            commands.addAll(generateOemThermalClearCommands(topology, lockNodes = profile.lockSysfsNodes))
        } else if (topology.oemThermalCoolingDevices.isNotEmpty()) {
            commands.addAll(generateOemThermalRestoreCommands(topology))
        }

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
                // Clear stale GPU thermal_pwrlevel across all profiles (not just Stock) so a previous
                // thermal dip cannot leave GPU clocks stuck below the requested profile ceiling.
                // Only lock thermal_pwrlevel when overrideOemThermalCap is explicitly enabled.
                commands.add("[ -e $thermalPwrNode ] && chmod 644 $thermalPwrNode 2>/dev/null")
                commands.add("[ -e $thermalPwrNode ] && echo \"0\" > $thermalPwrNode 2>/dev/null")
                if (overrideOemThermalCap && profile.lockSysfsNodes && !profile.isStock) {
                    commands.add("[ -e $thermalPwrNode ] && chmod 444 $thermalPwrNode 2>/dev/null")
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
        commands.addAll(generateDisplayRefreshCommands(profile, topology))

        // Apply or clear SurfaceFlinger/GameManager per-app FPS cap (for ROMs with frameRateOverride enabled)
        val effectiveFpsCap = if (profile.isStock) null else profile.fpsLimit
        val targetGameFps = effectiveFpsCap ?: 0
        for (pkg in fpsOverridePackages.sorted()) {
            val safePkg = pkg.trim()
            if (safePkg.isNotEmpty() && safePkg.matches(Regex("[a-zA-Z0-9._]+"))) {
                commands.add("cmd game set --fps $targetGameFps $safePkg 2>/dev/null")
            }
        }

        return commands
    }

    /**
     * Builds the display refresh-rate lock commands for [profile].
     *
     * On Lenovo ZUI (e.g. Y700 Gen 5), `DisplayModeDirector.onProcessChanged()` mirrors
     * `Settings.System.key_all_rates` into `peak_refresh_rate` whenever activities switch
     * (such as closing `ProfilePickerActivity` back into a game), and rejects `key_all_rates=30.0`
     * by falling back to 60 Hz. Additionally, leaving `min_refresh_rate=0.0` allows SurfaceFlinger's
     * `ContentDetection` to drop games to 60 Hz after the touch timer expires.
     *
     * To guarantee the chosen refresh rate holds across app switches and idle timers:
     * 1. Set `key_all_rates` to the target Hz when >= 60 Hz (or max panel Hz for < 60 Hz).
     * 2. Lock BOTH `peak_refresh_rate` and `min_refresh_rate` to the resolved panel Hz.
     * 3. For capped profiles, also invoke `service call SurfaceFlinger 1035 i32 <hwcModeId>` (root)
     *    when the SurfaceFlinger display mode ID is known (and `-1` on Stock to release backdoor lock).
     */
    fun generateDisplayRefreshCommands(
        profile: Profile,
        topology: DeviceTopology
    ): List<String> {
        val commands = mutableListOf<String>()
        val effectiveFpsCap = if (profile.isStock) null else profile.fpsLimit
        val panelHz = resolvePanelRefreshRate(effectiveFpsCap, topology.supportedRefreshRates)
        val maxPanelHz = topology.supportedRefreshRates.maxOrNull() ?: panelHz

        if (panelHz != null && panelHz > 0) {
            val hzStr = "$panelHz.0"
            val maxHzStr = "${maxPanelHz ?: panelHz}.0"
            val zuiAllRatesStr = if (panelHz >= 60) hzStr else maxHzStr

            commands.add("[ -n \"\$(settings get system key_all_rates 2>/dev/null | grep -v null)\" ] && settings put system key_all_rates $zuiAllRatesStr 2>/dev/null")
            // Clear floor first so lowering peak_refresh_rate (e.g. 165 -> 30) never violates min <= peak
            commands.add("settings put system min_refresh_rate 0.0 2>/dev/null")
            commands.add("settings put system peak_refresh_rate $hzStr 2>/dev/null")
            commands.add("settings put system min_refresh_rate $hzStr 2>/dev/null")

            val sfModeId = topology.displayModeIdsByRefreshRate[panelHz]
            if (effectiveFpsCap != null && sfModeId != null) {
                commands.add("service call SurfaceFlinger 1035 i32 $sfModeId 2>/dev/null")
            } else {
                commands.add("service call SurfaceFlinger 1035 i32 -1 2>/dev/null")
                if (effectiveFpsCap == null) {
                    commands.add("cmd display clear-user-preferred-display-mode 2>/dev/null")
                }
            }
        }

        return commands
    }
}
