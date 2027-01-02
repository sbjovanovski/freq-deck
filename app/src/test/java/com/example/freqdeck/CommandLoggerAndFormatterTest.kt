package com.example.freqdeck

import com.example.freqdeck.data.logging.CommandLogger
import com.example.freqdeck.data.model.CommandLogEntry
import com.example.freqdeck.data.model.CpuPolicy
import com.example.freqdeck.data.model.DeviceTopology
import com.example.freqdeck.data.model.GpuTopology
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.util.ShellCommandFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CommandLoggerAndFormatterTest {

    @Before
    fun setup() {
        CommandLogger.clear()
    }

    @Test
    fun commandLogger_keepsMax100EntriesNewestFirst() {
        for (i in 1..120) {
            CommandLogger.log(
                CommandLogEntry(
                    profileName = "Profile $i",
                    commands = listOf("echo $i")
                )
            )
        }

        val logs = CommandLogger.logs.value
        assertEquals(100, logs.size)
        assertEquals("Profile 120", logs.first().profileName)
        assertEquals("Profile 21", logs.last().profileName)

        CommandLogger.clear()
        assertTrue(CommandLogger.logs.value.isEmpty())
    }

    @Test
    fun shellCommandFormatter_toTermuxOneShot_wrapsCorrectly() {
        val cmds = listOf(
            "[ -e /sys/node ] && echo \"100\" > /sys/node",
            "chmod 444 /sys/node"
        )
        val termuxStr = ShellCommandFormatter.toTermuxOneShot(cmds)
        assertEquals(
            "su -c '[ -e /sys/node ] && echo \"100\" > /sys/node; chmod 444 /sys/node'",
            termuxStr
        )
    }

    @Test
    fun shellCommandFormatter_toTermuxOneShot_escapesSingleQuotes() {
        val cmds = listOf("echo 'hello'")
        val termuxStr = ShellCommandFormatter.toTermuxOneShot(cmds)
        assertEquals("""su -c 'echo '\''hello'\'''""", termuxStr)
    }

    @Test
    fun shellCommandFormatter_toStandaloneScript_containsHeaderAndReadback() {
        val cmds = listOf("echo 1804800 > /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq")
        val script = ShellCommandFormatter.toStandaloneScript(cmds, "Performance")

        assertTrue(script.startsWith("#!/system/bin/sh"))
        assertTrue(script.contains("Profile: Performance"))
        assertTrue(script.contains("echo 1804800 > /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq"))
        assertTrue(script.contains("Live Readback Verification"))
    }

    @Test
    fun shellCommandFormatter_generateCommandsForProfile_buildsSysfsCommands() {
        val topology = DeviceTopology(
            cpuPolicies = listOf(
                CpuPolicy(
                    policyId = 0,
                    policyName = "policy0",
                    cpus = listOf(0, 1, 2, 3),
                    availableFreqsKhz = listOf(300000L, 1000000L, 1800000L),
                    minFreqKhz = 300000L,
                    maxFreqKhz = 1800000L,
                    rank = 0
                )
            ),
            gpuTopology = GpuTopology(
                availableFreqsHz = listOf(800000000L, 600000000L, 300000000L),
                minPwrlevel = 0,
                maxPwrlevel = 2,
                numPwrlevels = 3
            ),
            socModel = "TestSoC"
        )

        val profile = Profile(
            id = "test-id",
            name = "Test Profile",
            description = "Test Description",
            accentColorHex = "#FF0000",
            iconTag = "speed",
            cpuMaxFreqsKhz = mapOf(0 to 1000000L),
            gpuMaxFreqHz = 600000000L,
            lockSysfsNodes = true
        )

        val commands = ShellCommandFormatter.generateCommandsForProfile(profile, topology)

        assertTrue(commands.any { it.contains("msm_performance") })
        assertTrue(commands.any { it.contains("echo \"1000000\" > /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq") })
        assertTrue(commands.any { it.contains("chmod 444 /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq") })
        assertTrue(commands.any { it.contains("echo \"600000000\" > /sys/class/kgsl/kgsl-3d0/max_gpuclk") })
        // On Qualcomm Adreno KGSL: min_pwrlevel = floor index (2 for 300MHz), max_pwrlevel = ceiling index (1 for 600MHz)
        assertTrue(commands.any { it.contains("echo \"2\" > /sys/class/kgsl/kgsl-3d0/min_pwrlevel") })
        assertTrue(commands.any { it.contains("echo \"1\" > /sys/class/kgsl/kgsl-3d0/max_pwrlevel") })
    }

    @Test
    fun shellCommandFormatter_resolvePanelRefreshRate_andGenerateFpsCommands() {
        val supported = listOf(30, 60, 90, 120, 144, 165)

        // 30/60/90/120 -> exact native panel rates; null (Stock) -> 165Hz max
        assertEquals(30, ShellCommandFormatter.resolvePanelRefreshRate(30, supported))
        assertEquals(60, ShellCommandFormatter.resolvePanelRefreshRate(60, supported))
        assertEquals(90, ShellCommandFormatter.resolvePanelRefreshRate(90, supported))
        assertEquals(120, ShellCommandFormatter.resolvePanelRefreshRate(120, supported))
        assertEquals(165, ShellCommandFormatter.resolvePanelRefreshRate(null, supported))

        val topology = DeviceTopology(
            cpuPolicies = emptyList(),
            gpuTopology = GpuTopology(emptyList(), 0, 0),
            socModel = "SM8850P",
            supportedRefreshRates = supported,
            displayModeIdsByRefreshRate = mapOf(120 to 0, 165 to 1, 144 to 2, 90 to 3, 60 to 4, 30 to 5)
        )

        val ultraLow = Profile(
            id = "preset_ultra_low",
            name = "Ultra Low",
            description = "30 FPS",
            accentColorHex = "#4CAF50",
            iconTag = "battery_saver",
            cpuMaxFreqsKhz = emptyMap(),
            fpsLimit = 30
        )
        val cmds30 = ShellCommandFormatter.generateCommandsForProfile(
            profile = ultraLow,
            topology = topology,
            fpsOverridePackages = setOf("com.example.game")
        )
        assertTrue(cmds30.any { it.contains("settings put system key_all_rates 165.0") })
        assertTrue(cmds30.any { it.contains("settings put system peak_refresh_rate 30.0") })
        assertTrue(cmds30.any { it.contains("settings put system min_refresh_rate 30.0") })
        assertTrue(cmds30.any { it.contains("service call SurfaceFlinger 1035 i32 5") })
        assertTrue(cmds30.any { it.contains("cmd game set --fps 30 com.example.game") })

        val stock = Profile(
            id = "preset_stock",
            name = "Stock",
            description = "Max FPS",
            accentColorHex = "#9C27B0",
            iconTag = "restore",
            cpuMaxFreqsKhz = emptyMap(),
            fpsLimit = null,
            isStock = true
        )
        val cmdsStock = ShellCommandFormatter.generateCommandsForProfile(
            profile = stock,
            topology = topology,
            fpsOverridePackages = setOf("com.example.game")
        )
        assertTrue(cmdsStock.any { it.contains("settings put system key_all_rates 165.0") })
        assertTrue(cmdsStock.any { it.contains("settings put system peak_refresh_rate 165.0") })
        assertTrue(cmdsStock.any { it.contains("settings put system min_refresh_rate 165.0") })
        assertTrue(cmdsStock.any { it.contains("service call SurfaceFlinger 1035 i32 -1") })
        assertTrue(cmdsStock.any { it.contains("cmd game set --fps 0 com.example.game") })
    }

    @Test
    fun shellCommandFormatter_oemThermalOverride_clearsUserspaceCdevsAndNeverTouchesKernelDieSafety() {
        val topology = DeviceTopology(
            cpuPolicies = listOf(
                CpuPolicy(0, "policy0", listOf(0, 1), listOf(384000L, 1996800L, 3628800L), 384000L, 3628800L, 0),
                CpuPolicy(6, "policy6", listOf(6, 7), listOf(768000L, 2880000L, 3800000L), 768000L, 3800000L, 1)
            ),
            gpuTopology = GpuTopology(
                availableFreqsHz = listOf(1100000000L, 900000000L, 600000000L),
                minPwrlevel = 0,
                maxPwrlevel = 2,
                numPwrlevels = 3
            ),
            socModel = "SM8850P",
            oemThermalCoolingDevices = listOf(
                com.example.freqdeck.data.model.ThermalCoolingDevice("/sys/class/thermal/cooling_device5", "cpu-cluster0", 27),
                com.example.freqdeck.data.model.ThermalCoolingDevice("/sys/class/thermal/cooling_device6", "cpu-cluster1", 28),
                com.example.freqdeck.data.model.ThermalCoolingDevice("/sys/class/thermal/cooling_device35", "gpu", 17)
            ),
            kernelThermalCoolingDevices = listOf(
                com.example.freqdeck.data.model.ThermalCoolingDevice("/sys/class/thermal/cooling_device0", "cpufreq-cpu0", 27),
                com.example.freqdeck.data.model.ThermalCoolingDevice("/sys/class/thermal/cooling_device1", "cpufreq-cpu6", 28),
                com.example.freqdeck.data.model.ThermalCoolingDevice("/sys/class/thermal/cooling_device34", "kgsl", 17)
            )
        )

        val perfProfile = Profile(
            id = "preset_performance",
            name = "Performance",
            description = "High clocks",
            accentColorHex = "#FF9800",
            iconTag = "speed",
            cpuMaxFreqsKhz = mapOf(0 to 3628800L, 6 to 3800000L),
            gpuMaxFreqHz = 1100000000L,
            lockSysfsNodes = true,
            isStock = false
        )

        // When overrideOemThermalCap = true, OEM cooling devices are cleared BEFORE writing CPU clocks
        val overrideCmds = ShellCommandFormatter.generateCommandsForProfile(
            profile = perfProfile,
            topology = topology,
            overrideOemThermalCap = true
        )
        val clearCdev6Idx = overrideCmds.indexOfFirst {
            it.contains("echo \"0\" > /sys/class/thermal/cooling_device6/cur_state")
        }
        val writePolicy6Idx = overrideCmds.indexOfFirst {
            it.contains("echo \"3800000\" > /sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq")
        }
        assertTrue(clearCdev6Idx >= 0)
        assertTrue(writePolicy6Idx > clearCdev6Idx)
        assertTrue(overrideCmds.any { it.contains("chmod 444 /sys/class/thermal/cooling_device5/cur_state") })
        assertTrue(overrideCmds.any { it.contains("chmod 444 /sys/class/thermal/cooling_device35/cur_state") })
        assertTrue(overrideCmds.any { it.contains("echo \"0\" > /sys/class/kgsl/kgsl-3d0/thermal_pwrlevel") })
        assertTrue(overrideCmds.any { it.contains("chmod 444 /sys/class/kgsl/kgsl-3d0/thermal_pwrlevel") })

        // Kernel die-safety cooling devices must NEVER be written or chmodded
        assertFalse(overrideCmds.any { it.contains("cooling_device0") })
        assertFalse(overrideCmds.any { it.contains("cooling_device1") })
        assertFalse(overrideCmds.any { it.contains("cooling_device34") })

        // When overrideOemThermalCap = false, OEM cdevs are restored to 644 (not zeroed/locked),
        // while stale GPU thermal_pwrlevel is still cleared with 644 (unlocked)
        val normalCmds = ShellCommandFormatter.generateCommandsForProfile(
            profile = perfProfile,
            topology = topology,
            overrideOemThermalCap = false
        )
        assertTrue(normalCmds.any { it.contains("chmod 644 /sys/class/thermal/cooling_device6/cur_state") })
        assertFalse(normalCmds.any { it.contains("echo \"0\" > /sys/class/thermal/cooling_device6/cur_state") })
        assertFalse(normalCmds.any { it.contains("chmod 444 /sys/class/thermal/cooling_device6/cur_state") })
        assertTrue(normalCmds.any { it.contains("echo \"0\" > /sys/class/kgsl/kgsl-3d0/thermal_pwrlevel") })
        assertFalse(normalCmds.any { it.contains("chmod 444 /sys/class/kgsl/kgsl-3d0/thermal_pwrlevel") })
    }
}
