package com.example.freqdeck.util

import java.util.Locale

object FreqFormatter {
    fun formatKhz(khz: Long): String {
        return if (khz >= 1_000_000L) {
            String.format(Locale.US, "%.2f GHz", khz / 1_000_000.0)
        } else {
            "${khz / 1000} MHz"
        }
    }

    fun formatHz(hz: Long): String {
        val khz = hz / 1000
        return formatKhz(khz)
    }
}
