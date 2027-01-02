package com.example.freqdeck.data.backend

import com.example.freqdeck.BuildConfig
import com.example.freqdeck.data.logging.CommandLogger
import com.example.freqdeck.data.model.ActiveCoolingThrottle
import com.example.freqdeck.data.model.ApplyResult
import com.example.freqdeck.data.model.BypassChargingStatus
import com.example.freqdeck.data.model.CommandLogEntry
import com.example.freqdeck.data.model.CpuPolicy
import com.example.freqdeck.data.model.DeviceTopology
import com.example.freqdeck.data.model.GpuTopology
import com.example.freqdeck.data.model.LiveHardwareState
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.data.model.ThermalCoolingDevice
import com.example.freqdeck.util.FreqFormatter
import com.example.freqdeck.util.ShellCommandFormatter
import com.example.freqdeck.util.SystemTelemetryHelper
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class RootSysfsBackend : SysfsBackend {

    @Volatile
    private var lastCpuStatTotal: Long = -1L

    @Volatile
    private var lastCpuStatIdle: Long = -1L

    @Volatile
    private var lastSfFrameCount: Long = -1L

    @Volatile
    private var lastSfSampleTimeMs: Long = -1L

    // Cached thermal zone temp file paths discovered once to avoid 100+ subshell forks per poll
    @Volatile
    private var cachedCpuThermalPaths: List<String> = emptyList()

    @Volatile
    private var cachedGpuThermalPaths: List<String> = emptyList()

    @Volatile
    private var cachedSocThermalPaths: List<String> = emptyList()

    @Volatile
    private var cachedDrmFpsPath: String? = null

    @Volatile
    private var cachedBypassStrategy: BypassStrategy? = null

    @Volatile
    private var hasZuiBypassSetting: Boolean = false

    private val overriddenFpsPackages = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private sealed class BypassStrategy(val label: String) {
        class SingleNode(
            label: String,
            val path: String,
            val bypassValue: String,
            val normalValue: String
        ) : BypassStrategy(label)

        class QcomRestrictCharge(
            val restrictChgPath: String = "/sys/class/qcom-battery/restrict_chg",
            val restrictCurPath: String = "/sys/class/qcom-battery/restrict_cur"
        ) : BypassStrategy("qcom-battery/restrict_chg")

        class ChargeControlLimit(
            val limitPath: String,
            val maxLimitValue: String
        ) : BypassStrategy("power_supply/charge_control_limit")

        object ZuiGlobalSetting : BypassStrategy("Lenovo ZUI Bypass")
    }

    /**
     * Obtains a [Shell] instance, discarding any previously cached non-root shell
     * so granting superuser access later in KernelSU / Magisk Manager takes effect
     * immediately without restarting the app process.
     */
    private fun acquireShell(forceRetryRoot: Boolean = false): Shell {
        val cached = Shell.getCachedShell()
        if (cached != null && !cached.isRoot && forceRetryRoot) {
            runCatching { cached.close() }
        }
        return Shell.getShell()
    }

    /**
     * Executes commands on the given [Shell] while explicitly capturing both stdout and stderr.
     * Note: libsu's `shell.newJob().add(...)` does not capture output unless `.to(out, err)` is attached.
     */
    private fun Shell.execCapture(vararg cmds: String): Shell.Result {
        return newJob()
            .add(*cmds)
            .to(ArrayList(), ArrayList())
            .exec()
    }

    suspend fun checkRootGranted(forceRetry: Boolean = true): Boolean = withContext(Dispatchers.IO) {
        acquireShell(forceRetryRoot = forceRetry).isRoot
    }

    override suspend fun discoverTopology(): DeviceTopology = withContext(Dispatchers.IO) {
        val shell = acquireShell(forceRetryRoot = true)
        val policies = mutableListOf<CpuPolicy>()

        val lsResult = shell.execCapture("ls -d /sys/devices/system/cpu/cpufreq/policy* 2>/dev/null")
        val policyPaths = lsResult.out.filter { it.contains("policy") }

        val parsedPolicies = mutableListOf<Pair<Int, String>>()
        for (path in policyPaths) {
            val trimmed = path.trim()
            val suffix = trimmed.substringAfterLast("policy", "").toIntOrNull()
            if (suffix != null) {
                parsedPolicies.add(suffix to trimmed)
            }
        }
        parsedPolicies.sortBy { it.first }

        val allDetectedCores = mutableSetOf<Int>()

        for ((index, pair) in parsedPolicies.withIndex()) {
            val (policyId, path) = pair
            val policyName = "policy$policyId"

            val cpusResult = shell.execCapture(
                "cat $path/related_cpus 2>/dev/null || cat $path/affected_cpus 2>/dev/null"
            )
            val cpusStr = cpusResult.out.firstOrNull()?.trim() ?: ""
            val cpus = parseCpuList(cpusStr).ifEmpty { listOf(policyId) }
            allDetectedCores.addAll(cpus)

            // Include both scaling_available_frequencies and scaling_boost_frequencies
            // (e.g., Snapdragon 8 Elite / SM8850P exposes peak boost steps separately).
            val freqsResult = shell.execCapture(
                "cat $path/scaling_available_frequencies 2>/dev/null",
                "cat $path/scaling_boost_frequencies 2>/dev/null"
            )
            val minRes = shell.execCapture("cat $path/cpuinfo_min_freq 2>/dev/null")
            val maxRes = shell.execCapture("cat $path/cpuinfo_max_freq 2>/dev/null")
            val cpuinfoMin = minRes.out.firstOrNull()?.trim()?.toLongOrNull()
            val cpuinfoMax = maxRes.out.firstOrNull()?.trim()?.toLongOrNull()

            val parsedFreqs = freqsResult.out
                .joinToString(" ")
                .trim()
                .split(Regex("\\s+"))
                .mapNotNull { it.toLongOrNull() }
                .filter { it > 0L }
                .toMutableSet()

            if (cpuinfoMin != null && cpuinfoMin > 0L) parsedFreqs.add(cpuinfoMin)
            if (cpuinfoMax != null && cpuinfoMax > 0L) parsedFreqs.add(cpuinfoMax)

            val availableFreqsKhz = parsedFreqs.sorted()
            val minFreqKhz = availableFreqsKhz.firstOrNull() ?: 0L
            val maxFreqKhz = availableFreqsKhz.lastOrNull() ?: 0L

            policies.add(
                CpuPolicy(
                    policyId = policyId,
                    policyName = policyName,
                    cpus = cpus,
                    availableFreqsKhz = availableFreqsKhz,
                    minFreqKhz = minFreqKhz,
                    maxFreqKhz = maxFreqKhz,
                    rank = index
                )
            )
        }

        val presentResult = shell.execCapture("cat /sys/devices/system/cpu/present 2>/dev/null")
        val presentStr = presentResult.out.firstOrNull()?.trim() ?: ""
        allDetectedCores.addAll(parseCpuList(presentStr))

        if (shell.isRoot && allDetectedCores.isNotEmpty()) {
            clearMsmPerformance(shell, allDetectedCores.sorted())
        }

        discoverThermalAndFpsPaths(shell)

        val gpuTopology = discoverGpuTopology(shell)
        val (supportedRefreshRates, displayModeIdsByRate) = discoverDisplayModes(shell)
        val (oemCoolingDevices, kernelCoolingDevices) = discoverCoolingDevices(shell)

        val socModelRes = shell.execCapture(
            "getprop ro.soc.model 2>/dev/null || getprop ro.board.platform 2>/dev/null"
        )
        val socModel = socModelRes.out.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Generic Android SoC"

        DeviceTopology(
            cpuPolicies = policies,
            gpuTopology = gpuTopology,
            socModel = socModel,
            supportedRefreshRates = supportedRefreshRates,
            displayModeIdsByRefreshRate = displayModeIdsByRate,
            oemThermalCoolingDevices = oemCoolingDevices,
            kernelThermalCoolingDevices = kernelCoolingDevices
        )
    }

    /**
     * Discovers CPU/GPU thermal cooling devices under `/sys/class/thermal/cooling_device*`.
     * - OEM userspace soft-throttling devices (`cpu-cluster*`, `gpu`) are separated from
     * - Kernel die-safety cooling devices (`cpufreq-cpu*`, `kgsl`), which are read-only for diagnostics
     *   and never modified by FreqDeck.
     */
    private fun discoverCoolingDevices(
        shell: Shell
    ): Pair<List<ThermalCoolingDevice>, List<ThermalCoolingDevice>> {
        val probe = shell.execCapture(
            "for c in /sys/class/thermal/cooling_device*; do " +
                "[ -e \"\$c/type\" ] && echo \"CDEV=\$c|\$(cat \"\$c/type\" 2>/dev/null)|\$(cat \"\$c/max_state\" 2>/dev/null)\"; " +
                "done"
        )

        val oemDevices = mutableListOf<ThermalCoolingDevice>()
        val kernelDevices = mutableListOf<ThermalCoolingDevice>()

        for (line in probe.out) {
            if (!line.startsWith("CDEV=")) continue
            val parts = line.removePrefix("CDEV=").split("|")
            if (parts.size < 3) continue
            val path = parts[0].trim()
            val type = parts[1].trim()
            val maxState = parts[2].trim().toIntOrNull() ?: 0
            if (path.isEmpty() || type.isEmpty() || maxState <= 0) continue

            val lower = type.lowercase()
            when {
                lower.startsWith("cpu-cluster") || lower == "gpu" -> {
                    oemDevices.add(ThermalCoolingDevice(path = path, type = type, maxState = maxState))
                }
                lower.startsWith("cpufreq-cpu") || lower == "kgsl" -> {
                    kernelDevices.add(ThermalCoolingDevice(path = path, type = type, maxState = maxState))
                }
            }
        }

        return oemDevices.sortedBy { it.type } to kernelDevices.sortedBy { it.type }
    }

    private fun discoverDisplayModes(shell: Shell): Pair<List<Int>, Map<Int, Int>> {
        // Primary: parse SurfaceFlinger displayModes for exact (vsyncRate -> modeId) mapping
        val sfRes = shell.execCapture(
            "dumpsys SurfaceFlinger 2>/dev/null | grep -E 'vsyncRate=[0-9.]+ Hz' | head -n 16"
        )
        val sfRegex = Regex("""\{id=(\d+),\s*hwcId=\d+,\s*resolution=[^,]+,\s*vsyncRate=([0-9.]+)\s*Hz""")
        val modeIdByRate = mutableMapOf<Int, Int>()
        for (line in sfRes.out) {
            val match = sfRegex.find(line) ?: continue
            val modeId = match.groupValues[1].toIntOrNull() ?: continue
            val hz = match.groupValues[2].toFloatOrNull()?.let { kotlin.math.round(it).toInt() } ?: continue
            if (hz in 24..360 && hz !in modeIdByRate) {
                modeIdByRate[hz] = modeId
            }
        }

        val dispRes = shell.execCapture(
            "dumpsys display 2>/dev/null | grep -m 1 'supportedRefreshRates'"
        )
        val dispRates = dispRes.out.firstOrNull()?.let { line ->
            Regex("""supportedRefreshRates\s*\[([^\]]+)]""").find(line)?.groupValues?.getOrNull(1)
                ?.split(",")
                ?.mapNotNull { it.trim().toFloatOrNull()?.let { f -> kotlin.math.round(f).toInt() } }
                ?.filter { it in 24..360 }
        }.orEmpty()

        val allRates = (modeIdByRate.keys + dispRates).distinct().sorted()
        return allRates to modeIdByRate
    }

    /**
     * Finds the currently visible non-FreqDeck / non-SystemUI app package (including the game
     * visible behind the translucent ProfilePickerActivity) so `cmd game set --fps <limit>`
     * takes effect immediately mid-game.
     */
    private fun detectActiveAppPackage(shell: Shell): String? {
        val res = shell.execCapture(
            "dumpsys activity activities 2>/dev/null | grep -E 'topResumedActivity|ResumedActivity|mResumedActivity|VisibleActivity|Hist #0|Hist #1' | head -n 10"
        )
        val pkgRegex = Regex("""([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)/""")
        val ignoredPrefixes = listOf(
            BuildConfig.APPLICATION_ID,
            "com.example.freqdeck",
            "com.android.systemui",
            "com.zui.launcher",
            "com.android.launcher",
            "com.google.android.apps.nexuslauncher"
        )
        for (line in res.out) {
            val pkg = pkgRegex.find(line)?.groupValues?.getOrNull(1) ?: continue
            if (ignoredPrefixes.none { pkg.startsWith(it) } && !pkg.contains("launcher", ignoreCase = true)) {
                return pkg
            }
        }
        return null
    }

    /**
     * Scans thermal zones and DRM measured_fps paths once at startup so subsequent
     * 1Hz HUD polls read cached files directly in ~5ms instead of looping ~110 zones.
     */
    private fun discoverThermalAndFpsPaths(shell: Shell) {
        val zoneScan = shell.execCapture(
            "grep -H . /sys/class/thermal/thermal_zone*/type 2>/dev/null"
        )
        val cpuPaths = mutableListOf<String>()
        val gpuPaths = mutableListOf<String>()
        val socPaths = mutableListOf<String>()

        for (line in zoneScan.out) {
            val sep = line.indexOf(':')
            if (sep <= 0) continue
            val typePath = line.substring(0, sep).trim()
            val typeName = line.substring(sep + 1).trim().lowercase()
            if (typeName.contains("trip") || typeName.contains("step") || typeName.contains("bcl")) {
                continue
            }
            val tempPath = typePath.removeSuffix("/type") + "/temp"
            when {
                typeName.startsWith("cpu-") || typeName.startsWith("cpullc-") ||
                    typeName.startsWith("cpuss-") || typeName.startsWith("cpu_") -> {
                    cpuPaths.add(tempPath)
                }
                typeName.startsWith("gpuss-") || typeName.startsWith("gpu-") ||
                    typeName.startsWith("gpu_") -> {
                    gpuPaths.add(tempPath)
                }
                typeName.startsWith("soc-therm") || typeName.startsWith("soc_therm") ||
                    typeName.startsWith("xo-therm") || typeName.startsWith("quiet-therm") ||
                    typeName == "ddr" || typeName.startsWith("ddr-") ||
                    typeName.startsWith("qmx-") || typeName.startsWith("pmih") -> {
                    socPaths.add(tempPath)
                }
            }
        }

        // Cap per-category list to keep single-command `cat` tiny and ultra-fast
        cachedCpuThermalPaths = cpuPaths.take(16)
        cachedGpuThermalPaths = gpuPaths.take(8)
        cachedSocThermalPaths = socPaths.take(8)

        if (shell.isRoot) {
            val fpsCandidates = listOf(
                "/sys/class/drm/card0-sde-crtc-0/measured_fps" to "/sys/class/drm/card0-sde-crtc-0/fps_periodicity_ms",
                "/sys/class/drm/sde-crtc-0/measured_fps" to "/sys/class/drm/sde-crtc-0/fps_periodicity_ms"
            )
            val checkCmds = fpsCandidates.map { (fpsPath, periodPath) ->
                "if [ -e $fpsPath ]; then [ -e $periodPath ] && echo 1000 > $periodPath 2>/dev/null; echo \"FPS_PATH=$fpsPath\"; fi"
            }
            val res = shell.execCapture(*checkCmds.toTypedArray())
            cachedDrmFpsPath = res.out
                .firstOrNull { it.startsWith("FPS_PATH=") }
                ?.substringAfter("FPS_PATH=")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        }
    }

    override suspend fun applyProfile(
        profile: Profile,
        topology: DeviceTopology,
        overrideOemThermalCap: Boolean
    ): ApplyResult = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()

        var shell = acquireShell(forceRetryRoot = false)
        if (!shell.isRoot) {
            shell = acquireShell(forceRetryRoot = true)
        }

        if (!shell.isRoot) {
            val commands = ShellCommandFormatter.generateCommandsForProfile(
                profile = profile,
                topology = topology,
                overrideOemThermalCap = overrideOemThermalCap
            )
            val duration = System.currentTimeMillis() - startTime
            val errMsg = "Root access not granted (non-root shell). Enable superuser access for FreqDeck in KernelSU / Magisk Manager, then tap Retry."
            CommandLogger.log(
                CommandLogEntry(
                    profileName = profile.name,
                    commands = commands,
                    stdout = "",
                    stderr = errMsg,
                    exitCode = 126,
                    durationMs = duration,
                    isMock = false
                )
            )
            return@withContext ApplyResult(
                success = false,
                message = "Root access denied. Grant root to FreqDeck in KernelSU / Magisk.",
                actualCpuMaxFreqsKhz = emptyMap(),
                actualGpuMaxFreqHz = null,
                warnings = listOf(errMsg)
            )
        }

        // Collect target app/game packages for SurfaceFlinger/GameManager FPS override
        val effectiveFpsCap = if (profile.isStock) null else profile.fpsLimit
        val activeGamePkg = detectActiveAppPackage(shell)
        if (activeGamePkg != null && effectiveFpsCap != null) {
            overriddenFpsPackages.add(activeGamePkg)
        }
        val targetFpsPackages = synchronized(overriddenFpsPackages) {
            overriddenFpsPackages.toSet()
        }
        val commands = ShellCommandFormatter.generateCommandsForProfile(
            profile = profile,
            topology = topology,
            fpsOverridePackages = targetFpsPackages,
            overrideOemThermalCap = overrideOemThermalCap
        )
        if (effectiveFpsCap == null) {
            overriddenFpsPackages.clear()
        }

        val expectedCpuMax = mutableMapOf<Int, Long>()
        for (policy in topology.cpuPolicies) {
            val reqMax = profile.cpuMaxFreqsKhz[policy.policyId] ?: policy.maxFreqKhz
            val snappedMax = snapFrequency(reqMax, policy.availableFreqsKhz)
            expectedCpuMax[policy.policyId] = snappedMax
        }

        val expectedGpuMax = if (profile.gpuMaxFreqHz != null && topology.gpuTopology.availableFreqsHz.isNotEmpty()) {
            snapFrequency(profile.gpuMaxFreqHz, topology.gpuTopology.availableFreqsHz)
        } else {
            null
        }

        val allMonitoredCdevs = topology.oemThermalCoolingDevices + topology.kernelThermalCoolingDevices

        // Append lightweight readback commands into the SAME single shell job for fast ~30ms execution
        val combinedCommands = ArrayList<String>(
            commands.size + topology.cpuPolicies.size + allMonitoredCdevs.size + 4
        )
        combinedCommands.addAll(commands)
        for (policy in topology.cpuPolicies) {
            val maxNode = "/sys/devices/system/cpu/cpufreq/policy${policy.policyId}/scaling_max_freq"
            combinedCommands.add("echo \"__RB_CPU_${policy.policyId}=\$(cat $maxNode 2>/dev/null)\"")
        }
        if (expectedGpuMax != null) {
            combinedCommands.add(
                "echo \"__RB_GPU=\$(cat /sys/class/kgsl/kgsl-3d0/max_gpuclk 2>/dev/null || cat /sys/class/kgsl/kgsl-3d0/devfreq/max_freq 2>/dev/null)\""
            )
            combinedCommands.add(
                "echo \"__RB_GPU_THM=\$(cat /sys/class/kgsl/kgsl-3d0/thermal_pwrlevel 2>/dev/null)\""
            )
        }
        for (cdev in allMonitoredCdevs) {
            combinedCommands.add("echo \"__RB_CDEV_${cdev.type}=\$(cat ${cdev.path}/cur_state 2>/dev/null)\"")
        }

        val execResult = shell.execCapture(*combinedCommands.toTypedArray())
        val duration = System.currentTimeMillis() - startTime

        val readbackMap = mutableMapOf<String, String>()
        val cleanStdout = mutableListOf<String>()
        for (line in execResult.out) {
            if (line.startsWith("__RB_")) {
                val idx = line.indexOf('=')
                if (idx > 0) {
                    readbackMap[line.substring(0, idx)] = line.substring(idx + 1).trim()
                }
            } else {
                cleanStdout.add(line)
            }
        }

        val activeOemCpuCdevs = topology.oemThermalCoolingDevices
            .filter { it.type.startsWith("cpu", ignoreCase = true) }
            .mapNotNull { cdev ->
                val state = readbackMap["__RB_CDEV_${cdev.type}"]?.toIntOrNull() ?: 0
                if (state > 0) "${cdev.type} $state/${cdev.maxState}" else null
            }
        val activeKernelCpuCdevs = topology.kernelThermalCoolingDevices
            .filter { it.type.startsWith("cpufreq", ignoreCase = true) }
            .mapNotNull { cdev ->
                val state = readbackMap["__RB_CDEV_${cdev.type}"]?.toIntOrNull() ?: 0
                if (state > 0) "${cdev.type} $state/${cdev.maxState}" else null
            }
        val activeOemGpuCdevs = topology.oemThermalCoolingDevices
            .filter { it.type.equals("gpu", ignoreCase = true) }
            .mapNotNull { cdev ->
                val state = readbackMap["__RB_CDEV_${cdev.type}"]?.toIntOrNull() ?: 0
                if (state > 0) "${cdev.type} $state/${cdev.maxState}" else null
            }
        val activeKernelGpuCdevs = topology.kernelThermalCoolingDevices
            .filter { it.type.equals("kgsl", ignoreCase = true) }
            .mapNotNull { cdev ->
                val state = readbackMap["__RB_CDEV_${cdev.type}"]?.toIntOrNull() ?: 0
                if (state > 0) "${cdev.type} $state/${cdev.maxState}" else null
            }
        val gpuThermalPwr = readbackMap["__RB_GPU_THM"]?.toIntOrNull() ?: 0

        val actualCpuMaxMap = mutableMapOf<Int, Long>()
        val warnings = mutableListOf<String>()
        var clampedByOemThermal = false
        var clampedByKernelThermal = false

        if (execResult.err.isNotEmpty()) {
            warnings.add("Shell stderr: ${execResult.err.joinToString("; ")}")
        }

        for (policy in topology.cpuPolicies) {
            val readVal = readbackMap["__RB_CPU_${policy.policyId}"]?.toLongOrNull()
            if (readVal != null) {
                actualCpuMaxMap[policy.policyId] = readVal
                val target = expectedCpuMax[policy.policyId]
                if (target != null && readVal != target) {
                    val readFmt = FreqFormatter.formatKhz(readVal)
                    val targetFmt = FreqFormatter.formatKhz(target)
                    when {
                        readVal < target && activeOemCpuCdevs.isNotEmpty() -> {
                            clampedByOemThermal = true
                            val hint = if (overrideOemThermalCap) {
                                "OEM thermal daemon re-clamped immediately."
                            } else {
                                "Enable 'Override OEM Thermal Cap' to lift this ceiling."
                            }
                            warnings.add(
                                "CPU Policy ${policy.policyId} capped at $readFmt (target $targetFmt) " +
                                    "by OEM thermal (${activeOemCpuCdevs.joinToString(", ")}). $hint"
                            )
                        }
                        readVal < target && activeKernelCpuCdevs.isNotEmpty() -> {
                            clampedByKernelThermal = true
                            warnings.add(
                                "CPU Policy ${policy.policyId} capped at $readFmt (target $targetFmt) " +
                                    "by kernel die-safety thermal (${activeKernelCpuCdevs.joinToString(", ")})."
                            )
                        }
                        else -> {
                            warnings.add(
                                "CPU Policy ${policy.policyId} readback ($readFmt) != target ($targetFmt). " +
                                    "An OEM power/thermal daemon may be overriding sysfs nodes."
                            )
                        }
                    }
                }
            }
        }

        val actualGpuMax = if (expectedGpuMax != null) {
            val gpuVal = readbackMap["__RB_GPU"]?.toLongOrNull()
            if (gpuVal != null && gpuVal != expectedGpuMax) {
                val readFmt = FreqFormatter.formatHz(gpuVal)
                val targetFmt = FreqFormatter.formatHz(expectedGpuMax)
                when {
                    gpuVal < expectedGpuMax && (activeOemGpuCdevs.isNotEmpty() || gpuThermalPwr > 0) -> {
                        clampedByOemThermal = true
                        val causes = buildList {
                            addAll(activeOemGpuCdevs)
                            if (gpuThermalPwr > 0) add("thermal_pwrlevel=$gpuThermalPwr")
                        }.joinToString(", ")
                        val hint = if (overrideOemThermalCap) {
                            "OEM thermal daemon re-clamped immediately."
                        } else {
                            "Enable 'Override OEM Thermal Cap' to lift this ceiling."
                        }
                        warnings.add(
                            "GPU capped at $readFmt (target $targetFmt) by OEM thermal ($causes). $hint"
                        )
                    }
                    gpuVal < expectedGpuMax && activeKernelGpuCdevs.isNotEmpty() -> {
                        clampedByKernelThermal = true
                        warnings.add(
                            "GPU capped at $readFmt (target $targetFmt) by kernel die-safety thermal " +
                                "(${activeKernelGpuCdevs.joinToString(", ")})."
                        )
                    }
                    else -> {
                        warnings.add(
                            "GPU max freq readback ($readFmt) != target ($targetFmt). " +
                                "OEM GPU governor or thermal throttling may be overriding sysfs nodes."
                        )
                    }
                }
            }
            gpuVal
        } else {
            null
        }

        val readbackSummary = buildList {
            actualCpuMaxMap.entries.sortedBy { it.key }.forEach { (id, khz) ->
                add("policy$id max=$khz kHz")
            }
            actualGpuMax?.let { add("gpu max=$it Hz") }
            val allActiveCdevs = activeOemCpuCdevs + activeOemGpuCdevs + activeKernelCpuCdevs + activeKernelGpuCdevs
            if (allActiveCdevs.isNotEmpty()) {
                add("cdev=[${allActiveCdevs.joinToString(", ")}]")
            }
        }.joinToString(", ")

        val fullStdout = buildString {
            if (cleanStdout.isNotEmpty()) appendLine(cleanStdout.joinToString("\n"))
            if (readbackSummary.isNotEmpty()) append("Readback: $readbackSummary")
        }
        val fullStderr = buildString {
            if (execResult.err.isNotEmpty()) appendLine(execResult.err.joinToString("\n"))
            if (warnings.isNotEmpty()) append(warnings.joinToString("\n"))
        }

        CommandLogger.log(
            CommandLogEntry(
                profileName = profile.name,
                commands = commands,
                stdout = fullStdout,
                stderr = fullStderr,
                exitCode = execResult.code,
                durationMs = duration,
                isMock = false
            )
        )

        val summaryMessage = when {
            warnings.isEmpty() -> "Profile '${profile.name}' applied (${duration}ms)."
            clampedByOemThermal -> {
                val cdevLabel = (activeOemCpuCdevs + activeOemGpuCdevs).firstOrNull()
                    ?: if (gpuThermalPwr > 0) "gpu thermal_pwrlevel=$gpuThermalPwr" else "OEM thermal"
                "Applied '${profile.name}' — OEM thermal clamping clocks ($cdevLabel)."
            }
            clampedByKernelThermal -> {
                val cdevLabel = (activeKernelCpuCdevs + activeKernelGpuCdevs).firstOrNull() ?: "kernel thermal"
                "Applied '${profile.name}' — kernel die-safety throttling ($cdevLabel)."
            }
            else -> "Profile '${profile.name}' applied with warnings."
        }

        ApplyResult(
            success = execResult.isSuccess && warnings.isEmpty(),
            message = summaryMessage,
            actualCpuMaxFreqsKhz = actualCpuMaxMap,
            actualGpuMaxFreqHz = actualGpuMax,
            warnings = warnings
        )
    }

    override suspend fun readCurrentState(
        topology: DeviceTopology
    ): LiveHardwareState = withContext(Dispatchers.IO) {
        val shell = acquireShell(forceRetryRoot = false)

        // Batch ALL reads (CPU cur/max, GPU cur/max/pwr, CPU stat, battery, cached thermals, FPS) into ONE single shell job!
        val cmds = mutableListOf<String>()
        for (policy in topology.cpuPolicies) {
            val path = "/sys/devices/system/cpu/cpufreq/policy${policy.policyId}"
            cmds.add("echo \"CPU_CUR_${policy.policyId}=\$(cat $path/scaling_cur_freq 2>/dev/null || cat $path/cpuinfo_cur_freq 2>/dev/null)\"")
            cmds.add("echo \"CPU_MAX_${policy.policyId}=\$(cat $path/scaling_max_freq 2>/dev/null)\"")
        }

        cmds.add("echo \"GPU_CUR=\$(cat /sys/class/kgsl/kgsl-3d0/gpuclk 2>/dev/null)\"")
        cmds.add("echo \"GPU_DEV_CUR=\$(cat /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq 2>/dev/null)\"")
        cmds.add("echo \"GPU_CLK_MHZ=\$(cat /sys/class/kgsl/kgsl-3d0/clock_mhz 2>/dev/null)\"")
        cmds.add("echo \"GPU_MAX=\$(cat /sys/class/kgsl/kgsl-3d0/max_gpuclk 2>/dev/null)\"")
        cmds.add("echo \"GPU_DEV_MAX=\$(cat /sys/class/kgsl/kgsl-3d0/devfreq/max_freq 2>/dev/null)\"")
        cmds.add("echo \"GPU_MAX_PWR=\$(cat /sys/class/kgsl/kgsl-3d0/max_pwrlevel 2>/dev/null)\"")
        cmds.add("echo \"GPU_THM_PWR=\$(cat /sys/class/kgsl/kgsl-3d0/thermal_pwrlevel 2>/dev/null)\"")
        cmds.add("echo \"GPU_BUSY=\$(cat /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage 2>/dev/null)\"")
        cmds.add("echo \"CPU_STAT=\$(head -n 1 /proc/stat 2>/dev/null)\"")
        cmds.add("echo \"BATT_V=\$(cat /sys/class/power_supply/battery/voltage_now 2>/dev/null || cat /sys/class/power_supply/bms/voltage_now 2>/dev/null)\"")
        cmds.add("echo \"BATT_I=\$(cat /sys/class/power_supply/battery/current_now 2>/dev/null || cat /sys/class/power_supply/bms/current_now 2>/dev/null)\"")
        cmds.add("echo \"BATT_P=\$(cat /sys/class/power_supply/battery/power_now 2>/dev/null)\"")
        cmds.add("echo \"BATT_T=\$(cat /sys/class/power_supply/battery/temp 2>/dev/null)\"")
        cmds.add("echo \"BATT_PCT=\$(cat /sys/class/power_supply/battery/capacity 2>/dev/null)\"")
        cmds.add("echo \"BATT_S=\$(cat /sys/class/power_supply/battery/status 2>/dev/null)\"")

        val drmPath = cachedDrmFpsPath
        if (drmPath != null) {
            cmds.add("echo \"DRM_FPS=\$(cat $drmPath 2>/dev/null)\"")
        } else {
            cmds.add("echo \"SF_CNT=\$(service call SurfaceFlinger 1013 2>/dev/null)\"")
        }

        if (cachedCpuThermalPaths.isNotEmpty()) {
            cmds.add("echo \"CPU_TS=\$(cat ${cachedCpuThermalPaths.joinToString(" ")} 2>/dev/null | tr '\\n' ' ')\"")
        }
        if (cachedGpuThermalPaths.isNotEmpty()) {
            cmds.add("echo \"GPU_TS=\$(cat ${cachedGpuThermalPaths.joinToString(" ")} 2>/dev/null | tr '\\n' ' ')\"")
        }
        if (cachedSocThermalPaths.isNotEmpty()) {
            cmds.add("echo \"SOC_TS=\$(cat ${cachedSocThermalPaths.joinToString(" ")} 2>/dev/null | tr '\\n' ' ')\"")
        }

        for (cdev in topology.oemThermalCoolingDevices) {
            cmds.add("echo \"CDEV_OEM_${cdev.type}=\$(cat ${cdev.path}/cur_state 2>/dev/null)\"")
        }
        for (cdev in topology.kernelThermalCoolingDevices) {
            cmds.add("echo \"CDEV_KRN_${cdev.type}=\$(cat ${cdev.path}/cur_state 2>/dev/null)\"")
        }

        val batchRes = shell.execCapture(*cmds.toTypedArray())
        val kv = mutableMapOf<String, String>()
        for (line in batchRes.out) {
            val idx = line.indexOf('=')
            if (idx > 0) {
                kv[line.substring(0, idx)] = line.substring(idx + 1).trim()
            }
        }

        val curCpuMap = mutableMapOf<Int, Long>()
        val maxCpuMap = mutableMapOf<Int, Long>()
        for (policy in topology.cpuPolicies) {
            kv["CPU_CUR_${policy.policyId}"]?.toLongOrNull()?.let { curCpuMap[policy.policyId] = it }
            kv["CPU_MAX_${policy.policyId}"]?.toLongOrNull()?.let { maxCpuMap[policy.policyId] = it }
        }

        val gpuCurVal = kv["GPU_CUR"]?.toLongOrNull()?.takeIf { it > 0L }
            ?: kv["GPU_DEV_CUR"]?.toLongOrNull()?.takeIf { it > 0L }
            ?: kv["GPU_CLK_MHZ"]?.toLongOrNull()?.takeIf { it > 0L }?.let { it * 1_000_000L }
            ?: kv["GPU_CUR"]?.toLongOrNull()

        val gpuMaxVal = kv["GPU_MAX"]?.toLongOrNull()?.takeIf { it > 0L }
            ?: kv["GPU_DEV_MAX"]?.toLongOrNull()?.takeIf { it > 0L }

        val maxPwrVal = kv["GPU_MAX_PWR"]?.toIntOrNull()
        val thermalPwrVal = kv["GPU_THM_PWR"]?.toIntOrNull()

        val cpuUsagePercent = SystemTelemetryHelper.parseProcStatLine(kv["CPU_STAT"])?.let { (total, idle) ->
            val prevT = lastCpuStatTotal
            val prevI = lastCpuStatIdle
            lastCpuStatTotal = total
            lastCpuStatIdle = idle
            if (prevT >= 0L && prevI >= 0L) {
                SystemTelemetryHelper.computeCpuUsagePercent(prevT, prevI, total, idle)
            } else {
                null
            }
        }

        val gpuBusyPercent = kv["GPU_BUSY"]
            ?.replace("%", "")
            ?.trim()
            ?.toIntOrNull()
            ?.coerceIn(0, 100)

        val powerWatts = SystemTelemetryHelper.computePowerWatts(
            voltageRaw = kv["BATT_V"]?.toLongOrNull(),
            currentRaw = kv["BATT_I"]?.toLongOrNull(),
            powerNowRaw = kv["BATT_P"]?.toLongOrNull()
        )
        val batteryPercent = kv["BATT_PCT"]?.toIntOrNull()?.coerceIn(0, 100)
        val batteryTempC = SystemTelemetryHelper.normalizeThermalTempC(kv["BATT_T"]?.toLongOrNull())
        val isCharging = kv["BATT_S"]?.equals("Charging", ignoreCase = true) == true ||
            kv["BATT_S"]?.equals("Full", ignoreCase = true) == true

        fun parsePeakTemp(spaceSeparated: String?): Float? {
            return spaceSeparated
                ?.split(Regex("\\s+"))
                ?.mapNotNull { SystemTelemetryHelper.normalizeThermalTempC(it.toLongOrNull()) }
                ?.maxOrNull()
        }

        val cpuTempC = parsePeakTemp(kv["CPU_TS"])
        val gpuTempC = parsePeakTemp(kv["GPU_TS"])
        val socTempC = parsePeakTemp(kv["SOC_TS"]) ?: listOfNotNull(cpuTempC, gpuTempC).maxOrNull()

        val drmFps = SystemTelemetryHelper.parseMeasuredFps(kv["DRM_FPS"])
        val currentFps = if (drmFps != null) {
            drmFps
        } else {
            val nowMs = System.currentTimeMillis()
            val sfCount = SystemTelemetryHelper.parseSurfaceFlingerFrameCount(kv["SF_CNT"])
            if (sfCount != null) {
                val prevCnt = lastSfFrameCount
                val prevTime = lastSfSampleTimeMs
                lastSfFrameCount = sfCount
                lastSfSampleTimeMs = nowMs
                if (prevCnt >= 0L && prevTime > 0L && nowMs > prevTime && sfCount >= prevCnt) {
                    val dtSec = (nowMs - prevTime) / 1000.0
                    ((sfCount - prevCnt) / dtSec).toFloat().coerceIn(0f, 360f)
                } else {
                    null
                }
            } else {
                null
            }
        }

        val pwrLimitIdx = listOfNotNull(maxPwrVal, thermalPwrVal).maxOrNull()
        val pwrLimitHz = pwrLimitIdx?.let { topology.gpuTopology.availableFreqsHz.getOrNull(it) }
        val effectiveGpuMaxVal = when {
            gpuMaxVal != null && pwrLimitHz != null -> minOf(gpuMaxVal, pwrLimitHz)
            gpuMaxVal != null -> gpuMaxVal
            else -> pwrLimitHz
        }

        val activeCoolingThrottles = buildList {
            for (cdev in topology.oemThermalCoolingDevices) {
                val state = kv["CDEV_OEM_${cdev.type}"]?.toIntOrNull() ?: 0
                if (state > 0) {
                    add(
                        ActiveCoolingThrottle(
                            type = cdev.type,
                            curState = state,
                            maxState = cdev.maxState,
                            isOemUserspace = true
                        )
                    )
                }
            }
            for (cdev in topology.kernelThermalCoolingDevices) {
                val state = kv["CDEV_KRN_${cdev.type}"]?.toIntOrNull() ?: 0
                if (state > 0) {
                    add(
                        ActiveCoolingThrottle(
                            type = cdev.type,
                            curState = state,
                            maxState = cdev.maxState,
                            isOemUserspace = false
                        )
                    )
                }
            }
        }

        LiveHardwareState(
            cpuCurFreqsKhz = curCpuMap,
            cpuMaxFreqsKhz = maxCpuMap,
            gpuCurFreqHz = gpuCurVal,
            gpuMaxFreqHz = effectiveGpuMaxVal,
            gpuMaxPwrlevel = maxPwrVal,
            gpuThermalPwrlevel = thermalPwrVal,
            cpuUsagePercent = cpuUsagePercent,
            gpuBusyPercent = gpuBusyPercent,
            powerWatts = powerWatts,
            batteryPercent = batteryPercent,
            batteryTempC = batteryTempC,
            cpuTempC = cpuTempC,
            gpuTempC = gpuTempC,
            socTempC = socTempC,
            currentFps = currentFps,
            isCharging = isCharging,
            activeCoolingThrottles = activeCoolingThrottles
        )
    }

    override suspend fun enforceOemThermalOverride(
        topology: DeviceTopology,
        lockNodes: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        val shell = acquireShell(forceRetryRoot = false)
        if (!shell.isRoot) return@withContext false

        // Probe first so we avoid unnecessary writes if OEM thermal daemon hasn't pushed any cap
        val probeCmds = buildList {
            for (cdev in topology.oemThermalCoolingDevices) {
                add("echo \"CDEV_${cdev.type}=\$(cat ${cdev.path}/cur_state 2>/dev/null)\"")
            }
            add("echo \"GPU_THM=\$(cat /sys/class/kgsl/kgsl-3d0/thermal_pwrlevel 2>/dev/null)\"")
        }
        val probeRes = shell.execCapture(*probeCmds.toTypedArray())
        val needsClear = probeRes.out.any { line ->
            val v = line.substringAfter('=', "").trim().toIntOrNull() ?: 0
            v > 0
        }
        if (!needsClear) return@withContext false

        val clearCmds = ShellCommandFormatter.generateOemThermalClearCommands(topology, lockNodes = lockNodes)
        if (clearCmds.isNotEmpty()) {
            shell.execCapture(*clearCmds.toTypedArray())
        }
        true
    }

    override suspend fun restoreOemThermalDefaults(
        topology: DeviceTopology
    ) = withContext(Dispatchers.IO) {
        val shell = acquireShell(forceRetryRoot = false)
        if (!shell.isRoot) return@withContext
        val startTime = System.currentTimeMillis()
        val cmds = ShellCommandFormatter.generateOemThermalRestoreCommands(topology)
        if (cmds.isEmpty()) return@withContext
        val res = shell.execCapture(*cmds.toTypedArray())
        CommandLogger.log(
            CommandLogEntry(
                profileName = "Restore OEM Thermal Controls",
                commands = cmds,
                stdout = res.out.joinToString("\n").ifBlank { "Restored OEM thermal node permissions (chmod 644)." },
                stderr = res.err.joinToString("\n"),
                exitCode = res.code,
                durationMs = System.currentTimeMillis() - startTime,
                isMock = false
            )
        )
    }

    override suspend fun reapplyDisplayRefreshRate(
        profile: Profile,
        topology: DeviceTopology
    ) = withContext(Dispatchers.IO) {
        val shell = acquireShell(forceRetryRoot = false)
        if (!shell.isRoot) return@withContext
        val cmds = ShellCommandFormatter.generateDisplayRefreshCommands(profile, topology)
        if (cmds.isNotEmpty()) {
            shell.execCapture(*cmds.toTypedArray())
        }
    }

    override suspend fun readBypassChargingStatus(): BypassChargingStatus = withContext(Dispatchers.IO) {
        val shell = acquireShell(forceRetryRoot = false)
        if (!shell.isRoot) {
            return@withContext BypassChargingStatus(
                isSupported = false,
                isEnabled = false,
                message = "Root access required for hardware bypass charging"
            )
        }
        val strategy = cachedBypassStrategy ?: discoverBypassStrategy(shell).also {
            cachedBypassStrategy = it
        }
        if (strategy == null) {
            return@withContext BypassChargingStatus(
                isSupported = false,
                isEnabled = false,
                message = "No supported bypass charging sysfs node found on this kernel"
            )
        }
        val enabled = readBypassState(shell, strategy)
        BypassChargingStatus(
            isSupported = true,
            isEnabled = enabled,
            backendLabel = strategy.label,
            message = if (enabled) "Bypass active (${strategy.label})" else "Normal charging (${strategy.label})"
        )
    }

    override suspend fun setBypassCharging(enabled: Boolean): BypassChargingStatus = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()
        var shell = acquireShell(forceRetryRoot = false)
        if (!shell.isRoot) {
            shell = acquireShell(forceRetryRoot = true)
        }
        if (!shell.isRoot) {
            return@withContext BypassChargingStatus(
                isSupported = false,
                isEnabled = false,
                message = "Root access required to toggle bypass charging"
            )
        }

        val strategy = cachedBypassStrategy ?: discoverBypassStrategy(shell).also {
            cachedBypassStrategy = it
        }
        if (strategy == null) {
            return@withContext BypassChargingStatus(
                isSupported = false,
                isEnabled = false,
                message = "No supported bypass charging sysfs node found on this device"
            )
        }

        val commands = mutableListOf<String>()

        // Apply OEM global bypass setting first (if present, e.g. Lenovo ZUI) so its system observer
        // doesn't momentarily race against and revert our direct sysfs write.
        if (hasZuiBypassSetting && strategy !is BypassStrategy.ZuiGlobalSetting) {
            val zuiVal = if (enabled) "1" else "0"
            commands.add("settings put global intelligent_bypass_charging_value $zuiVal 2>/dev/null")
        }

        when (strategy) {
            is BypassStrategy.SingleNode -> {
                val targetVal = if (enabled) strategy.bypassValue else strategy.normalValue
                commands.add("chmod 644 ${strategy.path} 2>/dev/null")
                commands.add("echo \"$targetVal\" > ${strategy.path}")
            }
            is BypassStrategy.QcomRestrictCharge -> {
                commands.add("chmod 644 ${strategy.restrictChgPath} ${strategy.restrictCurPath} 2>/dev/null")
                if (enabled) {
                    commands.add("echo \"0\" > ${strategy.restrictCurPath}")
                    commands.add("echo \"1\" > ${strategy.restrictChgPath}")
                } else {
                    commands.add("echo \"0\" > ${strategy.restrictChgPath}")
                }
            }
            is BypassStrategy.ChargeControlLimit -> {
                val targetVal = if (enabled) strategy.maxLimitValue else "0"
                commands.add("chmod 644 ${strategy.limitPath} 2>/dev/null")
                commands.add("echo \"$targetVal\" > ${strategy.limitPath}")
            }
            BypassStrategy.ZuiGlobalSetting -> {
                val targetVal = if (enabled) "1" else "0"
                commands.add("settings put global intelligent_bypass_charging_value $targetVal")
            }
        }

        val execResult = shell.execCapture(*commands.toTypedArray())

        // Qualcomm PMIC Glink (pmic-glink:battery-charger) and OEM battery services update
        // charging_enabled asynchronously via ADSP IPC (often taking 800ms-2000ms on first toggle).
        // Poll up to ~2.4s (exiting immediately once settled), and re-issue the sysfs write once
        // mid-way if an OEM service momentarily reverted it during the transition.
        var verifiedEnabled = readBypassState(shell, strategy)
        if (verifiedEnabled != enabled) {
            for (attempt in 1..12) {
                kotlinx.coroutines.delay(200L)
                verifiedEnabled = readBypassState(shell, strategy)
                if (verifiedEnabled == enabled) break
                if (attempt == 3 && strategy is BypassStrategy.SingleNode) {
                    val targetVal = if (enabled) strategy.bypassValue else strategy.normalValue
                    shell.execCapture("echo \"$targetVal\" > ${strategy.path} 2>/dev/null")
                }
            }
        }
        val duration = System.currentTimeMillis() - startTime

        CommandLogger.log(
            CommandLogEntry(
                profileName = if (enabled) "Bypass Charging ON" else "Bypass Charging OFF",
                commands = commands,
                stdout = buildString {
                    if (execResult.out.isNotEmpty()) appendLine(execResult.out.joinToString("\n"))
                    append("Readback (${strategy.label}): enabled=$verifiedEnabled")
                },
                stderr = execResult.err.joinToString("\n"),
                exitCode = execResult.code,
                durationMs = duration,
                isMock = false
            )
        )

        BypassChargingStatus(
            isSupported = true,
            isEnabled = verifiedEnabled,
            backendLabel = strategy.label,
            message = if (verifiedEnabled == enabled) {
                if (verifiedEnabled) {
                    "Bypass charging ON via ${strategy.label}"
                } else {
                    "Normal charging restored via ${strategy.label}"
                }
            } else {
                "Kernel rejected write on ${strategy.label} (state=${if (verifiedEnabled) "ON" else "OFF"})"
            }
        )
    }

    private fun discoverBypassStrategy(shell: Shell): BypassStrategy? {
        val probe = shell.execCapture(
            "for p in " +
                "/sys/class/power_supply/battery/battery_charging_enabled " +
                "/sys/class/power_supply/battery/charging_enabled " +
                "/sys/class/power_supply/battery/charge_disable " +
                "/sys/class/qcom-battery/restrict_chg " +
                "/sys/class/qcom-battery/restrict_cur " +
                "/sys/class/power_supply/battery/charge_control_limit " +
                "/sys/class/power_supply/battery/charge_control_limit_max " +
                "/sys/class/power_supply/battery/input_suspend; " +
                "do [ -e \"\$p\" ] && echo \"EXISTS=\$p=\$(cat \"\$p\" 2>/dev/null)\"; done",
            "echo \"ZUI_BYPASS=\$(settings get global intelligent_bypass_charging_value 2>/dev/null)\""
        )

        val found = mutableMapOf<String, String>()
        var zuiSettingVal: String? = null
        for (line in probe.out) {
            when {
                line.startsWith("EXISTS=") -> {
                    val rest = line.removePrefix("EXISTS=")
                    val eq = rest.indexOf('=')
                    if (eq > 0) {
                        found[rest.substring(0, eq)] = rest.substring(eq + 1).trim()
                    }
                }
                line.startsWith("ZUI_BYPASS=") -> {
                    val v = line.removePrefix("ZUI_BYPASS=").trim()
                    if (v.isNotEmpty() && !v.equals("null", ignoreCase = true)) {
                        zuiSettingVal = v
                    }
                }
            }
        }

        hasZuiBypassSetting = zuiSettingVal != null

        if ("/sys/class/power_supply/battery/battery_charging_enabled" in found) {
            return BypassStrategy.SingleNode(
                label = "battery/battery_charging_enabled",
                path = "/sys/class/power_supply/battery/battery_charging_enabled",
                bypassValue = "0",
                normalValue = "1"
            )
        }
        if ("/sys/class/power_supply/battery/charging_enabled" in found) {
            return BypassStrategy.SingleNode(
                label = "battery/charging_enabled",
                path = "/sys/class/power_supply/battery/charging_enabled",
                bypassValue = "0",
                normalValue = "1"
            )
        }
        if ("/sys/class/power_supply/battery/charge_disable" in found) {
            return BypassStrategy.SingleNode(
                label = "battery/charge_disable",
                path = "/sys/class/power_supply/battery/charge_disable",
                bypassValue = "1",
                normalValue = "0"
            )
        }
        if ("/sys/class/qcom-battery/restrict_chg" in found &&
            "/sys/class/qcom-battery/restrict_cur" in found
        ) {
            return BypassStrategy.QcomRestrictCharge()
        }
        val maxLimit = found["/sys/class/power_supply/battery/charge_control_limit_max"]?.toIntOrNull()
        if ("/sys/class/power_supply/battery/charge_control_limit" in found && maxLimit != null && maxLimit > 0) {
            return BypassStrategy.ChargeControlLimit(
                limitPath = "/sys/class/power_supply/battery/charge_control_limit",
                maxLimitValue = maxLimit.toString()
            )
        }
        if ("/sys/class/power_supply/battery/input_suspend" in found) {
            return BypassStrategy.SingleNode(
                label = "battery/input_suspend",
                path = "/sys/class/power_supply/battery/input_suspend",
                bypassValue = "1",
                normalValue = "0"
            )
        }
        if (hasZuiBypassSetting) {
            return BypassStrategy.ZuiGlobalSetting
        }
        return null
    }

    private fun readBypassState(shell: Shell, strategy: BypassStrategy): Boolean {
        return when (strategy) {
            is BypassStrategy.SingleNode -> {
                val value = shell.execCapture("cat ${strategy.path} 2>/dev/null")
                    .out.firstOrNull()?.trim()
                value == strategy.bypassValue
            }
            is BypassStrategy.QcomRestrictCharge -> {
                val value = shell.execCapture("cat ${strategy.restrictChgPath} 2>/dev/null")
                    .out.firstOrNull()?.trim()
                value == "1"
            }
            is BypassStrategy.ChargeControlLimit -> {
                val value = shell.execCapture("cat ${strategy.limitPath} 2>/dev/null")
                    .out.firstOrNull()?.trim()
                value == strategy.maxLimitValue
            }
            BypassStrategy.ZuiGlobalSetting -> {
                val value = shell.execCapture("settings get global intelligent_bypass_charging_value 2>/dev/null")
                    .out.firstOrNull()?.trim()
                value == "1"
            }
        }
    }

    override fun getBackendType(): String = "Root"

    private fun clearMsmPerformance(shell: Shell, cores: List<Int>) {
        val msmNode = "/sys/module/msm_performance/parameters/cpu_max_freq"
        val clearValue = cores.joinToString(" ") { "$it:4294967295" }
        shell.execCapture(
            "[ -e $msmNode ] && chmod 664 $msmNode 2>/dev/null",
            "[ -e $msmNode ] && echo \"$clearValue\" > $msmNode 2>/dev/null"
        )
    }

    private fun discoverGpuTopology(shell: Shell): GpuTopology {
        val candidateFreqCommands = listOf(
            "cat /sys/class/kgsl/kgsl-3d0/gpu_available_frequencies 2>/dev/null",
            "cat /sys/class/kgsl/kgsl-3d0/devfreq/available_frequencies 2>/dev/null",
            "cat /sys/class/devfreq/*kgsl*/available_frequencies 2>/dev/null",
            "cat /sys/devices/platform/soc/*kgsl-3d0*/kgsl/kgsl-3d0/gpu_available_frequencies 2>/dev/null",
            "cat /sys/devices/platform/soc/*kgsl-3d0*/devfreq/*/available_frequencies 2>/dev/null"
        )

        var freqs = emptyList<Long>()
        for (cmd in candidateFreqCommands) {
            val res = shell.execCapture(cmd)
            val out = res.out.joinToString(" ").trim()
            if (out.isNotEmpty()) {
                val parsed = out.split(Regex("\\s+"))
                    .mapNotNull { it.toLongOrNull() }
                    .filter { it > 0L }
                if (parsed.isNotEmpty()) {
                    freqs = parsed
                    break
                }
            }
        }

        val availableFreqsHz = freqs.distinct().sortedDescending()

        val numPwrlevelsRes = shell.execCapture("cat /sys/class/kgsl/kgsl-3d0/num_pwrlevels 2>/dev/null")
        val numPwrlevels = numPwrlevelsRes.out.firstOrNull()?.trim()?.toIntOrNull()

        val minPwrRes = shell.execCapture("cat /sys/class/kgsl/kgsl-3d0/min_pwrlevel 2>/dev/null")
        val maxPwrRes = shell.execCapture("cat /sys/class/kgsl/kgsl-3d0/max_pwrlevel 2>/dev/null")

        val minPwrlevel = minPwrRes.out.firstOrNull()?.trim()?.toIntOrNull() ?: 0
        val maxPwrlevel = maxPwrRes.out.firstOrNull()?.trim()?.toIntOrNull()
            ?: (if (availableFreqsHz.isNotEmpty()) availableFreqsHz.size - 1 else 0)

        return GpuTopology(
            availableFreqsHz = availableFreqsHz,
            minPwrlevel = minPwrlevel,
            maxPwrlevel = maxPwrlevel,
            numPwrlevels = numPwrlevels ?: availableFreqsHz.size.takeIf { it > 0 }
        )
    }

    private fun parseCpuList(str: String): List<Int> {
        if (str.isBlank()) return emptyList()
        val cores = mutableListOf<Int>()
        val tokens = str.trim().split(Regex("[\\s,]+"))
        for (token in tokens) {
            if (token.contains("-")) {
                val parts = token.split("-")
                if (parts.size == 2) {
                    val start = parts[0].toIntOrNull()
                    val end = parts[1].toIntOrNull()
                    if (start != null && end != null && start <= end) {
                        for (i in start..end) cores.add(i)
                    }
                }
            } else {
                token.toIntOrNull()?.let { cores.add(it) }
            }
        }
        return cores.distinct().sorted()
    }
}
