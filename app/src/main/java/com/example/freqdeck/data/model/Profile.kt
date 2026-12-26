package com.example.freqdeck.data.model

import kotlinx.serialization.Serializable

@Serializable
data class Profile(
    val id: String,
    val name: String,
    val description: String,
    val accentColorHex: String,
    val iconTag: String,
    val cpuMaxFreqsKhz: Map<Int, Long>,
    val cpuMinFreqsKhz: Map<Int, Long> = emptyMap(),
    val gpuMaxFreqHz: Long? = null,
    val fpsLimit: Int? = null,
    val lockSysfsNodes: Boolean = false,
    val isStock: Boolean = false,
    val normalizedRatios: Map<Int, Double> = emptyMap()
)
