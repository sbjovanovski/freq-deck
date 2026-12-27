package com.example.freqdeck

import com.example.freqdeck.data.backend.MockSysfsBackend
import com.example.freqdeck.data.backend.MockTopologyType
import com.example.freqdeck.data.preset.RecommendedPresetGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendedPresetGeneratorTest {

    @Test
    fun generatePresets_createsFivePresetsWithSnappedFrequenciesAndNormalizedRatios() {
        val topology = MockSysfsBackend.getMockTopology(MockTopologyType.THREE_CLUSTER)
        val presets = RecommendedPresetGenerator.generatePresets(topology)

        assertEquals(5, presets.size)

        val ultraLow = presets.find { it.id == "preset_ultra_low" }
        val low = presets.find { it.id == "preset_low" }
        val balanced = presets.find { it.id == "preset_balanced" }
        val performance = presets.find { it.id == "preset_performance" }
        val stock = presets.find { it.id == "preset_stock" }

        assertNotNull(ultraLow)
        assertNotNull(low)
        assertNotNull(balanced)
        assertNotNull(performance)
        assertNotNull(stock)

        assertTrue(stock!!.isStock)

        // Verify per-profile FPS limits (30 / 60 / 90 / 120 / Max)
        assertEquals(30, ultraLow!!.fpsLimit)
        assertEquals(60, low!!.fpsLimit)
        assertEquals(90, balanced!!.fpsLimit)
        assertEquals(120, performance!!.fpsLimit)
        assertEquals(null, stock.fpsLimit)

        // Verify Lock Sysfs Nodes (chmod 444) is enabled by default for all capped presets and off for Stock
        assertTrue(ultraLow.lockSysfsNodes)
        assertTrue(low.lockSysfsNodes)
        assertTrue(balanced.lockSysfsNodes)
        assertTrue(performance.lockSysfsNodes)
        assertEquals(false, stock.lockSysfsNodes)

        // Verify normalizedRatios populated for cluster ranks
        for (preset in presets) {
            for (policy in topology.cpuPolicies) {
                assertTrue(preset.normalizedRatios.containsKey(policy.rank))
            }
        }

        // Verify frequency snapping: snapped freq must be in policy.availableFreqsKhz and <= target
        for (policy in topology.cpuPolicies) {
            val stockMax = stock.cpuMaxFreqsKhz[policy.policyId]
            val ultraLowMax = ultraLow!!.cpuMaxFreqsKhz[policy.policyId]
            val perfMax = performance!!.cpuMaxFreqsKhz[policy.policyId]

            assertNotNull(stockMax)
            assertNotNull(ultraLowMax)
            assertNotNull(perfMax)

            assertTrue(policy.availableFreqsKhz.contains(stockMax))
            assertTrue(policy.availableFreqsKhz.contains(ultraLowMax))
            assertTrue(policy.availableFreqsKhz.contains(perfMax))

            assertTrue(ultraLowMax!! <= perfMax!!)
            assertTrue(perfMax <= stockMax!!)
        }

        // Verify GPU frequency snapping
        for (preset in presets) {
            if (preset.gpuMaxFreqHz != null) {
                assertTrue(topology.gpuTopology.availableFreqsHz.contains(preset.gpuMaxFreqHz))
            }
        }
    }
}
