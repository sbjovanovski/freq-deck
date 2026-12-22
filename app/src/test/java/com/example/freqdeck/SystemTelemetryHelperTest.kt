package com.example.freqdeck

import com.example.freqdeck.util.SystemTelemetryHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SystemTelemetryHelperTest {

    @Test
    fun computePowerWatts_normalizesMicrovoltsAndMicroamps() {
        // Single-cell 4.0V * 1.5A = 6.0W
        val watts = SystemTelemetryHelper.computePowerWatts(
            voltageRaw = 4_000_000L,
            currentRaw = -1_500_000L
        )
        assertNotNull(watts)
        assertEquals(6.0f, watts!!, 0.01f)
    }

    @Test
    fun computePowerWatts_normalizesDualCellMillivoltsAndMilliamps() {
        // Dual-cell 7.8V (7800mV) * 0.65A (650mA) = 5.07W
        val watts = SystemTelemetryHelper.computePowerWatts(
            voltageRaw = 7800L,
            currentRaw = 650L
        )
        assertNotNull(watts)
        assertEquals(5.07f, watts!!, 0.01f)
    }

    @Test
    fun computePowerWatts_prefersDirectPowerNowInMicrowatts() {
        val watts = SystemTelemetryHelper.computePowerWatts(
            voltageRaw = 3_900_000L,
            currentRaw = 1_000_000L,
            powerNowRaw = 4_550_000L
        )
        assertNotNull(watts)
        assertEquals(4.55f, watts!!, 0.01f)
    }

    @Test
    fun parseProcStatLine_andComputeCpuUsagePercent() {
        val first = SystemTelemetryHelper.parseProcStatLine("cpu  1000 100 500 8000 400 0 0 0 0 0")
        val second = SystemTelemetryHelper.parseProcStatLine("cpu  1300 100 700 8400 500 0 0 0 0 0")
        assertNotNull(first)
        assertNotNull(second)

        // Delta total = 1000, delta idle = 500 -> 50% busy
        val usage = SystemTelemetryHelper.computeCpuUsagePercent(
            prevTotal = first!!.first,
            prevIdle = first.second,
            currTotal = second!!.first,
            currIdle = second.second
        )
        assertEquals(50, usage)
    }

    @Test
    fun normalizeThermalTempC_handlesMillidegreesAndTenths() {
        assertEquals(48.5f, SystemTelemetryHelper.normalizeThermalTempC(48500L)!!, 0.01f)
        assertEquals(36.2f, SystemTelemetryHelper.normalizeThermalTempC(362L)!!, 0.01f)
        assertEquals(42.0f, SystemTelemetryHelper.normalizeThermalTempC(42L)!!, 0.01f)
        assertNull(SystemTelemetryHelper.normalizeThermalTempC(0L))
    }

    @Test
    fun parseMeasuredFps_parsesQualcommSdeAndPlainFormats() {
        assertEquals(
            59.9f,
            SystemTelemetryHelper.parseMeasuredFps("fps: 59.9 duration:1001.2 frame_count:60")!!,
            0.01f
        )
        assertEquals(120.0f, SystemTelemetryHelper.parseMeasuredFps("120.0")!!, 0.01f)
        assertNull(SystemTelemetryHelper.parseMeasuredFps("invalid"))
    }

    @Test
    fun parseSurfaceFlingerFrameCount_parsesHexParcel() {
        assertEquals(
            0x0001a2b3L,
            SystemTelemetryHelper.parseSurfaceFlingerFrameCount("Result: Parcel(0001a2b3 '....')")
        )
        assertNull(
            SystemTelemetryHelper.parseSurfaceFlingerFrameCount(
                "Result: Parcel(Error: 0xffffffffffffffff \"Operation not permitted\")"
            )
        )
    }
}
