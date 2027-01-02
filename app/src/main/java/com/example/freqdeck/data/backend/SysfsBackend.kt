package com.example.freqdeck.data.backend

import com.example.freqdeck.data.model.ApplyResult
import com.example.freqdeck.data.model.BypassChargingStatus
import com.example.freqdeck.data.model.DeviceTopology
import com.example.freqdeck.data.model.LiveHardwareState
import com.example.freqdeck.data.model.Profile

interface SysfsBackend {
    suspend fun discoverTopology(): DeviceTopology
    suspend fun applyProfile(
        profile: Profile,
        topology: DeviceTopology,
        overrideOemThermalCap: Boolean = false
    ): ApplyResult
    suspend fun readCurrentState(topology: DeviceTopology): LiveHardwareState
    suspend fun reapplyDisplayRefreshRate(profile: Profile, topology: DeviceTopology) {}
    suspend fun enforceOemThermalOverride(topology: DeviceTopology, lockNodes: Boolean): Boolean = false
    suspend fun restoreOemThermalDefaults(topology: DeviceTopology) {}
    suspend fun readBypassChargingStatus(): BypassChargingStatus = BypassChargingStatus()
    suspend fun setBypassCharging(enabled: Boolean): BypassChargingStatus =
        BypassChargingStatus(isSupported = false, isEnabled = false, message = "Bypass charging unsupported")
    fun getBackendType(): String
}
