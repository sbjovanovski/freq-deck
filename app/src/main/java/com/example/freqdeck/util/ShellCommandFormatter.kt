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

    fun generateCommandsForProfile(profile: Profile, topology: DeviceTopology): List<String> {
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

        return commands
    }
}
