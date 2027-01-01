package com.example.freqdeck.util

import com.example.freqdeck.data.backend.snapFrequency
import com.example.freqdeck.data.model.DeviceTopology
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.data.model.ThermalGuardStatus

/**
 * Stepped battery thermal governor with early gentle braking and hysteresis.
 *
 * Layered on top of whatever [Profile] the user has selected (`Stock`, `Performance`, etc.):
 * - Never exceeds the active profile's CPU, GPU, or FPS limits.
 * - Starts early gentle clock braking 1.5°C below the target ceiling to counteract battery thermal lag.
 * - Steps CPU/GPU clocks down smoothly first (levels 1-2) before reducing panel FPS (levels 3-6),
 *   with cooldown timers and a hysteresis deadband to avoid oscillation or repeated refresh-rate hitches.
 */
class ThermalGuardGovernor(
    private val clockScaleByLevel: DoubleArray = DEFAULT_CLOCK_SCALES,
    private val fpsTierDropsByLevel: IntArray = DEFAULT_FPS_TIER_DROPS
) {
    data class Decision(
        val levelChanged: Boolean,
        val previousLevel: Int,
        val newLevel: Int,
        val status: ThermalGuardStatus
    )

    private var currentLevel: Int = 0
    private var lastStepChangeMs: Long = 0L
    private var lastFpsChangeMs: Long = 0L
    private var lastTempC: Float? = null
    private var coolSinceMs: Long? = null

    val maxLevel: Int
        get() = clockScaleByLevel.lastIndex

    fun currentLevel(): Int = currentLevel

    fun reset() {
        currentLevel = 0
        lastStepChangeMs = 0L
        lastFpsChangeMs = 0L
        lastTempC = null
        coolSinceMs = null
    }

    fun evaluate(
        batteryTempC: Float?,
        targetTempC: Float,
        nowMs: Long,
        baseProfile: Profile?,
        topology: DeviceTopology?
    ): Decision {
        val prevLevel = currentLevel
        if (batteryTempC == null || batteryTempC <= 0f) {
            return Decision(
                levelChanged = false,
                previousLevel = prevLevel,
                newLevel = currentLevel,
                status = buildStatus(
                    enabled = true,
                    targetTempC = targetTempC,
                    level = currentLevel,
                    batteryTempC = batteryTempC,
                    baseProfile = baseProfile,
                    topology = topology
                )
            )
        }

        val earlyBrakeThreshold = targetTempC - EARLY_BRAKE_MARGIN_C
        val activeCapThreshold = targetTempC - ACTIVE_CAP_MARGIN_C
        val emergencyThreshold = targetTempC + EMERGENCY_OVERSHOOT_C
        val partialRecoveryThreshold = targetTempC - PARTIAL_RECOVERY_MARGIN_C
        val fullRecoveryThreshold = targetTempC - FULL_RECOVERY_MARGIN_C
        val fastRecoveryThreshold = targetTempC - FAST_RECOVERY_MARGIN_C

        val prevTemp = lastTempC
        val isRising = prevTemp != null && (batteryTempC - prevTemp) >= RISING_DELTA_C
        val sinceLastStep = if (lastStepChangeMs == 0L) Long.MAX_VALUE else (nowMs - lastStepChangeMs)
        val sinceLastFps = if (lastFpsChangeMs == 0L) Long.MAX_VALUE else (nowMs - lastFpsChangeMs)

        var desiredLevel = currentLevel

        when {
            // 1. Emergency overshoot (>= target + 1.0°C): drop 2 levels quickly
            batteryTempC >= emergencyThreshold -> {
                coolSinceMs = null
                if (currentLevel < maxLevel && sinceLastStep >= EMERGENCY_COOLDOWN_MS) {
                    desiredLevel = (currentLevel + 2).coerceAtMost(maxLevel)
                }
            }

            // 2. Active cap zone (>= target - 0.2°C, e.g. >= 39.8°C for 40°C): step down 1 level at a time
            batteryTempC >= activeCapThreshold -> {
                coolSinceMs = null
                if (currentLevel < maxLevel) {
                    val nextLevel = currentLevel + 1
                    val wouldChangeFps = fpsTierDropsByLevel[nextLevel] != fpsTierDropsByLevel[currentLevel]
                    val requiredCooldown = if (wouldChangeFps) FPS_STEP_DOWN_COOLDOWN_MS else CLOCK_STEP_DOWN_COOLDOWN_MS
                    val elapsed = if (wouldChangeFps) minOf(sinceLastStep, sinceLastFps) else sinceLastStep
                    if (elapsed >= requiredCooldown) {
                        desiredLevel = nextLevel
                    }
                }
            }

            // 3. Full recovery zone (<= target - 1.0°C, e.g. <= 39.0°C for 40°C) when not rising:
            //    step back up smoothly all the way to level 0 (100% profile clocks & full FPS).
            batteryTempC <= fullRecoveryThreshold && !isRising -> {
                if (currentLevel > 0) {
                    val startedCool = coolSinceMs ?: nowMs.also { coolSinceMs = it }
                    val coolDuration = nowMs - startedCool
                    val holdNeeded = if (batteryTempC <= fastRecoveryThreshold) FAST_RECOVERY_HOLD_MS else RECOVERY_HOLD_MS
                    val stepCooldown = if (batteryTempC <= fastRecoveryThreshold) FAST_RECOVERY_COOLDOWN_MS else RECOVERY_STEP_COOLDOWN_MS
                    if (coolDuration >= holdNeeded && sinceLastStep >= stepCooldown) {
                        desiredLevel = (currentLevel - 1).coerceAtLeast(0)
                    }
                } else {
                    coolSinceMs = null
                }
            }

            // 4. Partial FPS/clock recovery (<= target - 0.5°C, e.g. <= 39.5°C) when heavily throttled (> level 2)
            //    and not rising: recover back toward level 2 (full FPS, gentle clock trim) so FPS isn't stuck low.
            batteryTempC <= partialRecoveryThreshold && !isRising && currentLevel > 2 -> {
                val startedCool = coolSinceMs ?: nowMs.also { coolSinceMs = it }
                val coolDuration = nowMs - startedCool
                if (coolDuration >= RECOVERY_HOLD_MS && sinceLastStep >= RECOVERY_STEP_COOLDOWN_MS) {
                    desiredLevel = (currentLevel - 1).coerceAtLeast(2)
                }
            }

            // 5. Early gentle braking zone (>= target - 1.0°C, e.g. 39.0°C..39.7°C when rising or approaching):
            //    trim clocks gently first (level 1-2) while preserving full FPS.
            batteryTempC >= earlyBrakeThreshold -> {
                coolSinceMs = null
                if (currentLevel == 0 && sinceLastStep >= EARLY_BRAKE_COOLDOWN_MS) {
                    desiredLevel = 1
                } else if (currentLevel == 1 && isRising && sinceLastStep >= CLOCK_STEP_DOWN_COOLDOWN_MS) {
                    desiredLevel = 2
                }
            }

            // 6. Mild deadband while rising below target - 1.0°C: hold steady
            else -> {
                coolSinceMs = null
            }
        }

        val changed = desiredLevel != currentLevel
        if (changed) {
            val fpsChanged = fpsTierDropsByLevel[desiredLevel] != fpsTierDropsByLevel[currentLevel]
            currentLevel = desiredLevel
            lastStepChangeMs = nowMs
            if (fpsChanged) {
                lastFpsChangeMs = nowMs
            }
            if (desiredLevel < prevLevel) {
                // Reset recovery timer so subsequent recovery steps are paced smoothly
                coolSinceMs = nowMs
            }
        }
        lastTempC = batteryTempC

        return Decision(
            levelChanged = changed,
            previousLevel = prevLevel,
            newLevel = currentLevel,
            status = buildStatus(
                enabled = true,
                targetTempC = targetTempC,
                level = currentLevel,
                batteryTempC = batteryTempC,
                baseProfile = baseProfile,
                topology = topology
            )
        )
    }

    /**
     * Produces the effective hardware [Profile] for the given throttle [level] layered underneath [baseProfile].
     * When [level] == 0, returns [baseProfile] untouched.
     */
    fun buildEffectiveProfile(
        baseProfile: Profile,
        topology: DeviceTopology,
        level: Int = currentLevel
    ): Profile {
        val clampedLevel = level.coerceIn(0, maxLevel)
        if (clampedLevel == 0) return baseProfile

        val scale = clockScaleByLevel[clampedLevel]
        val scaledCpuMax = mutableMapOf<Int, Long>()
        for (policy in topology.cpuPolicies) {
            val baseMax = baseProfile.cpuMaxFreqsKhz[policy.policyId] ?: policy.maxFreqKhz
            val minKhz = policy.minFreqKhz.coerceAtMost(baseMax)
            val targetKhz = (minKhz + scale * (baseMax - minKhz)).toLong()
            val snapped = snapFrequency(targetKhz, policy.availableFreqsKhz).coerceAtMost(baseMax)
            scaledCpuMax[policy.policyId] = snapped
        }

        val scaledGpuMax = if (topology.gpuTopology.availableFreqsHz.isNotEmpty()) {
            val hwMin = topology.gpuTopology.availableFreqsHz.minOrNull() ?: 0L
            val hwMax = topology.gpuTopology.availableFreqsHz.maxOrNull() ?: 0L
            val baseGpu = (if (baseProfile.isStock) hwMax else (baseProfile.gpuMaxFreqHz ?: hwMax))
                .coerceIn(hwMin, hwMax)
            val targetGpu = (hwMin + scale * (baseGpu - hwMin)).toLong()
            snapFrequency(targetGpu, topology.gpuTopology.availableFreqsHz).coerceAtMost(baseGpu)
        } else {
            baseProfile.gpuMaxFreqHz
        }

        val effectiveFps = computeEffectiveFps(baseProfile, topology, clampedLevel)

        return baseProfile.copy(
            cpuMaxFreqsKhz = scaledCpuMax,
            gpuMaxFreqHz = scaledGpuMax,
            fpsLimit = effectiveFps,
            lockSysfsNodes = true,
            isStock = false
        )
    }

    fun computeEffectiveFps(
        baseProfile: Profile?,
        topology: DeviceTopology?,
        level: Int = currentLevel
    ): Int? {
        val clampedLevel = level.coerceIn(0, maxLevel)
        val rates = topology?.supportedRefreshRates?.filter { it > 0 }?.distinct()?.sorted()
            ?.takeIf { it.isNotEmpty() }
            ?: listOf(30, 60, 90, 120, 144, 165)

        val baseEffectiveFps = if (baseProfile == null || baseProfile.isStock) null else baseProfile.fpsLimit
        val basePanelHz = ShellCommandFormatter.resolvePanelRefreshRate(baseEffectiveFps, rates) ?: rates.last()
        if (clampedLevel == 0) return baseEffectiveFps

        val tierDrop = fpsTierDropsByLevel[clampedLevel]
        if (tierDrop <= 0) return baseEffectiveFps

        val baseIdx = rates.indexOfLast { it <= basePanelHz }.coerceAtLeast(0)
        val targetIdx = (baseIdx - tierDrop).coerceAtLeast(0)
        var targetHz = rates[targetIdx]

        // At heavy/max guard levels, guarantee we cap at <= 60Hz (level 5) or minimum panel rate (level 6)
        if (clampedLevel >= maxLevel) {
            targetHz = minOf(targetHz, rates.first())
        } else if (clampedLevel == maxLevel - 1) {
            val cap60 = rates.lastOrNull { it <= 60 } ?: rates.first()
            targetHz = minOf(targetHz, cap60)
        }

        return minOf(targetHz, basePanelHz)
    }

    fun buildStatus(
        enabled: Boolean,
        targetTempC: Float,
        level: Int = currentLevel,
        batteryTempC: Float? = lastTempC,
        baseProfile: Profile? = null,
        topology: DeviceTopology? = null
    ): ThermalGuardStatus {
        val clampedLevel = if (enabled) level.coerceIn(0, maxLevel) else 0
        val clockPct = (clockScaleByLevel[clampedLevel] * 100.0).toInt()
        val activeFps = if (enabled && clampedLevel > 0) {
            computeEffectiveFps(baseProfile, topology, clampedLevel)
        } else {
            null
        }
        val stageLabel = when {
            !enabled -> "Off"
            clampedLevel == 0 -> "Nominal"
            clampedLevel == 1 -> "Early Brake"
            clampedLevel == 2 -> "Clock Brake"
            clampedLevel == 3 -> "Soft Cap"
            clampedLevel == 4 -> "Active Cap"
            clampedLevel == 5 -> "Heavy Cap"
            else -> "Max Guard"
        }
        return ThermalGuardStatus(
            isEnabled = enabled,
            targetTempC = targetTempC,
            throttleLevel = clampedLevel,
            maxThrottleLevel = maxLevel,
            stageLabel = stageLabel,
            activeFpsCap = activeFps,
            clockScalePercent = clockPct,
            lastBatteryTempC = batteryTempC
        )
    }

    companion object {
        // Levels 0..6: smooth clock scaling first, then progressive FPS tier drops
        val DEFAULT_CLOCK_SCALES = doubleArrayOf(1.0, 0.90, 0.80, 0.68, 0.56, 0.45, 0.35)
        val DEFAULT_FPS_TIER_DROPS = intArrayOf(0, 0, 0, 1, 2, 3, 5)

        const val EARLY_BRAKE_MARGIN_C = 1.0f       // Start gentle clock trim at target - 1.0°C (39.0°C for 40°C)
        const val ACTIVE_CAP_MARGIN_C = 0.2f        // Active stepping at target - 0.2°C (39.8°C for 40°C)
        const val EMERGENCY_OVERSHOOT_C = 1.0f      // Fast 2-step drop at target + 1.0°C (41.0°C for 40°C)
        const val PARTIAL_RECOVERY_MARGIN_C = 0.5f  // Begin FPS recovery when steady/cooling <= target - 0.5°C (39.5°C)
        const val FULL_RECOVERY_MARGIN_C = 1.0f     // Recover all the way to level 0 when <= target - 1.0°C (39.0°C)
        const val FAST_RECOVERY_MARGIN_C = 2.0f     // Faster step-up when well below target (<= 38.0°C)
        const val RECOVERY_HYSTERESIS_C = FULL_RECOVERY_MARGIN_C
        const val RISING_DELTA_C = 0.2f

        const val EARLY_BRAKE_COOLDOWN_MS = 3_000L
        const val CLOCK_STEP_DOWN_COOLDOWN_MS = 5_000L
        const val FPS_STEP_DOWN_COOLDOWN_MS = 8_000L
        const val EMERGENCY_COOLDOWN_MS = 4_000L
        const val RECOVERY_HOLD_MS = 5_000L
        const val RECOVERY_STEP_COOLDOWN_MS = 5_000L
        const val FAST_RECOVERY_HOLD_MS = 3_000L
        const val FAST_RECOVERY_COOLDOWN_MS = 4_000L
    }
}
