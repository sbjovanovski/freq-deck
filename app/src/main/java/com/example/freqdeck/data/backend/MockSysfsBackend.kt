package com.example.freqdeck.data.backend

import com.example.freqdeck.data.logging.CommandLogger
import com.example.freqdeck.data.model.ApplyResult
import com.example.freqdeck.data.model.CommandLogEntry
import com.example.freqdeck.data.model.CpuPolicy
import com.example.freqdeck.data.model.DeviceTopology
import com.example.freqdeck.data.model.GpuTopology
import com.example.freqdeck.data.model.LiveHardwareState
import com.example.freqdeck.data.model.Profile

enum class MockTopologyType {
    TWO_CLUSTER,
    THREE_CLUSTER
}

class MockSysfsBackend(
    initialTopologyType: MockTopologyType = MockTopologyType.THREE_CLUSTER
) : SysfsBackend {

    var activeTopologyType: MockTopologyType = initialTopologyType
        private set

    private val simulatedCpuMaxFreqsKhz = mutableMapOf<Int, Long>()
    private val simulatedCpuCurFreqsKhz = mutableMapOf<Int, Long>()
    private var simulatedGpuMaxFreqHz: Long? = null
    private var simulatedBypassCharging: Boolean = false

    fun setTopologyType(type: MockTopologyType) {
        activeTopologyType = type
        resetSimulatedState()
    }

    private fun resetSimulatedState() {
        val topology = getMockTopology(activeTopologyType)
        simulatedCpuMaxFreqsKhz.clear()
        simulatedCpuCurFreqsKhz.clear()
        for (policy in topology.cpuPolicies) {
            simulatedCpuMaxFreqsKhz[policy.policyId] = policy.maxFreqKhz
            simulatedCpuCurFreqsKhz[policy.policyId] = policy.maxFreqKhz
        }
        simulatedGpuMaxFreqHz = topology.gpuTopology.availableFreqsHz.firstOrNull()
    }

    init {
        resetSimulatedState()
    }

    override suspend fun discoverTopology(): DeviceTopology {
        val topology = getMockTopology(activeTopologyType)
        if (simulatedCpuMaxFreqsKhz.isEmpty()) {
            resetSimulatedState()
        }
        return topology
    }

    override suspend fun applyProfile(
        profile: Profile,
        topology: DeviceTopology,
        overrideOemThermalCap: Boolean
    ): ApplyResult {
        val startTime = System.currentTimeMillis()
        val commands = com.example.freqdeck.util.ShellCommandFormatter.generateCommandsForProfile(
            profile = profile,
            topology = topology,
            overrideOemThermalCap = overrideOemThermalCap
        )

        val actualCpuMax = mutableMapOf<Int, Long>()
        for (policy in topology.cpuPolicies) {
            val reqMax = profile.cpuMaxFreqsKhz[policy.policyId] ?: policy.maxFreqKhz
            val snappedMax = snapFrequency(reqMax, policy.availableFreqsKhz)

            simulatedCpuMaxFreqsKhz[policy.policyId] = snappedMax
            simulatedCpuCurFreqsKhz[policy.policyId] = snappedMax
            actualCpuMax[policy.policyId] = snappedMax
        }

        var actualGpuMax: Long? = null
        if (profile.gpuMaxFreqHz != null && topology.gpuTopology.availableFreqsHz.isNotEmpty()) {
            val snappedGpu = snapFrequency(profile.gpuMaxFreqHz, topology.gpuTopology.availableFreqsHz)
            simulatedGpuMaxFreqHz = snappedGpu
            actualGpuMax = snappedGpu
        }

        val duration = System.currentTimeMillis() - startTime

        CommandLogger.log(
            CommandLogEntry(
                profileName = profile.name,
                commands = commands,
                stdout = "[Mock Execution Success]\nSimulated ${commands.size} sysfs writes.",
                stderr = "",
                exitCode = 0,
                durationMs = duration,
                isMock = true
            )
        )

        return ApplyResult(
            success = true,
            message = "Mock profile '${profile.name}' applied successfully (${topology.socModel}).",
            actualCpuMaxFreqsKhz = actualCpuMax,
            actualGpuMaxFreqHz = actualGpuMax,
            warnings = emptyList()
        )
    }

    override suspend fun readCurrentState(topology: DeviceTopology): LiveHardwareState {
        val cpuCur = mutableMapOf<Int, Long>()
        val cpuMax = mutableMapOf<Int, Long>()

        for (policy in topology.cpuPolicies) {
            val maxVal = simulatedCpuMaxFreqsKhz[policy.policyId] ?: policy.maxFreqKhz
            cpuMax[policy.policyId] = maxVal
            cpuCur[policy.policyId] = simulatedCpuCurFreqsKhz[policy.policyId] ?: maxVal
        }

        val gpuMax = simulatedGpuMaxFreqHz ?: topology.gpuTopology.availableFreqsHz.firstOrNull()
        val gpuCur = gpuMax
        val gpuMaxPwr = if (gpuMax != null) {
            topology.gpuTopology.availableFreqsHz.indexOf(gpuMax).coerceAtLeast(0)
        } else {
            0
        }

        val avgCpuRatio = topology.cpuPolicies.map { p ->
            val currentMax = cpuMax[p.policyId] ?: p.maxFreqKhz
            if (p.maxFreqKhz > 0L) currentMax.toDouble() / p.maxFreqKhz.toDouble() else 1.0
        }.average().takeIf { !it.isNaN() } ?: 0.7

        val gpuMaxHw = topology.gpuTopology.availableFreqsHz.maxOrNull() ?: 1L
        val gpuRatio = ((gpuMax ?: gpuMaxHw).toDouble() / gpuMaxHw.toDouble()).coerceIn(0.2, 1.0)
        val combinedScale = (avgCpuRatio * 0.55 + gpuRatio * 0.45).coerceIn(0.25, 1.0)
        val mockWatts = (1.6 + combinedScale * 6.4).toFloat()
        val mockCpuTemp = (36.0 + combinedScale * 19.0).toFloat()
        val mockGpuTemp = (34.5 + gpuRatio * 17.5).toFloat()
        val mockSocTemp = (34.0 + combinedScale * 16.0).toFloat()
        val mockBattTemp = (29.0 + combinedScale * 9.5).toFloat()
        val mockFps = (38.0 + combinedScale * 82.0).toFloat()

        return LiveHardwareState(
            cpuCurFreqsKhz = cpuCur,
            cpuMaxFreqsKhz = cpuMax,
            gpuCurFreqHz = gpuCur,
            gpuMaxFreqHz = gpuMax,
            gpuMaxPwrlevel = gpuMaxPwr,
            gpuThermalPwrlevel = 0,
            cpuUsagePercent = (22 + (combinedScale * 45).toInt()).coerceIn(5, 98),
            gpuBusyPercent = (18 + (gpuRatio * 60).toInt()).coerceIn(5, 98),
            powerWatts = mockWatts,
            batteryPercent = 82,
            batteryTempC = mockBattTemp,
            cpuTempC = mockCpuTemp,
            gpuTempC = mockGpuTemp,
            socTempC = mockSocTemp,
            currentFps = mockFps,
            isCharging = !simulatedBypassCharging
        )
    }

    override suspend fun readBypassChargingStatus(): com.example.freqdeck.data.model.BypassChargingStatus {
        return com.example.freqdeck.data.model.BypassChargingStatus(
            isSupported = true,
            isEnabled = simulatedBypassCharging,
            backendLabel = "Mock PMIC",
            message = if (simulatedBypassCharging) "Bypass charging active (mock)" else "Normal charging (mock)"
        )
    }

    override suspend fun setBypassCharging(enabled: Boolean): com.example.freqdeck.data.model.BypassChargingStatus {
        simulatedBypassCharging = enabled
        CommandLogger.log(
            CommandLogEntry(
                profileName = if (enabled) "Bypass Charging ON" else "Bypass Charging OFF",
                commands = listOf(
                    if (enabled) "echo 1 > /sys/class/qcom-battery/restrict_chg; echo 0 > /sys/class/qcom-battery/restrict_cur"
                    else "echo 0 > /sys/class/qcom-battery/restrict_chg"
                ),
                stdout = "[MOCK] Bypass charging ${if (enabled) "enabled" else "disabled"}",
                exitCode = 0,
                durationMs = 5,
                isMock = true
            )
        )
        return readBypassChargingStatus()
    }

    override fun getBackendType(): String = "Mock"

    companion object {
        fun getMockTopology(type: MockTopologyType): DeviceTopology {
            return when (type) {
                MockTopologyType.TWO_CLUSTER -> DeviceTopology(
                    socModel = "Snapdragon 870 (Mock 2-Cluster)",
                    cpuPolicies = listOf(
                        CpuPolicy(
                            policyId = 0,
                            policyName = "policy0",
                            cpus = listOf(0, 1, 2, 3),
                            availableFreqsKhz = listOf(300000L, 576000L, 768000L, 998400L, 1209600L, 1420800L, 1612800L, 1804800L),
                            minFreqKhz = 300000L,
                            maxFreqKhz = 1804800L,
                            rank = 0
                        ),
                        CpuPolicy(
                            policyId = 6,
                            policyName = "policy6",
                            cpus = listOf(4, 5, 6, 7),
                            availableFreqsKhz = listOf(710400L, 940800L, 1171200L, 1344000L, 1612800L, 1843200L, 2112000L, 2419200L, 2841600L, 3187200L),
                            minFreqKhz = 710400L,
                            maxFreqKhz = 3187200L,
                            rank = 1
                        )
                    ),
                    gpuTopology = GpuTopology(
                        availableFreqsHz = listOf(670000000L, 588000000L, 490000000L, 387000000L, 305000000L),
                        minPwrlevel = 0,
                        maxPwrlevel = 4,
                        numPwrlevels = 5
                    ),
                    supportedRefreshRates = listOf(30, 60, 90, 120, 144, 165)
                )
                MockTopologyType.THREE_CLUSTER -> DeviceTopology(
                    socModel = "Snapdragon 8 Gen 2 (Mock 3-Cluster)",
                    cpuPolicies = listOf(
                        CpuPolicy(
                            policyId = 0,
                            policyName = "policy0",
                            cpus = listOf(0, 1, 2),
                            availableFreqsKhz = listOf(300000L, 600000L, 900000L, 1200000L, 1500000L, 1800000L, 2000000L),
                            minFreqKhz = 300000L,
                            maxFreqKhz = 2000000L,
                            rank = 0
                        ),
                        CpuPolicy(
                            policyId = 4,
                            policyName = "policy4",
                            cpus = listOf(3, 4, 5, 6),
                            availableFreqsKhz = listOf(600000L, 1000000L, 1400000L, 1800000L, 2200000L, 2500000L, 2800000L),
                            minFreqKhz = 600000L,
                            maxFreqKhz = 2800000L,
                            rank = 1
                        ),
                        CpuPolicy(
                            policyId = 7,
                            policyName = "policy7",
                            cpus = listOf(7),
                            availableFreqsKhz = listOf(800000L, 1200000L, 1600000L, 2000000L, 2400000L, 2800000L, 3200000L, 3360000L),
                            minFreqKhz = 800000L,
                            maxFreqKhz = 3360000L,
                            rank = 2
                        )
                    ),
                    gpuTopology = GpuTopology(
                        availableFreqsHz = listOf(680000000L, 600000000L, 515000000L, 400000000L, 315000000L, 220000000L),
                        minPwrlevel = 0,
                        maxPwrlevel = 5,
                        numPwrlevels = 6
                    ),
                    supportedRefreshRates = listOf(30, 60, 90, 120, 144, 165),
                    oemThermalCoolingDevices = listOf(
                        com.example.freqdeck.data.model.ThermalCoolingDevice(
                            path = "/sys/class/thermal/cooling_device5",
                            type = "cpu-cluster0",
                            maxState = 27
                        ),
                        com.example.freqdeck.data.model.ThermalCoolingDevice(
                            path = "/sys/class/thermal/cooling_device6",
                            type = "cpu-cluster1",
                            maxState = 28
                        ),
                        com.example.freqdeck.data.model.ThermalCoolingDevice(
                            path = "/sys/class/thermal/cooling_device35",
                            type = "gpu",
                            maxState = 17
                        )
                    )
                )
            }
        }
    }
}
