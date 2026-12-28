package com.example.freqdeck.data.backend

import com.example.freqdeck.data.model.ApplyResult
import com.example.freqdeck.data.model.DeviceTopology
import com.example.freqdeck.data.model.LiveHardwareState
import com.example.freqdeck.data.model.Profile

interface SysfsBackend {
    suspend fun discoverTopology(): DeviceTopology
    suspend fun applyProfile(profile: Profile, topology: DeviceTopology): ApplyResult
    suspend fun readCurrentState(topology: DeviceTopology): LiveHardwareState
    suspend fun reapplyDisplayRefreshRate(profile: Profile, topology: DeviceTopology) {}
    fun getBackendType(): String
}
