package com.example.freqdeck.data.model

import java.util.UUID

data class CommandLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val profileName: String,
    val commands: List<String>,
    val stdout: String = "",
    val stderr: String = "",
    val exitCode: Int = 0,
    val durationMs: Long = 0L,
    val isMock: Boolean = false
)
