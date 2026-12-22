package com.example.freqdeck

import com.example.freqdeck.data.backend.MockSysfsBackend
import com.example.freqdeck.data.backend.MockTopologyType
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.data.repository.ProfileRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProfileRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var storageDir: File
    private lateinit var repository: ProfileRepository

    @Before
    fun setup() {
        storageDir = tempFolder.newFolder("profiles_test")
        repository = ProfileRepository(storageDir)
    }

    @Test
    fun initialLoad_whenEmpty_returnsEmptyList() {
        val loaded = repository.loadProfiles()
        assertTrue(loaded.isEmpty())
        assertTrue(repository.profiles.value.isEmpty())
        assertNull(repository.activeProfile.value)
    }

    @Test
    fun initializeWithRecommendedPresets_savesPresetsAndSetsActiveProfile() {
        val topology = MockSysfsBackend.getMockTopology(MockTopologyType.THREE_CLUSTER)
        val presets = repository.initializeWithRecommendedPresets(topology)

        assertEquals(5, presets.size)
        assertEquals(5, repository.profiles.value.size)

        val active = repository.activeProfile.value
        assertNotNull(active)
        assertTrue(active!!.isStock)

        // Verify files created on disk
        val profilesFile = File(storageDir, "profiles.json")
        val activeFile = File(storageDir, "active_profile.txt")

        assertTrue(profilesFile.exists())
        assertTrue(activeFile.exists())
        assertEquals(active.id, activeFile.readText().trim())

        // Test loading from a new repository instance pointing to same storageDir
        val newRepo = ProfileRepository(storageDir)
        assertEquals(5, newRepo.profiles.value.size)
        assertEquals(active.id, newRepo.activeProfile.value?.id)
    }

    @Test
    fun saveProfile_addsOrUpdatesProfileAndPersists() {
        val topology = MockSysfsBackend.getMockTopology(MockTopologyType.TWO_CLUSTER)
        repository.initializeWithRecommendedPresets(topology)

        val customProfile = Profile(
            id = "custom_1",
            name = "Custom Gaming",
            description = "High clocks for gaming",
            accentColorHex = "#FF0000",
            iconTag = "gamepad",
            cpuMaxFreqsKhz = mapOf(0 to 1804800L, 6 to 3187200L),
            gpuMaxFreqHz = 670000000L
        )

        repository.saveProfile(customProfile)
        assertEquals(6, repository.profiles.value.size)

        val retrieved = repository.profiles.value.find { it.id == "custom_1" }
        assertNotNull(retrieved)
        assertEquals("Custom Gaming", retrieved?.name)

        // Update profile
        val updatedProfile = customProfile.copy(name = "Custom Gaming Overclocked")
        repository.saveProfile(updatedProfile)

        assertEquals(6, repository.profiles.value.size)
        val updatedRetrieved = repository.profiles.value.find { it.id == "custom_1" }
        assertEquals("Custom Gaming Overclocked", updatedRetrieved?.name)
    }

    @Test
    fun deleteProfile_removesProfileAndUpdatesActiveIfDeleted() {
        val topology = MockSysfsBackend.getMockTopology(MockTopologyType.TWO_CLUSTER)
        repository.initializeWithRecommendedPresets(topology)

        val customProfile = Profile(
            id = "custom_2",
            name = "Temporary Profile",
            description = "To be deleted",
            accentColorHex = "#CCCCCC",
            iconTag = "delete",
            cpuMaxFreqsKhz = mapOf(0 to 1000000L)
        )

        repository.saveProfile(customProfile)
        repository.setActiveProfileId("custom_2")
        assertEquals("custom_2", repository.activeProfile.value?.id)

        // Delete active custom profile
        repository.deleteProfile("custom_2")

        assertEquals(5, repository.profiles.value.size)
        assertNull(repository.profiles.value.find { it.id == "custom_2" })

        // Active profile should fall back to Stock or another remaining profile
        assertNotNull(repository.activeProfile.value)
        assertTrue(repository.activeProfile.value?.id != "custom_2")
    }

    @Test
    fun setActiveProfileId_updatesActiveProfileStateFlowAndPersists() {
        val topology = MockSysfsBackend.getMockTopology(MockTopologyType.THREE_CLUSTER)
        repository.initializeWithRecommendedPresets(topology)

        repository.setActiveProfileId("preset_ultra_low")
        assertEquals("preset_ultra_low", repository.activeProfile.value?.id)

        // Verify persisted active ID
        val activeFile = File(storageDir, "active_profile.txt")
        assertEquals("preset_ultra_low", activeFile.readText().trim())
    }
}
