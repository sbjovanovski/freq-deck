package com.example.freqdeck.util

import android.Manifest
import android.app.AppOpsManager
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.example.freqdeck.R
import com.example.freqdeck.service.ClockForgeTileService

data class InstalledAppInfo(
    val packageName: String,
    val label: String
)

data class OverlayPermissionStatus(
    val canDrawOverlays: Boolean,
    val hasUsageStats: Boolean,
    val hasNotificationPermission: Boolean
)

object OverlayPermissionHelper {

    fun checkAllPermissions(context: Context): OverlayPermissionStatus {
        return OverlayPermissionStatus(
            canDrawOverlays = canDrawOverlays(context),
            hasUsageStats = hasUsageStatsPermission(context),
            hasNotificationPermission = hasNotificationPermission(context)
        )
    }

    fun canDrawOverlays(context: Context): Boolean {
        return Settings.canDrawOverlays(context)
    }

    fun hasUsageStatsPermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun createOverlayPermissionIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            "package:${context.packageName}".toUri()
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun createUsageStatsPermissionIntent(context: Context): Intent {
        val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            data = "package:${context.packageName}".toUri()
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (intent.resolveActivity(context.packageManager) != null) {
            intent
        } else {
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun canRequestAddQuickSettingsTile(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    }

    fun requestAddQuickSettingsTile(context: Context, onResult: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            onResult("Add the FreqDeck tile manually from your Quick Settings panel.")
            return
        }

        val statusBarManager = context.getSystemService(StatusBarManager::class.java)
        if (statusBarManager == null) {
            onResult("Quick Settings manager unavailable on this device.")
            return
        }

        statusBarManager.requestAddTileService(
            ComponentName(context, ClockForgeTileService::class.java),
            context.getString(R.string.qs_tile_label),
            Icon.createWithResource(context, R.drawable.ic_qs_freqdeck),
            context.mainExecutor
        ) { resultCode ->
            val msg = when (resultCode) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                    "FreqDeck Quick Settings tile added"
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                    "FreqDeck tile is already in Quick Settings"
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED ->
                    "Quick Settings tile request dismissed"
                else -> "Quick Settings tile status updated"
            }
            onResult(msg)
        }
    }

    fun loadLaunchableApps(context: Context): List<InstalledAppInfo> {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val activities = pm.queryIntentActivities(launcherIntent, 0)
        val seenPackages = HashSet<String>()
        val result = ArrayList<InstalledAppInfo>()

        for (resolveInfo in activities) {
            val pkg = resolveInfo.activityInfo?.packageName ?: continue
            if (pkg == context.packageName || !seenPackages.add(pkg)) continue
            val label = resolveInfo.loadLabel(pm).toString().takeIf { it.isNotBlank() } ?: pkg
            result.add(InstalledAppInfo(packageName = pkg, label = label))
        }

        return result.sortedBy { it.label.lowercase() }
    }
}
