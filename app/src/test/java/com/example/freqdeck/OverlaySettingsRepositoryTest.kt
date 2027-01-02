package com.example.freqdeck

import com.example.freqdeck.data.backend.MockSysfsBackend
import com.example.freqdeck.data.backend.MockTopologyType
import com.example.freqdeck.data.model.HudLayoutMode
import com.example.freqdeck.data.model.OverlaySettings
import com.example.freqdeck.data.model.OverlayTapAction
import com.example.freqdeck.data.preset.RecommendedPresetGenerator
import com.example.freqdeck.data.repository.OverlaySettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OverlaySettingsRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var storageDir: File
    private lateinit var repository: OverlaySettingsRepository

    @Before
    fun setup() {
        storageDir = tempFolder.newFolder("overlay_settings_test")
        repository = OverlaySettingsRepository(storageDir)
    }

    @Test
    fun initialLoad_returnsSanitizedDefaults() {
        val settings = repository.settings.value
        assertFalse(settings.overlayEnabled)
        assertEquals(OverlaySettings.DEFAULT_BUBBLE_SIZE_DP, settings.bubbleSizeDp)
        assertEquals(OverlaySettings.DEFAULT_BUBBLE_OPACITY, settings.bubbleOpacity, 0.001f)
        assertTrue(settings.edgeSnapEnabled)
        assertTrue(settings.hapticFeedbackEnabled)
        assertFalse(settings.applyOnBootEnabled)
        assertNull(settings.bootProfileId)
        assertFalse(settings.autoStartOverlayOnBoot)
        assertEquals(OverlayTapAction.DIALOG, settings.tapActionMode)
        assertTrue(settings.cycleProfileIds.isEmpty())
        assertFalse(settings.onlyShowInManagedApps)
        assertTrue(settings.managedAppPackages.isEmpty())
        assertFalse(settings.batteryThermalGuardEnabled)
        assertEquals(OverlaySettings.DEFAULT_MAX_BATTERY_TEMP_C, settings.maxBatteryTempC, 0.001f)
        assertFalse(settings.bypassChargingEnabled)
    }

    @Test
    fun updates_clampSizeAndOpacityAndPersistAcrossInstances() {
        repository.setOverlayEnabled(true)
        repository.setBubbleSizeDp(120) // Above max -> clamped
        repository.setBubbleOpacity(0.05f) // Below min -> clamped
        repository.setEdgeSnapEnabled(false)
        repository.setHapticFeedbackEnabled(false)
        repository.setApplyOnBootEnabled(true)
        repository.setBootProfileId("preset_balanced")
        repository.setAutoStartOverlayOnBoot(true)
        repository.setPerAppAutoSwitchEnabled(true)
        repository.setAppProfileRule("com.example.game", "preset_performance")
        repository.setPerAppDefaultProfileId("preset_low")
        repository.setBatteryThermalGuardEnabled(true)
        repository.setMaxBatteryTempC(60.0f) // Above max -> clamped to 48.0
        repository.setBypassChargingEnabled(true)
        repository.setHudEnabled(true)
        repository.setHudOpacity(0.10f) // Below min -> clamped
        repository.setHudTouchThrough(true)
        repository.setHudLayoutMode(HudLayoutMode.HORIZONTAL)
        repository.updateHudPosition(42, 0)
        repository.setTapActionMode(OverlayTapAction.CYCLE_PROFILES)
        repository.setOnlyShowInManagedApps(true)
        repository.toggleManagedAppPackage("com.example.game")
        repository.updateBubblePosition(36, 480)

        val reloaded = OverlaySettingsRepository(storageDir).settings.value
        assertTrue(reloaded.overlayEnabled)
        assertEquals(OverlaySettings.MAX_BUBBLE_SIZE_DP, reloaded.bubbleSizeDp)
        assertEquals(OverlaySettings.MIN_BUBBLE_OPACITY, reloaded.bubbleOpacity, 0.001f)
        assertFalse(reloaded.edgeSnapEnabled)
        assertFalse(reloaded.hapticFeedbackEnabled)
        assertTrue(reloaded.applyOnBootEnabled)
        assertEquals("preset_balanced", reloaded.bootProfileId)
        assertTrue(reloaded.autoStartOverlayOnBoot)
        assertTrue(reloaded.perAppAutoSwitchEnabled)
        assertEquals("preset_performance", reloaded.perAppProfileRules["com.example.game"])
        assertEquals("preset_low", reloaded.perAppDefaultProfileId)
        assertTrue(reloaded.batteryThermalGuardEnabled)
        assertEquals(OverlaySettings.MAX_MAX_BATTERY_TEMP_C, reloaded.maxBatteryTempC, 0.001f)
        assertTrue(reloaded.bypassChargingEnabled)
        assertTrue(reloaded.hudEnabled)
        assertEquals(OverlaySettings.MIN_HUD_OPACITY, reloaded.hudOpacity, 0.001f)
        assertTrue(reloaded.hudTouchThrough)
        assertEquals(HudLayoutMode.HORIZONTAL, reloaded.hudLayoutMode)
        assertEquals(42, reloaded.lastHudX)
        assertEquals(0, reloaded.lastHudY)
        assertEquals(OverlayTapAction.CYCLE_PROFILES, reloaded.tapActionMode)
        assertTrue(reloaded.onlyShowInManagedApps)
        assertTrue("com.example.game" in reloaded.managedAppPackages)
        assertEquals(36, reloaded.lastBubbleX)
        assertEquals(480, reloaded.lastBubbleY)
    }

    @Test
    fun resolveNextCycleProfile_cyclesConfiguredSubsetInOrder() {
        val topology = MockSysfsBackend.getMockTopology(MockTopologyType.THREE_CLUSTER)
        val presets = RecommendedPresetGenerator.generatePresets(topology)

        repository.setCycleProfileIds(listOf("preset_balanced", "preset_low", "preset_ultra_low"))

        // Starting from unselected profile -> picks first in cycle subset
        val first = repository.resolveNextCycleProfile(presets, "preset_stock")
        assertNotNull(first)
        assertEquals("preset_balanced", first?.id)

        // Balanced -> Low Power -> Ultra Low -> wraps to Balanced
        val second = repository.resolveNextCycleProfile(presets, "preset_balanced")
        assertEquals("preset_low", second?.id)

        val third = repository.resolveNextCycleProfile(presets, "preset_low")
        assertEquals("preset_ultra_low", third?.id)

        val wrapped = repository.resolveNextCycleProfile(presets, "preset_ultra_low")
        assertEquals("preset_balanced", wrapped?.id)
    }

    @Test
    fun resolveNextCycleProfile_fallsBackToAllProfilesWhenSubsetEmptyOrStale() {
        val topology = MockSysfsBackend.getMockTopology(MockTopologyType.TWO_CLUSTER)
        val presets = RecommendedPresetGenerator.generatePresets(topology)

        repository.setCycleProfileIds(listOf("deleted_profile_id"))
        val next = repository.resolveNextCycleProfile(presets, presets[0].id)
        assertEquals(presets[1].id, next?.id)

        assertNull(repository.resolveNextCycleProfile(emptyList(), null))
    }

    @Test
    fun toggleCycleProfileId_andToggleManagedAppPackage_addAndRemoveCorrectly() {
        repository.toggleCycleProfileId("p1")
        repository.toggleCycleProfileId("p2")
        assertEquals(listOf("p1", "p2"), repository.settings.value.cycleProfileIds)

        repository.toggleCycleProfileId("p1")
        assertEquals(listOf("p2"), repository.settings.value.cycleProfileIds)

        repository.toggleManagedAppPackage("com.game.one")
        repository.toggleManagedAppPackage("com.game.two")
        assertEquals(setOf("com.game.one", "com.game.two"), repository.settings.value.managedAppPackages)

        repository.toggleManagedAppPackage("com.game.one")
        assertEquals(setOf("com.game.two"), repository.settings.value.managedAppPackages)
    }

    @Test
    fun overrideOemThermalCap_defaultsEnabledAndPersistsAcrossReloads() {
        assertTrue(repository.settings.value.overrideOemThermalCap)
        assertFalse(repository.settings.value.needsBackgroundService)
        assertTrue(
            repository.settings.value.needsBackgroundServiceFor(
                isRootBackend = true,
                isNonStockProfileActive = true
            )
        )
        assertFalse(
            repository.settings.value.needsBackgroundServiceFor(
                isRootBackend = false,
                isNonStockProfileActive = true
            )
        )
        assertFalse(
            repository.settings.value.needsBackgroundServiceFor(
                isRootBackend = true,
                isNonStockProfileActive = false
            )
        )

        repository.setOverrideOemThermalCap(false)
        assertFalse(repository.settings.value.overrideOemThermalCap)
        assertFalse(
            repository.settings.value.needsBackgroundServiceFor(
                isRootBackend = true,
                isNonStockProfileActive = true
            )
        )

        val reloadedDisabled = OverlaySettingsRepository(storageDir).settings.value
        assertFalse(reloadedDisabled.overrideOemThermalCap)

        repository.setOverrideOemThermalCap(true)
        val reloadedEnabled = OverlaySettingsRepository(storageDir).settings.value
        assertTrue(reloadedEnabled.overrideOemThermalCap)
    }

    @Test
    fun hudStatVisibilityFlags_defaultAllTrueAndPersistIndependently() {
        val initial = repository.settings.value
        assertTrue(initial.hudShowFps)
        assertTrue(initial.hudShowCpu)
        assertTrue(initial.hudShowGpu)
        assertTrue(initial.hudShowBattery)
        assertTrue(initial.hudShowPower)
        assertTrue(initial.hudShowRam)

        repository.setHudShowCpu(false)
        repository.setHudShowRam(false)
        repository.setHudShowPower(false)

        val reloaded = OverlaySettingsRepository(storageDir).settings.value
        assertTrue(reloaded.hudShowFps)
        assertFalse(reloaded.hudShowCpu)
        assertTrue(reloaded.hudShowGpu)
        assertTrue(reloaded.hudShowBattery)
        assertFalse(reloaded.hudShowPower)
        assertFalse(reloaded.hudShowRam)
    }
}
