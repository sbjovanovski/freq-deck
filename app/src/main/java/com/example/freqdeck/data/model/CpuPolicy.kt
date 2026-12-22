package com.example.freqdeck.data.model

data class CpuPolicy(
    val policyId: Int,
    val policyName: String,
    val cpus: List<Int>,
    val availableFreqsKhz: List<Long>,
    val minFreqKhz: Long,
    val maxFreqKhz: Long,
    val rank: Int
)
