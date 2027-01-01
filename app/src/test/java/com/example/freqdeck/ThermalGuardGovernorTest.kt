package com.example.freqdeck

import com.example.freqdeck.data.backend.MockSysfsBackend
import com.example.freqdeck.data.backend.MockTopologyType
import com.example.freqdeck.data.preset.RecommendedPresetGenerator
import com.example.freqdeck.util.ThermalGuardGovernor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalGuardGovernorTest {

    private val topology = MockSysfsBackend.getMockTopology(MockTopologyType.THREE_CLUSTER)
    private val presets = RecommendedPresetGenerator.generatePresets(topology)
    private val stockProfile = presets.first { it.isStock }
    private val balancedProfile = presets.first { it.id == "preset_balanced" } // 90 FPS

    @Test
    fun belowEarlyBrake_staysAtLevelZero() {
        val gov = ThermalGuardGovernor()
        val d = gov.evaluate(
            batteryTempC = 38.5f,
            targetTempC = 40.0f,
            nowMs = 1_000L,
            baseProfile = stockProfile,
            topology = topology
        )
        assertFalse(d.levelChanged)
        assertEquals(0, d.newLevel)
        assertEquals("Nominal", d.status.stageLabel)
        assertEquals(100, d.status.clockScalePercent)
        assertNull(d.status.activeFpsCap)
    }

    @Test
    fun earlyGentleBraking_trimsClocksBeforeFps() {
        val gov = ThermalGuardGovernor()
        // At 39.2°C (approaching 40°C target): early brake -> level 1 (90% clocks, no FPS drop yet)
        val d1 = gov.evaluate(39.2f, 40.0f, 10_000L, stockProfile, topology)
        assertTrue(d1.levelChanged)
        assertEquals(1, d1.newLevel)
        assertEquals("Early Brake", d1.status.stageLabel)
        assertEquals(90, d1.status.clockScalePercent)
        assertNull(d1.status.activeFpsCap)

        // Still rising at 39.5°C after cooldown -> level 2 (80% clocks, still no FPS drop)
        val d2 = gov.evaluate(39.5f, 40.0f, 16_000L, stockProfile, topology)
        assertTrue(d2.levelChanged)
        assertEquals(2, d2.newLevel)
        assertEquals(80, d2.status.clockScalePercent)
        assertNull(d2.status.activeFpsCap)

        // Hitting active cap at 39.9°C after FPS cooldown -> level 3 (68% clocks + first FPS step down)
        val d3 = gov.evaluate(39.9f, 40.0f, 25_000L, stockProfile, topology)
        assertTrue(d3.levelChanged)
        assertEquals(3, d3.newLevel)
        assertEquals(68, d3.status.clockScalePercent)
        assertEquals(144, d3.status.activeFpsCap) // 165 -> 144 (1 tier below max)
    }

    @Test
    fun coolingTo39And38_automaticallyRecoversFpsAndClocksBackToFullStock() {
        val gov = ThermalGuardGovernor()
        // Push up to level 4 via emergency overshoots
        gov.evaluate(41.2f, 40.0f, 10_000L, stockProfile, topology) // -> level 2
        val d4 = gov.evaluate(41.3f, 40.0f, 15_000L, stockProfile, topology) // -> level 4 (FPS capped)
        assertEquals(4, d4.newLevel)
        assertNotNull(d4.status.activeFpsCap)

        // Battery cools to 39.3°C (partial recovery <= 39.5°C): starts recovery hold, then steps 4 -> 3 -> 2
        gov.evaluate(39.3f, 40.0f, 20_000L, stockProfile, topology) // starts cool timer
        val r3 = gov.evaluate(39.2f, 40.0f, 26_000L, stockProfile, topology) // 4 -> 3
        assertTrue(r3.levelChanged)
        assertEquals(3, r3.newLevel)

        val r2 = gov.evaluate(39.1f, 40.0f, 32_000L, stockProfile, topology) // 3 -> 2 (full FPS restored!)
        assertTrue(r2.levelChanged)
        assertEquals(2, r2.newLevel)
        assertNull(r2.status.activeFpsCap)

        // Battery cools to 38.8°C (<= 39.0°C full recovery zone): recovers 2 -> 1 -> 0 (100% Stock!)
        val r1 = gov.evaluate(38.8f, 40.0f, 38_000L, stockProfile, topology) // 2 -> 1
        assertTrue(r1.levelChanged)
        assertEquals(1, r1.newLevel)

        val r0 = gov.evaluate(38.4f, 40.0f, 44_000L, stockProfile, topology) // 1 -> 0
        assertTrue(r0.levelChanged)
        assertEquals(0, r0.newLevel)
        assertEquals(100, r0.status.clockScalePercent)
        assertNull(r0.status.activeFpsCap)
    }

    @Test
    fun effectiveProfile_neverExceedsBaseProfileAndSupportsCustomTargetTemp() {
        val gov = ThermalGuardGovernor()
        // Custom 36°C target -> 35.2°C triggers early brake
        val d = gov.evaluate(35.2f, 36.0f, 10_000L, balancedProfile, topology)
        assertTrue(d.levelChanged)
        assertEquals(1, d.newLevel)

        // Build effective profile at level 4 on top of Balanced (90 FPS)
        val throttled = gov.buildEffectiveProfile(balancedProfile, topology, level = 4)
        assertFalse(throttled.isStock)
        assertTrue(throttled.lockSysfsNodes)

        // Every CPU cluster max <= Balanced's CPU cluster max
        for (policy in topology.cpuPolicies) {
            val baseMax = balancedProfile.cpuMaxFreqsKhz[policy.policyId]!!
            val throttledMax = throttled.cpuMaxFreqsKhz[policy.policyId]!!
            assertTrue("Expected $throttledMax <= $baseMax", throttledMax <= baseMax)
            assertTrue(throttledMax in policy.availableFreqsKhz)
        }

        // GPU max <= Balanced's GPU max
        assertNotNull(throttled.gpuMaxFreqHz)
        assertTrue(throttled.gpuMaxFreqHz!! <= balancedProfile.gpuMaxFreqHz!!)

        // FPS limit stepped strictly down from Balanced's 90 FPS (90 -> 30 at 2 tiers down: [30, 60, 90])
        assertNotNull(throttled.fpsLimit)
        assertTrue(throttled.fpsLimit!! < balancedProfile.fpsLimit!!)
        assertEquals(30, throttled.fpsLimit)
    }
}
