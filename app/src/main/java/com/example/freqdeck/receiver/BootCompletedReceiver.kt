package com.example.freqdeck.receiver

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.example.freqdeck.MainActivity
import com.example.freqdeck.R
import com.example.freqdeck.data.FreqDeckController
import com.example.freqdeck.service.ClockForgeTileService
import com.example.freqdeck.service.FloatingOverlayService
import com.example.freqdeck.util.OverlayPermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Runs on device boot to:
 * 1. Apply the user's configured startup profile (if enabled), with Toast + Notification feedback.
 * 2. Launch the Floating Profile Switcher overlay button automatically (if enabled & permitted).
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return

        val appContext = context.applicationContext
        val pendingResult = goAsync()

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val controller = FreqDeckController.getInstance(appContext)
                val settings = controller.overlaySettingsRepository.loadSettings()
                if (!settings.applyOnBootEnabled &&
                    !settings.autoStartOverlayOnBoot &&
                    !settings.perAppAutoSwitchEnabled &&
                    !settings.batteryThermalGuardEnabled &&
                    !settings.overrideOemThermalCap
                ) {
                    return@launch
                }

                // Allow OEM boot-time powerhal / thermal init scripts to finish settling
                delay(3000L)

                controller.ensureInitialized()

                if (settings.applyOnBootEnabled) {
                    val profiles = controller.profileRepository.profiles.value
                    val targetProfile = settings.bootProfileId?.let { bootId ->
                        profiles.find { it.id == bootId }
                    } ?: profiles.find { it.isStock } ?: profiles.firstOrNull()

                    if (targetProfile != null) {
                        var result = controller.applyProfile(targetProfile)
                        // Retry once after a short delay if OEM boot daemon briefly overrode a node
                        if (!result.success && result.actualCpuMaxFreqsKhz.isNotEmpty()) {
                            delay(2000L)
                            result = controller.applyProfile(targetProfile)
                        }

                        val detailText = if (result.warnings.isNotEmpty()) {
                            "${result.message}\n${result.warnings.joinToString("\n")}"
                        } else {
                            result.message
                        }
                        val toastSummary = if (result.success) {
                            "FreqDeck: Applied '${targetProfile.name}' on boot"
                        } else {
                            "FreqDeck boot (${targetProfile.name}): ${result.warnings.firstOrNull() ?: result.message}"
                        }

                        withContext(Dispatchers.Main) {
                            Toast.makeText(appContext, toastSummary, Toast.LENGTH_LONG).show()
                        }
                        postBootNotification(
                            context = appContext,
                            title = if (result.success) {
                                "Startup Profile Applied: ${targetProfile.name}"
                            } else {
                                "Startup Profile Warning: ${targetProfile.name}"
                            },
                            body = detailText
                        )
                    }
                }

                var overlayServiceStarted = false
                if (settings.autoStartOverlayOnBoot) {
                    if (OverlayPermissionHelper.canDrawOverlays(appContext)) {
                        controller.overlaySettingsRepository.setOverlayEnabled(true)
                        overlayServiceStarted = runCatching {
                            withContext(Dispatchers.Main) {
                                FloatingOverlayService.start(appContext)
                            }
                            true
                        }.getOrDefault(false)

                        if (!overlayServiceStarted) {
                            postBootNotification(
                                context = appContext,
                                title = "Floating Switcher Blocked on Boot",
                                body = "System prevented background overlay start. Tap to open FreqDeck."
                            )
                        } else if (!settings.applyOnBootEnabled) {
                            withContext(Dispatchers.Main) {
                                Toast.makeText(
                                    appContext,
                                    "FreqDeck: Floating switcher started",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    } else {
                        postBootNotification(
                            context = appContext,
                            title = "Overlay Permission Needed",
                            body = "Grant 'Display over other apps' so FreqDeck can show the floating button on boot."
                        )
                    }
                }

                if (!overlayServiceStarted &&
                    (
                        (settings.perAppAutoSwitchEnabled &&
                            OverlayPermissionHelper.hasUsageStatsPermission(appContext)) ||
                            settings.batteryThermalGuardEnabled ||
                            (settings.overrideOemThermalCap && controller.needsActiveBackgroundService())
                        )
                ) {
                    runCatching {
                        withContext(Dispatchers.Main) {
                            FloatingOverlayService.start(appContext)
                        }
                    }
                }

                ClockForgeTileService.requestTileUpdate(appContext)
            } catch (e: Exception) {
                val errText = "FreqDeck boot task failed: ${e.localizedMessage}"
                withContext(Dispatchers.Main) {
                    Toast.makeText(appContext, errText, Toast.LENGTH_LONG).show()
                }
                postBootNotification(
                    context = appContext,
                    title = "Startup Task Failed",
                    body = errText
                )
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun postBootNotification(context: Context, title: String, body: String) {
        if (!OverlayPermissionHelper.hasNotificationPermission(context)) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val channel = NotificationChannel(
            BOOT_CHANNEL_ID,
            "Startup Profile Status",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Confirms when FreqDeck applies your selected startup profile or overlay on boot"
        }
        manager.createNotificationChannel(channel)

        val openAppIntent = PendingIntent.getActivity(
            context,
            REQ_OPEN_APP,
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, BOOT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qs_freqdeck)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent)
            .build()

        manager.notify(BOOT_NOTIFICATION_ID, notification)
    }

    companion object {
        private const val BOOT_CHANNEL_ID = "freqdeck_boot_status_channel"
        private const val BOOT_NOTIFICATION_ID = 2043
        private const val REQ_OPEN_APP = 3010
    }
}
