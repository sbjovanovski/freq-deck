package com.example.freqdeck.service

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import com.example.freqdeck.MainActivity
import com.example.freqdeck.R
import com.example.freqdeck.data.FreqDeckController
import com.example.freqdeck.data.model.HudLayoutMode
import com.example.freqdeck.data.model.LiveHardwareState
import com.example.freqdeck.data.model.OverlaySettings
import com.example.freqdeck.data.model.OverlayTapAction
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.ui.picker.ProfilePickerActivity
import com.example.freqdeck.util.ForegroundAppMonitor
import com.example.freqdeck.util.FreqFormatter
import com.example.freqdeck.util.OverlayPermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Foreground service hosting:
 * 1. The translucent, draggable floating profile switcher bubble.
 * 2. The optional real-time floating Performance HUD (CPU/GPU/RAM/Power/Temp).
 */
class FloatingOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var controller: FreqDeckController
    private lateinit var windowManager: WindowManager
    private lateinit var foregroundAppMonitor: ForegroundAppMonitor

    // Floating switcher bubble views
    private var bubbleContainer: FrameLayout? = null
    private var bubbleIcon: ImageView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var snapAnimator: ValueAnimator? = null

    // Floating Performance HUD views
    private var hudContainer: LinearLayout? = null
    private var hudParams: WindowManager.LayoutParams? = null
    private var hudLayoutModeAttached: HudLayoutMode = HudLayoutMode.VERTICAL
    private var lastHudMeasuredWidth: Int = 0
    private var hudProfileText: TextView? = null
    private var hudPowerText: TextView? = null
    private var hudFpsText: TextView? = null
    private var hudBattSocText: TextView? = null
    private var hudCpuText: TextView? = null
    private var hudGpuText: TextView? = null
    private var hudRamText: TextView? = null
    private var hudHorizontalText: TextView? = null

    private var stateObserverJob: Job? = null
    private var foregroundFilterJob: Job? = null
    private var perAppWatcherJob: Job? = null
    private var thermalGuardJob: Job? = null
    private var oemThermalOverrideJob: Job? = null
    private var hudPollingJob: Job? = null

    private var currentSettings: OverlaySettings = OverlaySettings()
    private var currentActiveProfile: Profile? = null
    private var currentLiveState: LiveHardwareState? = null
    private var currentThermalStatus: com.example.freqdeck.data.model.ThermalGuardStatus =
        com.example.freqdeck.data.model.ThermalGuardStatus()
    private var currentBypassStatus: com.example.freqdeck.data.model.BypassChargingStatus =
        com.example.freqdeck.data.model.BypassChargingStatus()
    private var isManagedAppVisible: Boolean = true
    private var lastObservedPerAppPackage: String? = null
    private var wasInMappedApp: Boolean = false

    override fun onCreate() {
        super.onCreate()
        controller = FreqDeckController.getInstance(applicationContext)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        foregroundAppMonitor = ForegroundAppMonitor(applicationContext)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                controller.overlaySettingsRepository.setOverlayEnabled(false)
                controller.overlaySettingsRepository.setHudEnabled(false)
                controller.overlaySettingsRepository.setPerAppAutoSwitchEnabled(false)
                controller.overlaySettingsRepository.setBatteryThermalGuardEnabled(false)
                controller.overlaySettingsRepository.setOverrideOemThermalCap(false)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CYCLE_NEXT -> {
                triggerProfileCycle()
                return START_STICKY
            }
        }

        val settings = controller.overlaySettings.value
        val needsOverlayWindow = settings.overlayEnabled || settings.hudEnabled
        if (needsOverlayWindow && !OverlayPermissionHelper.canDrawOverlays(this)) {
            controller.overlaySettingsRepository.setOverlayEnabled(false)
            controller.overlaySettingsRepository.setHudEnabled(false)
            if (!controller.needsActiveBackgroundService()) {
                Toast.makeText(
                    applicationContext,
                    "Overlay permission required for floating switcher / HUD",
                    Toast.LENGTH_SHORT
                ).show()
                stopSelf()
                return START_NOT_STICKY
            }
        }

        if (!controller.needsActiveBackgroundService()) {
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundNotification()
        _isRunning.value = true

        if (stateObserverJob == null) {
            observeControllerState()
            serviceScope.launch {
                runCatching { controller.ensureInitialized() }
            }
        }

        syncOverlaysForSettings(
            controller.overlaySettings.value,
            controller.activeProfile.value,
            controller.liveState.value
        )
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val (screenW, screenH) = getScreenDimensionsPx()

        bubbleParams?.let { params ->
            bubbleContainer?.let { bubble ->
                val bubbleSizePx = dpToPx(currentSettings.bubbleSizeDp)
                val marginPx = dpToPx(EDGE_MARGIN_DP)
                params.x = if (currentSettings.edgeSnapEnabled) {
                    val centerX = params.x + bubbleSizePx / 2
                    if (centerX < screenW / 2) marginPx else (screenW - bubbleSizePx - marginPx).coerceAtLeast(0)
                } else {
                    params.x.coerceIn(0, (screenW - bubbleSizePx).coerceAtLeast(0))
                }
                params.y = params.y.coerceIn(
                    dpToPx(TOP_SAFE_MARGIN_DP),
                    (screenH - bubbleSizePx - dpToPx(BOTTOM_SAFE_MARGIN_DP)).coerceAtLeast(dpToPx(TOP_SAFE_MARGIN_DP))
                )
                runCatching { windowManager.updateViewLayout(bubble, params) }
            }
        }

        hudParams?.let { params ->
            hudContainer?.let { hud ->
                lastHudMeasuredWidth = 0
                val estW = hud.width.takeIf { it > 0 } ?: dpToPx(HUD_MIN_WIDTH_DP)
                val estH = hud.height.takeIf { it > 0 } ?: dpToPx(48)
                params.x = params.x.coerceIn(0, (screenW - estW).coerceAtLeast(0))
                params.y = params.y.coerceIn(0, (screenH - estH).coerceAtLeast(0))
                runCatching { windowManager.updateViewLayout(hud, params) }
                if (hudLayoutModeAttached == HudLayoutMode.HORIZONTAL) {
                    applyHudAppearanceAndData(currentSettings, currentActiveProfile, currentLiveState, updateFlags = false)
                }
            }
        }
    }

    override fun onDestroy() {
        _isRunning.value = false
        _isBubbleRunning.value = false
        _isHudRunning.value = false
        foregroundFilterJob?.cancel()
        perAppWatcherJob?.cancel()
        thermalGuardJob?.cancel()
        oemThermalOverrideJob?.cancel()
        hudPollingJob?.cancel()
        snapAnimator?.cancel()
        detachBubble()
        detachHud()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundNotification() {
        val notification = buildNotification(controller.activeProfile.value, controller.overlaySettings.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.overlay_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.overlay_channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(activeProfile: Profile?, settings: OverlaySettings): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            REQ_OPEN_APP,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val switchProfileIntent = PendingIntent.getActivity(
            this,
            REQ_SWITCH_PROFILE,
            ProfilePickerActivity.createLaunchIntent(this),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this,
            REQ_STOP_SERVICE,
            Intent(this, FloatingOverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val activeFeatures = buildList {
            if (settings.overlayEnabled) add("Bubble")
            if (settings.hudEnabled) add("HUD")
            if (settings.perAppAutoSwitchEnabled) add("Auto-Profile")
            if (settings.batteryThermalGuardEnabled) add("Thermal ≤${settings.maxBatteryTempC.toInt()}°C")
            if (settings.overrideOemThermalCap) add("OEM Uncap")
            if (currentBypassStatus.isEnabled) add("Bypass")
        }.joinToString(" + ").ifEmpty { "Overlay" }

        val profileLabel = activeProfile?.name ?: "No active profile"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qs_freqdeck)
            .setContentTitle(getString(R.string.overlay_notification_title))
            .setContentText("$profileLabel • $activeFeatures")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openAppIntent)
            .addAction(
                R.drawable.ic_qs_freqdeck,
                getString(R.string.overlay_action_switch),
                switchProfileIntent
            )
            .addAction(
                0,
                getString(R.string.overlay_action_stop),
                stopIntent
            )
            .build()
    }

    private fun updateNotification() {
        if (!OverlayPermissionHelper.hasNotificationPermission(this)) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(currentActiveProfile, currentSettings))
    }

    private fun observeControllerState() {
        stateObserverJob?.cancel()
        stateObserverJob = serviceScope.launch {
            combine(
                controller.overlaySettings,
                controller.activeProfile,
                controller.liveState,
                controller.thermalGuardStatus,
                controller.bypassChargingStatus
            ) { settings, activeProfile, liveState, thermalStatus, bypassStatus ->
                currentThermalStatus = thermalStatus
                currentBypassStatus = bypassStatus
                Triple(settings, activeProfile, liveState)
            }.collect { (settings, activeProfile, liveState) ->
                if (!controller.needsActiveBackgroundService()) {
                    stopSelf()
                    return@collect
                }
                syncOverlaysForSettings(settings, activeProfile, liveState)
            }
        }
    }

    private fun syncOverlaysForSettings(
        settings: OverlaySettings,
        activeProfile: Profile?,
        liveState: LiveHardwareState?
    ) {
        val prevSettings = currentSettings
        val sizeChanged = settings.bubbleSizeDp != prevSettings.bubbleSizeDp
        val filterChanged =
            settings.onlyShowInManagedApps != prevSettings.onlyShowInManagedApps ||
                settings.managedAppPackages != prevSettings.managedAppPackages
        val perAppChanged =
            settings.perAppAutoSwitchEnabled != prevSettings.perAppAutoSwitchEnabled ||
                settings.perAppProfileRules != prevSettings.perAppProfileRules ||
                settings.perAppDefaultProfileId != prevSettings.perAppDefaultProfileId
        val touchThroughChanged = settings.hudTouchThrough != prevSettings.hudTouchThrough

        currentSettings = settings
        currentActiveProfile = activeProfile
        currentLiveState = liveState

        // Manage Bubble attachment
        if (settings.overlayEnabled) {
            if (bubbleContainer == null) {
                createAndAttachBubble()
            } else {
                applyBubbleAppearance(settings, activeProfile, resizeWindow = sizeChanged)
            }
        } else if (bubbleContainer != null) {
            detachBubble()
        }

        // Manage Performance HUD attachment (re-attach when switching Vertical <-> Horizontal layout)
        if (settings.hudEnabled) {
            if (hudContainer == null) {
                createAndAttachHud()
            } else if (settings.hudLayoutMode != hudLayoutModeAttached) {
                detachHud()
                createAndAttachHud()
            } else {
                applyHudAppearanceAndData(settings, activeProfile, liveState, updateFlags = touchThroughChanged)
            }
            ensureHudPollingRunning()
        } else {
            hudPollingJob?.cancel()
            hudPollingJob = null
            if (hudContainer != null) {
                detachHud()
            }
        }

        _isBubbleRunning.value = bubbleContainer != null
        _isHudRunning.value = hudContainer != null

        updateNotification()

        if (filterChanged || foregroundFilterJob == null) {
            syncForegroundFilterLoop(settings)
        } else {
            applyManagedVisibility()
        }

        if (perAppChanged || (settings.perAppAutoSwitchEnabled && perAppWatcherJob == null)) {
            syncPerAppWatcherLoop(settings)
        }

        if (settings.batteryThermalGuardEnabled) {
            ensureThermalGuardLoopRunning()
        } else {
            thermalGuardJob?.cancel()
            thermalGuardJob = null
        }

        if (settings.overrideOemThermalCap) {
            ensureOemThermalOverrideLoopRunning()
        } else {
            oemThermalOverrideJob?.cancel()
            oemThermalOverrideJob = null
        }
    }

    private fun ensureThermalGuardLoopRunning() {
        if (thermalGuardJob?.isActive == true) return
        thermalGuardJob = serviceScope.launch {
            while (isActive && currentSettings.batteryThermalGuardEnabled) {
                runCatching { controller.evaluateThermalGuardTick() }
                delay(THERMAL_GUARD_POLL_INTERVAL_MS)
            }
        }
    }

    private fun ensureOemThermalOverrideLoopRunning() {
        if (oemThermalOverrideJob?.isActive == true) return
        oemThermalOverrideJob = serviceScope.launch {
            while (isActive && currentSettings.overrideOemThermalCap) {
                runCatching { controller.enforceOemThermalOverrideTick() }
                delay(THERMAL_GUARD_POLL_INTERVAL_MS)
            }
        }
    }

    private fun syncPerAppWatcherLoop(settings: OverlaySettings) {
        perAppWatcherJob?.cancel()
        perAppWatcherJob = null

        if (!settings.perAppAutoSwitchEnabled || !OverlayPermissionHelper.hasUsageStatsPermission(this)) {
            lastObservedPerAppPackage = null
            wasInMappedApp = false
            return
        }

        val perAppMonitor = ForegroundAppMonitor(applicationContext)
        perAppWatcherJob = serviceScope.launch {
            while (isActive && currentSettings.perAppAutoSwitchEnabled) {
                val fgPkg = perAppMonitor.getCurrentForegroundPackage()
                if (fgPkg != null &&
                    fgPkg != packageName &&
                    fgPkg != "com.android.systemui" &&
                    fgPkg != lastObservedPerAppPackage
                ) {
                    lastObservedPerAppPackage = fgPkg
                    val rules = currentSettings.perAppProfileRules
                    val mappedProfileId = rules[fgPkg]

                    if (mappedProfileId != null) {
                        wasInMappedApp = true
                        if (controller.activeProfile.value?.id != mappedProfileId) {
                            val target = controller.profiles.value.find { it.id == mappedProfileId }
                            if (target != null) {
                                runCatching { controller.applyProfile(target) }
                            }
                        }
                    } else if (wasInMappedApp) {
                        wasInMappedApp = false
                        val defaultId = currentSettings.perAppDefaultProfileId
                        val fallback = defaultId?.let { id ->
                            controller.profiles.value.find { it.id == id }
                        } ?: controller.profiles.value.find { it.isStock }
                        if (fallback != null && controller.activeProfile.value?.id != fallback.id) {
                            runCatching { controller.applyProfile(fallback) }
                        } else {
                            delay(350L)
                            controller.reapplyActiveDisplayRefreshRate()
                        }
                    } else {
                        // App transition without profile change: re-assert refresh rate after OEM
                        // DisplayModeDirector.onProcessChanged() settles (e.g. Lenovo ZUI resetting 30Hz).
                        delay(350L)
                        controller.reapplyActiveDisplayRefreshRate()
                    }
                }
                delay(FOREGROUND_POLL_INTERVAL_MS)
            }
        }
    }

    private fun ensureHudPollingRunning() {
        if (hudPollingJob?.isActive == true) return
        hudPollingJob = serviceScope.launch {
            while (isActive && currentSettings.hudEnabled) {
                controller.refreshLiveState()
                delay(HUD_POLL_INTERVAL_MS)
            }
        }
    }

    // =========================================================================
    // Floating Switcher Bubble
    // =========================================================================

    @SuppressLint("ClickableViewAccessibility")
    private fun createAndAttachBubble() {
        val sizePx = dpToPx(currentSettings.bubbleSizeDp)
        val (screenW, screenH) = getScreenDimensionsPx()

        val initialX = currentSettings.lastBubbleX.coerceIn(0, (screenW - sizePx).coerceAtLeast(0))
        val initialY = currentSettings.lastBubbleY.coerceIn(
            dpToPx(TOP_SAFE_MARGIN_DP),
            (screenH - sizePx - dpToPx(BOTTOM_SAFE_MARGIN_DP)).coerceAtLeast(dpToPx(TOP_SAFE_MARGIN_DP))
        )

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }

        val iconView = ImageView(this).apply {
            setImageResource(R.drawable.ic_qs_freqdeck)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val iconPad = (sizePx * 0.24f).roundToInt()
            setPadding(iconPad, iconPad, iconPad, iconPad)
        }

        val container = FrameLayout(this).apply {
            contentDescription = "FreqDeck floating profile switcher"
            elevation = dpToPx(8).toFloat()
            addView(
                iconView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }

        bubbleContainer = container
        bubbleIcon = iconView
        bubbleParams = params

        applyBubbleAppearance(currentSettings, currentActiveProfile, resizeWindow = false)
        attachBubbleTouchPhysics(container)
        container.visibility = if (isManagedAppVisible) View.VISIBLE else View.GONE

        try {
            windowManager.addView(container, params)
            _isBubbleRunning.value = true
        } catch (e: Exception) {
            bubbleContainer = null
            bubbleIcon = null
            bubbleParams = null
            Toast.makeText(
                applicationContext,
                "Unable to attach bubble overlay: ${e.localizedMessage}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun detachBubble() {
        snapAnimator?.cancel()
        bubbleContainer?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        bubbleContainer = null
        bubbleIcon = null
        bubbleParams = null
        _isBubbleRunning.value = false
    }

    private fun applyBubbleAppearance(
        settings: OverlaySettings,
        activeProfile: Profile?,
        resizeWindow: Boolean
    ) {
        val container = bubbleContainer ?: return
        val icon = bubbleIcon ?: return
        val params = bubbleParams ?: return

        val accentColor = parseAccentColor(activeProfile?.accentColorHex)
        val strokeWidthPx = dpToPx(2.5f)
        val bgDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(BUBBLE_FILL_COLOR)
            setStroke(strokeWidthPx, accentColor)
        }

        container.background = bgDrawable
        container.alpha = settings.bubbleOpacity.coerceIn(
            OverlaySettings.MIN_BUBBLE_OPACITY,
            OverlaySettings.MAX_BUBBLE_OPACITY
        )
        icon.setColorFilter(accentColor)

        if (resizeWindow) {
            val newSizePx = dpToPx(settings.bubbleSizeDp)
            val iconPad = (newSizePx * 0.24f).roundToInt()
            icon.setPadding(iconPad, iconPad, iconPad, iconPad)

            val (screenW, screenH) = getScreenDimensionsPx()
            params.width = newSizePx
            params.height = newSizePx
            params.x = params.x.coerceIn(0, (screenW - newSizePx).coerceAtLeast(0))
            params.y = params.y.coerceIn(
                dpToPx(TOP_SAFE_MARGIN_DP),
                (screenH - newSizePx - dpToPx(BOTTOM_SAFE_MARGIN_DP)).coerceAtLeast(dpToPx(TOP_SAFE_MARGIN_DP))
            )
            runCatching { windowManager.updateViewLayout(container, params) }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachBubbleTouchPhysics(container: FrameLayout) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val longPressTimeoutMs = ViewConfiguration.getLongPressTimeout().toLong()

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false
        var longPressTriggered = false
        var longPressJob: Job? = null

        container.setOnTouchListener { view, event ->
            val params = bubbleParams ?: return@setOnTouchListener false

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    longPressTriggered = false

                    view.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).start()

                    longPressJob?.cancel()
                    longPressJob = serviceScope.launch {
                        delay(longPressTimeoutMs)
                        if (!isDragging) {
                            longPressTriggered = true
                            performBubbleHaptic(view, isLongPress = true)
                            view.animate().scaleX(1f).scaleY(1f).setDuration(90).start()
                            openProfilePickerDialog()
                        }
                    }
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).roundToInt()
                    val dy = (event.rawY - initialTouchY).roundToInt()

                    if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isDragging = true
                        longPressJob?.cancel()
                    }

                    if (isDragging) {
                        val (screenW, screenH) = getScreenDimensionsPx()
                        val bubbleSize = params.width
                        params.x = (initialX + dx).coerceIn(0, (screenW - bubbleSize).coerceAtLeast(0))
                        params.y = (initialY + dy).coerceIn(
                            dpToPx(TOP_SAFE_MARGIN_DP),
                            (screenH - bubbleSize - dpToPx(BOTTOM_SAFE_MARGIN_DP)).coerceAtLeast(dpToPx(TOP_SAFE_MARGIN_DP))
                        )
                        runCatching { windowManager.updateViewLayout(view, params) }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    longPressJob?.cancel()
                    view.animate().scaleX(1f).scaleY(1f).setDuration(110).start()

                    if (isDragging) {
                        if (currentSettings.edgeSnapEnabled) {
                            animateSnapToEdge(view, params)
                        } else {
                            controller.overlaySettingsRepository.updateBubblePosition(params.x, params.y)
                        }
                    } else if (!longPressTriggered) {
                        performBubbleHaptic(view, isLongPress = false)
                        handleBubbleTap()
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    longPressJob?.cancel()
                    view.animate().scaleX(1f).scaleY(1f).setDuration(110).start()
                    true
                }

                else -> false
            }
        }
    }

    private fun animateSnapToEdge(view: View, params: WindowManager.LayoutParams) {
        val (screenW, _) = getScreenDimensionsPx()
        val marginPx = dpToPx(EDGE_MARGIN_DP)
        val startX = params.x
        val centerX = startX + params.width / 2
        val targetX = if (centerX < screenW / 2) {
            marginPx
        } else {
            (screenW - params.width - marginPx).coerceAtLeast(marginPx)
        }

        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(startX, targetX).apply {
            duration = SNAP_DURATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                val animatedX = animator.animatedValue as Int
                params.x = animatedX
                runCatching { windowManager.updateViewLayout(view, params) }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    controller.overlaySettingsRepository.updateBubblePosition(targetX, params.y)
                }
            })
            start()
        }
    }

    // =========================================================================
    // Floating Performance HUD Overlay (CPU / GPU / RAM / Power / Temp)
    // =========================================================================

    @SuppressLint("ClickableViewAccessibility")
    private fun createAndAttachHud() {
        val (screenW, screenH) = getScreenDimensionsPx()
        val isHorizontal = currentSettings.hudLayoutMode == HudLayoutMode.HORIZONTAL
        hudLayoutModeAttached = currentSettings.hudLayoutMode

        val minW = if (isHorizontal) dpToPx(280) else dpToPx(HUD_MIN_WIDTH_DP)
        val initialX = currentSettings.lastHudX.coerceIn(0, (screenW - minW).coerceAtLeast(0))
        // Allow sticking all the way to the very top edge (y = 0), above status bar / inside display cutout
        val initialY = currentSettings.lastHudY.coerceIn(0, (screenH - dpToPx(40)).coerceAtLeast(0))

        val flags = buildHudWindowFlags(currentSettings.hudTouchThrough)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val root = if (isHorizontal) {
            val singleLineTv = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                typeface = Typeface.MONOSPACE
                setTextColor(MSI_VALUE_LIGHT)
                setShadowLayer(2.5f, 1f, 1f, MSI_TEXT_SHADOW)
                maxLines = 1
                isSingleLine = true
                ellipsize = null
            }
            hudHorizontalText = singleLineTv
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpToPx(8), dpToPx(4), dpToPx(8), dpToPx(4))
                elevation = dpToPx(6).toFloat()
                contentDescription = "FreqDeck live performance HUD bar"
                addView(
                    singleLineTv,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }
        } else {
            val padH = dpToPx(10)
            val padV = dpToPx(7)

            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                minimumWidth = minW
                setPadding(padH, padV, padH, padV)
                elevation = dpToPx(6).toFloat()
                contentDescription = "FreqDeck live performance HUD"
            }

            val headerRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val profileTv = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(MSI_ORANGE_LABEL)
                setShadowLayer(2.5f, 1f, 1f, MSI_TEXT_SHADOW)
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val powerTv = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.MONOSPACE
                setTextColor(MSI_PWR_VALUE)
                setShadowLayer(2.5f, 1f, 1f, MSI_TEXT_SHADOW)
                maxLines = 1
                setPadding(dpToPx(8), 0, 0, 0)
            }

            headerRow.addView(profileTv)
            headerRow.addView(powerTv)
            container.addView(headerRow)

            fun metricTextView(textColor: Int): TextView = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.MONOSPACE
                setTextColor(textColor)
                setShadowLayer(2.5f, 1f, 1f, MSI_TEXT_SHADOW)
                maxLines = 1
                setPadding(0, dpToPx(2), 0, 0)
            }

            val fpsTv = metricTextView(MSI_FPS_VALUE)
            val battSocTv = metricTextView(MSI_PWR_VALUE)
            val cpuTv = metricTextView(MSI_CPU_VALUE)
            val gpuTv = metricTextView(MSI_GPU_VALUE)
            val ramTv = metricTextView(MSI_RAM_VALUE)

            container.addView(fpsTv)
            container.addView(gpuTv)
            container.addView(cpuTv)
            container.addView(ramTv)
            container.addView(battSocTv)

            hudProfileText = profileTv
            hudPowerText = powerTv
            hudFpsText = fpsTv
            hudBattSocText = battSocTv
            hudCpuText = cpuTv
            hudGpuText = gpuTv
            hudRamText = ramTv
            container
        }

        hudContainer = root
        hudParams = params

        attachHudDragHandler(root)
        applyHudAppearanceAndData(currentSettings, currentActiveProfile, currentLiveState, updateFlags = false)
        root.visibility = if (isManagedAppVisible) View.VISIBLE else View.GONE

        try {
            windowManager.addView(root, params)
            _isHudRunning.value = true
        } catch (e: Exception) {
            detachHud()
            Toast.makeText(
                applicationContext,
                "Unable to attach performance HUD: ${e.localizedMessage}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun detachHud() {
        hudContainer?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        hudContainer = null
        hudParams = null
        lastHudMeasuredWidth = 0
        hudProfileText = null
        hudPowerText = null
        hudFpsText = null
        hudBattSocText = null
        hudCpuText = null
        hudGpuText = null
        hudRamText = null
        hudHorizontalText = null
        _isHudRunning.value = false
    }

    private fun buildHudWindowFlags(touchThrough: Boolean): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (touchThrough) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        return flags
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachHudDragHandler(container: LinearLayout) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val topSnapPx = dpToPx(12)
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var dragging = false

        container.setOnTouchListener { view, event ->
            val params = hudParams ?: return@setOnTouchListener false
            if (currentSettings.hudTouchThrough) return@setOnTouchListener false

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).roundToInt()
                    val dy = (event.rawY - initialTouchY).roundToInt()
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                    }
                    if (dragging) {
                        val (screenW, screenH) = getScreenDimensionsPx()
                        val w = view.width.takeIf { it > 0 } ?: dpToPx(HUD_MIN_WIDTH_DP)
                        val h = view.height.takeIf { it > 0 } ?: dpToPx(40)
                        params.x = (initialX + dx).coerceIn(0, (screenW - w).coerceAtLeast(0))
                        // Allow dragging all the way to y = 0 (literal top edge of screen / status bar area)
                        params.y = (initialY + dy).coerceIn(0, (screenH - h).coerceAtLeast(0))
                        runCatching { windowManager.updateViewLayout(view, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        if (params.y <= topSnapPx) {
                            params.y = 0
                            runCatching { windowManager.updateViewLayout(view, params) }
                        }
                        controller.overlaySettingsRepository.updateHudPosition(params.x, params.y)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun applyHudAppearanceAndData(
        settings: OverlaySettings,
        activeProfile: Profile?,
        live: LiveHardwareState?,
        updateFlags: Boolean
    ) {
        val container = hudContainer ?: return
        val params = hudParams ?: return
        val accentColor = parseAccentColor(activeProfile?.accentColorHex)
        val isHorizontal = hudLayoutModeAttached == HudLayoutMode.HORIZONTAL

        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(if (isHorizontal) 6 else 10).toFloat()
            setColor(MSI_OSD_BG_COLOR)
            setStroke(dpToPx(1.2f), MSI_BORDER_COLOR)
        }
        container.background = bg
        container.alpha = settings.hudOpacity.coerceIn(
            OverlaySettings.MIN_HUD_OPACITY,
            OverlaySettings.MAX_HUD_OPACITY
        )

        val profileName = activeProfile?.name ?: "FreqDeck"
        val fpsVal = live?.currentFps
        val fpsNumStr = when {
            fpsVal != null && fpsVal > 0.5f -> "${fpsVal.roundToInt()}"
            fpsVal != null -> "0"
            else -> "--"
        }
        val frameMsStr = when {
            fpsVal != null && fpsVal > 0.5f -> String.format(Locale.US, "%.1fms", 1000f / fpsVal)
            else -> "--ms"
        }
        val powerLabel = if (live?.isCharging == true) "CHG" else "PWR"
        val powerValStr = live?.powerWatts?.let { watts ->
            if (live.isCharging) {
                String.format(Locale.US, "+%.1fW", watts)
            } else {
                String.format(Locale.US, "%.1fW", watts)
            }
        }
        val powerColor = if (live?.isCharging == true) MSI_RAM_LABEL else MSI_PWR_VALUE

        val battPctStr = live?.batteryPercent?.let { "$it%" } ?: "--%"
        val battTempStr = live?.batteryTempC?.let { String.format(Locale.US, " %.0f°C", it) }.orEmpty()
        val socTempStr = live?.socTempC?.let { String.format(Locale.US, "%.0f°C", it) } ?: "--°C"

        val cpuPct = live?.cpuUsagePercent?.let { "$it%" } ?: "--%"
        val cpuClocks = live?.cpuCurFreqsKhz
            ?.entries
            ?.sortedBy { it.key }
            ?.joinToString("/") { (_, khz) -> compactKhz(khz) }
            ?.ifEmpty { "--" } ?: "--"
        val cpuTempStr = live?.cpuTempC?.let { String.format(Locale.US, "%.0f°C", it) } ?: "--°C"

        val gpuPct = live?.gpuBusyPercent?.let { "$it%" } ?: "--%"
        val gpuCurStr = live?.gpuCurFreqHz?.let { FreqFormatter.formatHz(it) } ?: "--"
        val gpuCapStr = live?.gpuMaxFreqHz?.let { "/${FreqFormatter.formatHz(it)}" }.orEmpty()
        val gpuTempStr = live?.gpuTempC?.let { String.format(Locale.US, "%.0f°C", it) } ?: "--°C"

        val ramValStr = if (live?.ramUsedMb != null && live.ramTotalMb != null && live.ramTotalMb > 0L) {
            val usedGb = live.ramUsedMb / 1024.0
            val totalGb = live.ramTotalMb / 1024.0
            val pct = ((live.ramUsedMb.toDouble() / live.ramTotalMb.toDouble()) * 100.0).roundToInt()
            String.format(Locale.US, "%d%% %.1f/%.1fG", pct, usedGb, totalGb)
        } else {
            "--"
        }

        val ramCompactBar = if (live?.ramUsedMb != null && live.ramTotalMb != null && live.ramTotalMb > 0L) {
            val usedGb = live.ramUsedMb / 1024.0
            val totalGb = live.ramTotalMb / 1024.0
            String.format(Locale.US, "%.1f/%.0fG", usedGb, totalGb)
        } else {
            "--"
        }

        val gpuCompactClock = live?.gpuCurFreqHz?.let { hz ->
            if (hz >= 1_000_000_000L) {
                String.format(Locale.US, "%.2fG", hz / 1_000_000_000.0)
            } else {
                "${hz / 1_000_000L}M"
            }
        } ?: "--"

        fun SpannableStringBuilder.appendStyled(text: String, color: Int, bold: Boolean = false) {
            val start = length
            append(text)
            setSpan(ForegroundColorSpan(color), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (bold) {
                setSpan(StyleSpan(Typeface.BOLD), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }

        if (isHorizontal) {
            val sb = SpannableStringBuilder()
            fun appendSep() = sb.appendStyled(" | ", HUD_SEP_COLOR)

            val shortProfile = profileName.substringBefore(" (").uppercase(Locale.US)
            sb.appendStyled(shortProfile, accentColor, bold = true)
            if (currentThermalStatus.isActivelyThrottling) {
                sb.appendStyled(" T${currentThermalStatus.clockScalePercent}%", MSI_FPS_LABEL, bold = true)
            }
            if (settings.hudShowFps) {
                appendSep()
                sb.appendStyled("FPS ", MSI_FPS_LABEL, bold = true)
                sb.appendStyled("$fpsNumStr ", MSI_FPS_VALUE, bold = true)
                sb.appendStyled(frameMsStr, MSI_VALUE_LIGHT)
            }
            if (settings.hudShowPower) {
                if (currentBypassStatus.isEnabled) {
                    appendSep()
                    sb.appendStyled("BYP", MSI_CPU_LABEL, bold = true)
                } else if (powerValStr != null) {
                    appendSep()
                    sb.appendStyled("$powerLabel ", MSI_PWR_LABEL, bold = true)
                    sb.appendStyled(powerValStr, powerColor)
                }
            }
            if (settings.hudShowGpu) {
                appendSep()
                sb.appendStyled("GPU ", MSI_GPU_LABEL, bold = true)
                sb.appendStyled("$gpuTempStr $gpuPct $gpuCompactClock", MSI_GPU_VALUE)
            }
            if (settings.hudShowCpu) {
                appendSep()
                sb.appendStyled("CPU ", MSI_CPU_LABEL, bold = true)
                sb.appendStyled("$cpuTempStr $cpuPct", MSI_CPU_VALUE)
                appendSep()
                sb.appendStyled("SOC ", MSI_SOC_LABEL, bold = true)
                sb.appendStyled(socTempStr, MSI_SOC_VALUE)
            }
            if (settings.hudShowRam) {
                appendSep()
                sb.appendStyled("RAM ", MSI_RAM_LABEL, bold = true)
                sb.appendStyled(ramCompactBar, MSI_RAM_VALUE)
            }
            if (settings.hudShowBattery) {
                appendSep()
                sb.appendStyled("BAT ", MSI_PWR_LABEL, bold = true)
                sb.appendStyled("$battPctStr$battTempStr", MSI_PWR_VALUE)
            }

            hudHorizontalText?.text = sb

            // Measure full bar width so WindowManager expands to fit every metric cleanly
            val (screenW, _) = getScreenDimensionsPx()
            val maxAllowedW = (screenW - dpToPx(8)).coerceAtLeast(dpToPx(140))
            container.measure(
                View.MeasureSpec.makeMeasureSpec(maxAllowedW, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val desiredW = container.measuredWidth.coerceAtMost(maxAllowedW)
            val widthChanged = abs(desiredW - lastHudMeasuredWidth) > dpToPx(2)
            if (widthChanged || updateFlags) {
                lastHudMeasuredWidth = desiredW
                params.width = desiredW
                params.x = params.x.coerceIn(0, (screenW - desiredW).coerceAtLeast(0))
                if (updateFlags) {
                    params.flags = buildHudWindowFlags(settings.hudTouchThrough)
                }
                runCatching { windowManager.updateViewLayout(container, params) }
            }
            return
        } else {
            hudProfileText?.apply {
                text = if (currentThermalStatus.isActivelyThrottling) {
                    "${profileName.uppercase(Locale.US)} • T${currentThermalStatus.clockScalePercent}%"
                } else {
                    profileName.uppercase(Locale.US)
                }
                setTextColor(accentColor)
            }

            // Header right: Bypass badge or Power / Charging readout
            hudPowerText?.apply {
                if (settings.hudShowPower) {
                    visibility = View.VISIBLE
                    val powerHeader = SpannableStringBuilder().apply {
                        if (currentBypassStatus.isEnabled) {
                            appendStyled("BYPASS", MSI_CPU_LABEL, bold = true)
                        } else if (powerValStr != null) {
                            appendStyled("$powerLabel ", MSI_PWR_LABEL, bold = true)
                            appendStyled(powerValStr, powerColor)
                        }
                    }
                    text = powerHeader
                } else {
                    visibility = View.GONE
                }
            }

            // FPS + frametime ms directly under the profile name
            hudFpsText?.apply {
                if (settings.hudShowFps) {
                    visibility = View.VISIBLE
                    text = SpannableStringBuilder().apply {
                        appendStyled("FPS ", MSI_FPS_LABEL, bold = true)
                        appendStyled("$fpsNumStr ", MSI_FPS_VALUE, bold = true)
                        appendStyled("($frameMsStr)", MSI_VALUE_LIGHT)
                    }
                } else {
                    visibility = View.GONE
                }
            }

            // GPU line (MSI Afterburner signature top metric in bold orange)
            hudGpuText?.apply {
                if (settings.hudShowGpu) {
                    visibility = View.VISIBLE
                    text = SpannableStringBuilder().apply {
                        appendStyled("GPU ", MSI_GPU_LABEL, bold = true)
                        appendStyled("$gpuTempStr  ", MSI_GPU_TEMP)
                        appendStyled("$gpuPct  ", MSI_GPU_VALUE)
                        appendStyled("$gpuCurStr$gpuCapStr", MSI_VALUE_LIGHT)
                    }
                } else {
                    visibility = View.GONE
                }
            }

            // CPU line (classic RTSS cyan-blue bold label)
            hudCpuText?.apply {
                if (settings.hudShowCpu) {
                    visibility = View.VISIBLE
                    text = SpannableStringBuilder().apply {
                        appendStyled("CPU ", MSI_CPU_LABEL, bold = true)
                        appendStyled("$cpuTempStr  ", MSI_CPU_TEMP)
                        appendStyled("$cpuPct  ", MSI_CPU_VALUE)
                        appendStyled(cpuClocks, MSI_VALUE_LIGHT)
                    }
                } else {
                    visibility = View.GONE
                }
            }

            // BAT + SOC line (respects individual Battery & CPU toggles cleanly)
            hudBattSocText?.apply {
                if (settings.hudShowBattery || settings.hudShowCpu) {
                    visibility = View.VISIBLE
                    text = SpannableStringBuilder().apply {
                        if (settings.hudShowBattery) {
                            appendStyled("BAT ", MSI_PWR_LABEL, bold = true)
                            appendStyled("$battPctStr$battTempStr", MSI_PWR_VALUE)
                            if (settings.hudShowCpu) append("  ")
                        }
                        if (settings.hudShowCpu) {
                            appendStyled("SOC ", MSI_SOC_LABEL, bold = true)
                            appendStyled(socTempStr, MSI_SOC_VALUE)
                        }
                    }
                } else {
                    visibility = View.GONE
                }
            }

            // RAM line (bold RTSS neon green label)
            hudRamText?.apply {
                if (settings.hudShowRam) {
                    visibility = View.VISIBLE
                    text = SpannableStringBuilder().apply {
                        appendStyled("RAM ", MSI_RAM_LABEL, bold = true)
                        appendStyled(ramValStr, MSI_RAM_VALUE)
                    }
                } else {
                    visibility = View.GONE
                }
            }
        }

        if (updateFlags) {
            params.flags = buildHudWindowFlags(settings.hudTouchThrough)
            runCatching { windowManager.updateViewLayout(container, params) }
        }
    }

    private fun compactKhz(khz: Long): String {
        return if (khz >= 1_000_000L) {
            String.format(Locale.US, "%.2fG", khz / 1_000_000.0)
        } else {
            "${khz / 1000L}M"
        }
    }

    // =========================================================================
    // Shared Actions, Haptics & Visibility Filtering
    // =========================================================================

    private fun performBubbleHaptic(view: View, isLongPress: Boolean) {
        if (!currentSettings.hapticFeedbackEnabled) return

        val effectId = if (isLongPress) {
            VibrationEffect.EFFECT_HEAVY_CLICK
        } else {
            VibrationEffect.EFFECT_CLICK
        }

        val vibrated = runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = getSystemService(VibratorManager::class.java)
                manager?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator != null && vibrator.hasVibrator()) {
                vibrator.vibrate(VibrationEffect.createPredefined(effectId))
                true
            } else {
                false
            }
        }.getOrDefault(false)

        if (!vibrated) {
            val feedbackConstant = if (isLongPress) {
                HapticFeedbackConstants.LONG_PRESS
            } else {
                HapticFeedbackConstants.VIRTUAL_KEY
            }
            view.performHapticFeedback(feedbackConstant)
        }
    }

    private fun handleBubbleTap() {
        when (currentSettings.tapActionMode) {
            OverlayTapAction.DIALOG -> openProfilePickerDialog()
            OverlayTapAction.CYCLE_PROFILES -> triggerProfileCycle()
        }
    }

    private fun openProfilePickerDialog() {
        startActivity(ProfilePickerActivity.createLaunchIntent(this))
    }

    private fun triggerProfileCycle() {
        serviceScope.launch {
            try {
                val cycled = controller.cycleToNextProfile()
                if (cycled != null) {
                    val (profile, result) = cycled
                    val toastMsg = if (result.success) {
                        "FreqDeck: ${profile.name}"
                    } else {
                        result.message
                    }
                    Toast.makeText(
                        applicationContext,
                        toastMsg,
                        if (result.success) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
                    ).show()
                } else {
                    Toast.makeText(
                        applicationContext,
                        "No profiles available to cycle",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                Toast.makeText(
                    applicationContext,
                    "Profile switch failed: ${e.localizedMessage}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun syncForegroundFilterLoop(settings: OverlaySettings) {
        foregroundFilterJob?.cancel()

        if (!settings.onlyShowInManagedApps || !OverlayPermissionHelper.hasUsageStatsPermission(this)) {
            isManagedAppVisible = true
            applyManagedVisibility()
            return
        }

        foregroundAppMonitor.reset()
        foregroundFilterJob = serviceScope.launch {
            while (isActive) {
                val fgPackage = foregroundAppMonitor.getCurrentForegroundPackage()
                isManagedAppVisible = fgPackage != null && fgPackage in currentSettings.managedAppPackages
                applyManagedVisibility()
                delay(FOREGROUND_POLL_INTERVAL_MS)
            }
        }
    }

    private fun applyManagedVisibility() {
        val vis = if (isManagedAppVisible) View.VISIBLE else View.GONE
        bubbleContainer?.visibility = vis
        hudContainer?.visibility = vis
    }

    private fun getScreenDimensionsPx(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
    }

    private fun parseAccentColor(hex: String?): Int {
        if (hex.isNullOrBlank()) return DEFAULT_ACCENT_COLOR
        return runCatching { hex.toColorInt() }.getOrDefault(DEFAULT_ACCENT_COLOR)
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).roundToInt()
    }

    private fun dpToPx(dp: Float): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp,
            resources.displayMetrics
        ).roundToInt()
    }

    companion object {
        private const val CHANNEL_ID = "freqdeck_overlay_channel"
        private const val NOTIFICATION_ID = 2042
        private const val REQ_OPEN_APP = 3001
        private const val REQ_SWITCH_PROFILE = 3002
        private const val REQ_STOP_SERVICE = 3003

        private const val EDGE_MARGIN_DP = 10
        private const val TOP_SAFE_MARGIN_DP = 32
        private const val BOTTOM_SAFE_MARGIN_DP = 32
        private const val HUD_MIN_WIDTH_DP = 228
        private const val SNAP_DURATION_MS = 220L
        private const val FOREGROUND_POLL_INTERVAL_MS = 1000L
        private const val THERMAL_GUARD_POLL_INTERVAL_MS = 2500L
        private const val HUD_POLL_INTERVAL_MS = 1000L

        private val BUBBLE_FILL_COLOR = "#E6191F2D".toColorInt()
        private val DEFAULT_ACCENT_COLOR = "#00E5FF".toColorInt()

        // MSI Afterburner / RTSS OSD Color Palette
        private val MSI_OSD_BG_COLOR = "#CC0A0D12".toColorInt()
        private val MSI_BORDER_COLOR = "#99FF6D00".toColorInt()
        private val MSI_TEXT_SHADOW = "#E6000000".toColorInt()
        private val MSI_ORANGE_LABEL = "#FF6D00".toColorInt()
        private val MSI_GPU_LABEL = "#FF6D00".toColorInt()
        private val MSI_GPU_TEMP = "#FF9100".toColorInt()
        private val MSI_GPU_VALUE = "#FFAB40".toColorInt()
        private val MSI_CPU_LABEL = "#29B6F6".toColorInt()
        private val MSI_CPU_TEMP = "#4FC3F7".toColorInt()
        private val MSI_CPU_VALUE = "#81D4FA".toColorInt()
        private val MSI_RAM_LABEL = "#00E676".toColorInt()
        private val MSI_RAM_VALUE = "#B9F6CA".toColorInt()
        private val MSI_PWR_LABEL = "#FFD600".toColorInt()
        private val MSI_PWR_VALUE = "#FFE57F".toColorInt()
        private val MSI_SOC_LABEL = "#E040FB".toColorInt()
        private val MSI_SOC_VALUE = "#EA80FC".toColorInt()
        private val MSI_FPS_LABEL = "#FF5722".toColorInt()
        private val MSI_FPS_VALUE = "#FFCC80".toColorInt()
        private val MSI_VALUE_LIGHT = "#F1F5F9".toColorInt()
        private val HUD_SEP_COLOR = "#546E7A".toColorInt()

        const val ACTION_START = "com.sbjovanovski.freqdeck.action.START_OVERLAY"
        const val ACTION_STOP = "com.sbjovanovski.freqdeck.action.STOP_OVERLAY"
        const val ACTION_CYCLE_NEXT = "com.sbjovanovski.freqdeck.action.CYCLE_NEXT_PROFILE"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _isBubbleRunning = MutableStateFlow(false)
        val isBubbleRunning: StateFlow<Boolean> = _isBubbleRunning.asStateFlow()

        private val _isHudRunning = MutableStateFlow(false)
        val isHudRunning: StateFlow<Boolean> = _isHudRunning.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, FloatingOverlayService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FloatingOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            context.stopService(intent)
        }
    }
}
