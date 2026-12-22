package com.example.freqdeck

import com.example.freqdeck.data.logging.CommandLogger
import com.example.freqdeck.data.model.CommandLogEntry
import com.example.freqdeck.data.model.CpuPolicy
import com.example.freqdeck.data.model.DeviceTopology
import com.example.freqdeck.data.model.GpuTopology
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.util.ShellCommandFormatter
import org.junit.Assert.assertEquals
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
}
