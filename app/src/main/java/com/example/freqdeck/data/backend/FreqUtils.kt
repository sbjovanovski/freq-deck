package com.example.freqdeck.data.backend

fun snapFrequency(requested: Long, available: List<Long>): Long {
    if (available.isEmpty()) return requested
    val validSteps = available.filter { it <= requested }
    return if (validSteps.isNotEmpty()) {
        validSteps.maxOrNull() ?: available.minOrNull()!!
    } else {
        available.minOrNull() ?: requested
    }
}
