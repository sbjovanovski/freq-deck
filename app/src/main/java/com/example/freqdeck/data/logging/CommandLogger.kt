package com.example.freqdeck.data.logging

import com.example.freqdeck.data.model.CommandLogEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object CommandLogger {
    private val _logs = MutableStateFlow<List<CommandLogEntry>>(emptyList())
    val logs: StateFlow<List<CommandLogEntry>> = _logs.asStateFlow()

    fun log(entry: CommandLogEntry) {
        _logs.update { (listOf(entry) + it).take(100) }
    }

    fun logEntry(entry: CommandLogEntry) {
        log(entry)
    }

    fun clear() {
        _logs.value = emptyList()
    }
}
