package com.example.freqdeck.data.repository

import android.content.Context
import com.example.freqdeck.data.model.DeviceTopology
import com.example.freqdeck.data.model.Profile
import com.example.freqdeck.data.preset.RecommendedPresetGenerator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File

class ProfileRepository(private val storageDir: File) {

    constructor(context: Context) : this(context.filesDir)

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val profilesFile: File
        get() = File(storageDir, "profiles.json")

    private val activeProfileFile: File
        get() = File(storageDir, "active_profile.txt")

    private val _profiles = MutableStateFlow<List<Profile>>(emptyList())
    val profiles: StateFlow<List<Profile>> = _profiles.asStateFlow()

    private val _activeProfile = MutableStateFlow<Profile?>(null)
    val activeProfile: StateFlow<Profile?> = _activeProfile.asStateFlow()

    init {
        loadProfiles()
    }

    fun loadProfiles(): List<Profile> {
        if (!storageDir.exists()) {
            storageDir.mkdirs()
        }

        if (!profilesFile.exists()) {
            _profiles.value = emptyList()
            _activeProfile.value = null
            return emptyList()
        }

        val loaded = try {
            val content = profilesFile.readText()
            if (content.isBlank()) {
                emptyList()
            } else {
                json.decodeFromString<List<Profile>>(content)
            }
        } catch (_: Exception) {
            emptyList()
        }

        _profiles.value = loaded

        val activeId = if (activeProfileFile.exists()) {
            activeProfileFile.readText().trim()
        } else {
            null
        }

        val active = loaded.find { it.id == activeId }
            ?: loaded.find { it.isStock }
            ?: loaded.firstOrNull()

        _activeProfile.value = active
        return loaded
    }

    fun saveProfile(profile: Profile) {
        val current = _profiles.value.toMutableList()
        val index = current.indexOfFirst { it.id == profile.id }
        if (index >= 0) {
            current[index] = profile
        } else {
            current.add(profile)
        }

        _profiles.value = current
        if (_activeProfile.value?.id == profile.id) {
            _activeProfile.value = profile
        }

        persistProfiles(current)
    }

    fun deleteProfile(id: String) {
        val current = _profiles.value.filterNot { it.id == id }
        _profiles.value = current

        if (_activeProfile.value?.id == id) {
            val newActive = current.find { it.isStock } ?: current.firstOrNull()
            _activeProfile.value = newActive
            persistActiveProfileId(newActive?.id)
        }

        persistProfiles(current)
    }

    fun setActiveProfileId(id: String) {
        val found = _profiles.value.find { it.id == id }
        _activeProfile.value = found
        persistActiveProfileId(id)
    }

    fun initializeWithRecommendedPresets(topology: DeviceTopology): List<Profile> {
        val presets = RecommendedPresetGenerator.generatePresets(topology)
        _profiles.value = presets

        val stockOrFirst = presets.find { it.isStock } ?: presets.firstOrNull()
        _activeProfile.value = stockOrFirst

        persistProfiles(presets)
        persistActiveProfileId(stockOrFirst?.id)
        return presets
    }

    private fun persistProfiles(list: List<Profile>) {
        try {
            if (!storageDir.exists()) storageDir.mkdirs()
            val content = json.encodeToString(list)
            profilesFile.writeText(content)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun persistActiveProfileId(id: String?) {
        try {
            if (!storageDir.exists()) storageDir.mkdirs()
            if (id != null) {
                activeProfileFile.writeText(id)
            } else if (activeProfileFile.exists()) {
                activeProfileFile.delete()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
