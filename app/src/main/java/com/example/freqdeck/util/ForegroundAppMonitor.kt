package com.example.freqdeck.util

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context

/**
 * Tracks the currently active foreground application package using [UsageStatsManager].
 * Retains the most recently observed foreground package so continuous sessions inside
 * a full-screen app or game do not lose state between event polling windows.
 */
class ForegroundAppMonitor(private val context: Context) {

    @Volatile
    private var lastKnownPackage: String? = null

    fun getCurrentForegroundPackage(): String? {
        if (!OverlayPermissionHelper.hasUsageStatsPermission(context)) {
            return null
        }

        val usageStatsManager =
            context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return lastKnownPackage

        val now = System.currentTimeMillis()
        val events = runCatching {
            usageStatsManager.queryEvents(now - EVENT_WINDOW_MS, now)
        }.getOrNull()

        var latestResumedPkg: String? = null
        var latestEventTime = 0L

        if (events != null) {
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED &&
                    event.timeStamp >= latestEventTime &&
                    !event.packageName.isNullOrBlank()
                ) {
                    latestEventTime = event.timeStamp
                    latestResumedPkg = event.packageName
                }
            }
        }

        if (latestResumedPkg != null) {
            lastKnownPackage = latestResumedPkg
            return latestResumedPkg
        }

        if (lastKnownPackage != null) {
            return lastKnownPackage
        }

        val stats = runCatching {
            usageStatsManager.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                now - FALLBACK_STATS_WINDOW_MS,
                now
            )
        }.getOrNull()

        val recentPkg = stats
            ?.filter { it.lastTimeUsed > 0L && !it.packageName.isNullOrBlank() }
            ?.maxByOrNull { it.lastTimeUsed }
            ?.packageName

        if (recentPkg != null) {
            lastKnownPackage = recentPkg
        }
        return lastKnownPackage
    }

    fun reset() {
        lastKnownPackage = null
    }

    companion object {
        private const val EVENT_WINDOW_MS = 15_000L
        private const val FALLBACK_STATS_WINDOW_MS = 300_000L
    }
}
