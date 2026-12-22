package com.example.freqdeck.data.model

data class GpuTopology(
    val availableFreqsHz: List<Long>,
    val minPwrlevel: Int,
    val maxPwrlevel: Int,
    val numPwrlevels: Int? = null
)
