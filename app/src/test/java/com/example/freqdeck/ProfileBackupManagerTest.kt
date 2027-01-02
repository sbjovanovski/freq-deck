package com.example.freqdeck

import com.example.freqdeck.data.backend.MockSysfsBackend
import com.example.freqdeck.data.backend.MockTopologyType
import com.example.freqdeck.data.backup.ProfileBackupManager
import com.example.freqdeck.data.model.OverlaySettings
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.data.preset.RecommendedPresetGenerator
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

class ProfileBackupManagerTest {

    @Test
    fun exportAndImportJson_sameDevice_preservesExactClocksAndRules() {
        val topology = MockSysfsBackend.getMockTopology(MockTopologyType.THREE_CLUSTER)
        val presets = RecommendedPresetGenerator.generatePresets(topology)
        val settings = OverlaySettings(
            perAppProfileRules = mapOf("com.miHoYo.GenshinImpact" to "preset_performance"),
            perAppDefaultProfileId = "preset_balanced",
            cycleProfileIds = listOf("preset_balanced", "preset_low")
        )

        val jsonText = ProfileBackupManager.exportToJson(
            profiles = presets,
            topology = topology,
            overlaySettings = settings,
            includeAppRules = true
        )

        val imported = ProfileBackupManager.importFromBytes(
            bytes = jsonText.toByteArray(Charsets.UTF_8),
            targetTopology = topology
        )

        assertFalse(imported.fromZip)
        assertFalse(imported.adaptedForDifferentDevice)
        assertEquals(presets.size, imported.profiles.size)
        assertEquals(mapOf("com.miHoYo.GenshinImpact" to "preset_performance"), imported.perAppProfileRules)
        assertEquals("preset_balanced", imported.perAppDefaultProfileId)
        assertEquals(listOf("preset_balanced", "preset_low"), imported.cycleProfileIds)

        val origBalanced = presets.first { it.id == "preset_balanced" }
        val impBalanced = imported.profiles.first { it.id == "preset_balanced" }
        assertEquals(origBalanced.cpuMaxFreqsKhz, impBalanced.cpuMaxFreqsKhz)
        assertEquals(origBalanced.gpuMaxFreqHz, impBalanced.gpuMaxFreqHz)
        assertEquals(origBalanced.fpsLimit, impBalanced.fpsLimit)
    }

    @Test
    fun exportAndImportZip_crossDevice_adaptsTwoClusterProfilesToThreeClusterTopology() {
        val sourceTopology = MockSysfsBackend.getMockTopology(MockTopologyType.TWO_CLUSTER)
        val targetTopology = MockSysfsBackend.getMockTopology(MockTopologyType.THREE_CLUSTER)
        val sourcePresets = RecommendedPresetGenerator.generatePresets(sourceTopology)

        val zipBytes = ProfileBackupManager.exportToZipBytes(
            profiles = sourcePresets,
            topology = sourceTopology,
            overlaySettings = OverlaySettings(),
            includeAppRules = true
        )

        // Verify ZIP contains main config + individual profiles/*.json entries
        val entryNames = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryNames.add(entry.name)
                zis.closeEntry()
            }
        }
        assertTrue(ProfileBackupManager.ZIP_MAIN_CONFIG_ENTRY in entryNames)
        assertTrue(entryNames.count { it.startsWith("profiles/") && it.endsWith(".json") } == sourcePresets.size)

        val imported = ProfileBackupManager.importFromBytes(
            bytes = zipBytes,
            targetTopology = targetTopology
        )

        assertTrue(imported.fromZip)
        assertTrue(imported.adaptedForDifferentDevice)
        assertEquals(sourceTopology.socModel, imported.sourceSocModel)
        assertEquals(sourcePresets.size, imported.profiles.size)

        // Every adapted profile must have valid policy IDs & snapped frequencies on target 3-cluster topology
        val targetPolicyIds = targetTopology.cpuPolicies.map { it.policyId }.toSet()
        for (profile in imported.profiles) {
            assertEquals(targetPolicyIds, profile.cpuMaxFreqsKhz.keys)
            for (policy in targetTopology.cpuPolicies) {
                val maxKhz = profile.cpuMaxFreqsKhz[policy.policyId]
                assertNotNull(maxKhz)
                assertTrue(
                    "Adapted freq $maxKhz should be in ${policy.availableFreqsKhz}",
                    maxKhz in policy.availableFreqsKhz
                )
            }
            val gpuHz = profile.gpuMaxFreqHz
            assertNotNull(gpuHz)
            assertTrue(
                "Adapted GPU freq $gpuHz should be in ${targetTopology.gpuTopology.availableFreqsHz}",
                gpuHz in targetTopology.gpuTopology.availableFreqsHz
            )
        }

        // Stock profile on new device should restore target device's 100% stock clocks
        val importedStock = imported.profiles.first { it.isStock }
        assertEquals(3360000L, importedStock.cpuMaxFreqsKhz[7])
        assertEquals(680000000L, importedStock.gpuMaxFreqHz)
    }

    @Test
    fun importJson_supportsSingleRawProfileFallback() {
        val topology = MockSysfsBackend.getMockTopology(MockTopologyType.THREE_CLUSTER)
        val rawProfile = Profile(
            id = "custom_1",
            name = "Custom Gaming",
            description = "Hand-tuned",
            accentColorHex = "#00BCD4",
            iconTag = "speed",
            cpuMaxFreqsKhz = mapOf(0 to 1500000L, 4 to 2200000L, 7 to 2800000L),
            gpuMaxFreqHz = 600000000L,
            fpsLimit = 90
        )
        val rawJson = Json.encodeToString(rawProfile)

        val imported = ProfileBackupManager.importFromBytes(
            bytes = rawJson.toByteArray(Charsets.UTF_8),
            targetTopology = topology
        )

        assertEquals(1, imported.profiles.size)
        assertEquals("Custom Gaming", imported.profiles.first().name)
        assertEquals(1500000L, imported.profiles.first().cpuMaxFreqsKhz[0])
        assertEquals(2800000L, imported.profiles.first().cpuMaxFreqsKhz[7])
        assertEquals(600000000L, imported.profiles.first().gpuMaxFreqHz)
    }
}
