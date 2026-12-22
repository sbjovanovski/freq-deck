package com.example.freqdeck.data.model

data class ApplyResult(
    val success: Boolean,
    val message: String,
    val actualCpuMaxFreqsKhz: Map<Int, Long>,
    val actualGpuMaxFreqHz: Long?,
    val warnings: List<String> = emptyList()
)
