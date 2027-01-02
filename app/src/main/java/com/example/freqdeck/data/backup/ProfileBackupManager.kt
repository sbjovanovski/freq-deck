package com.example.freqdeck.data.backup

import com.example.freqdeck.data.backend.snapFrequency
import com.example.freqdeck.data.model.CpuPolicy
import com.example.freqdeck.data.model.DeviceTopology
import com.example.freqdeck.data.model.OverlaySettings
import com.example.freqdeck.data.model.Profile
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class ExportedProfileEntry(
    val profile: Profile,
    val gpuRatio: Double? = null
)

@Serializable
data class FreqDeckBackupBundle(
    val schemaVersion: Int = ProfileBackupManager.CURRENT_SCHEMA_VERSION,
    val exportedAtMs: Long = System.currentTimeMillis(),
    val sourceSocModel: String = "Unknown SoC",
    val sourceCpuClusterCount: Int = 0,
    val profiles: List<ExportedProfileEntry> = emptyList(),
    val perAppProfileRules: Map<String, String> = emptyMap(),
    val perAppDefaultProfileId: String? = null,
    val cycleProfileIds: List<String> = emptyList()
)

data class ImportedConfigResult(
    val profiles: List<Profile>,
    val perAppProfileRules: Map<String, String>,
    val perAppDefaultProfileId: String?,
    val cycleProfileIds: List<String>,
    val sourceSocModel: String?,
    val adaptedForDifferentDevice: Boolean,
    val fromZip: Boolean
)

/**
 * Cross-device import/export manager for FreqDeck profiles & rules.
 *
 * Supports both standalone `.json` files and `.zip` archives (`freqdeck-config.json` plus individual
 * per-profile JSON files inside `profiles/`). When exporting, each profile is annotated with per-cluster normalized
 * ratios and a normalized GPU ratio derived from the source device's [DeviceTopology]. When
 * importing onto a different SoC or cluster layout, frequencies are automatically adapted and
 * snapped onto the target device's actual sysfs frequency tables.
 */
object ProfileBackupManager {

    const val CURRENT_SCHEMA_VERSION = 1
    const val ZIP_MAIN_CONFIG_ENTRY = "freqdeck-config.json"

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    fun buildBundle(
        profiles: List<Profile>,
        topology: DeviceTopology?,
        overlaySettings: OverlaySettings? = null,
        includeAppRules: Boolean = true
    ): FreqDeckBackupBundle {
        val enrichedEntries = profiles.map { profile ->
            enrichProfileForExport(profile, topology)
        }
        val exportedIds = profiles.map { it.id }.toSet()
        return FreqDeckBackupBundle(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            exportedAtMs = System.currentTimeMillis(),
            sourceSocModel = topology?.socModel ?: "Unknown SoC",
            sourceCpuClusterCount = topology?.cpuPolicies?.size ?: 0,
            profiles = enrichedEntries,
            perAppProfileRules = if (includeAppRules && overlaySettings != null) {
                overlaySettings.perAppProfileRules.filterValues { it in exportedIds }
            } else {
                emptyMap()
            },
            perAppDefaultProfileId = if (includeAppRules && overlaySettings != null) {
                overlaySettings.perAppDefaultProfileId?.takeIf { it in exportedIds }
            } else {
                null
            },
            cycleProfileIds = if (includeAppRules && overlaySettings != null) {
                overlaySettings.cycleProfileIds.filter { it in exportedIds }
            } else {
                emptyList()
            }
        )
    }

    fun exportToJson(
        profiles: List<Profile>,
        topology: DeviceTopology?,
        overlaySettings: OverlaySettings? = null,
        includeAppRules: Boolean = true
    ): String {
        val bundle = buildBundle(profiles, topology, overlaySettings, includeAppRules)
        return json.encodeToString(bundle)
    }

    fun exportToZipBytes(
        profiles: List<Profile>,
        topology: DeviceTopology?,
        overlaySettings: OverlaySettings? = null,
        includeAppRules: Boolean = true
    ): ByteArray {
        val bundle = buildBundle(profiles, topology, overlaySettings, includeAppRules)
        val mainJson = json.encodeToString(bundle)

        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry(ZIP_MAIN_CONFIG_ENTRY))
            zos.write(mainJson.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            val usedNames = mutableSetOf<String>()
            bundle.profiles.forEachIndexed { index, entry ->
                val rawSlug = entry.profile.name
                    .lowercase()
                    .replace(Regex("[^a-z0-9]+"), "-")
                    .trim('-')
                    .ifBlank { "profile-${index + 1}" }
                var fileName = "$rawSlug.json"
                var suffix = 2
                while (!usedNames.add(fileName)) {
                    fileName = "$rawSlug-$suffix.json"
                    suffix++
                }
                zos.putNextEntry(ZipEntry("profiles/$fileName"))
                zos.write(json.encodeToString(entry).toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    fun importFromBytes(
        bytes: ByteArray,
        targetTopology: DeviceTopology?
    ): ImportedConfigResult {
        require(bytes.isNotEmpty()) { "Selected file is empty." }

        val isZip = bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte())

        val bundle = if (isZip) {
            parseBundleFromZip(bytes)
        } else {
            val text = bytes.toString(StandardCharsets.UTF_8).trim()
            require(text.isNotEmpty()) { "Config file contains no text." }
            parseBundleFromJson(text)
        }

        require(bundle.profiles.isNotEmpty()) { "No profiles found in config file." }

        val sameHardware = targetTopology != null &&
            bundle.sourceSocModel.isNotBlank() &&
            bundle.sourceSocModel != "Unknown SoC" &&
            bundle.sourceSocModel.equals(targetTopology.socModel, ignoreCase = true) &&
            (bundle.sourceCpuClusterCount == 0 || bundle.sourceCpuClusterCount == targetTopology.cpuPolicies.size)

        val adaptedProfiles = if (targetTopology != null) {
            bundle.profiles.map { entry ->
                adaptEntryToTopology(
                    entry = entry,
                    targetTopology = targetTopology,
                    preferExactFrequencies = sameHardware
                )
            }
        } else {
            bundle.profiles.map { it.profile }
        }

        val adaptedForDifferentDevice = targetTopology != null &&
            !sameHardware &&
            bundle.sourceSocModel.isNotBlank() &&
            bundle.sourceSocModel != "Unknown SoC"

        return ImportedConfigResult(
            profiles = adaptedProfiles,
            perAppProfileRules = bundle.perAppProfileRules,
            perAppDefaultProfileId = bundle.perAppDefaultProfileId,
            cycleProfileIds = bundle.cycleProfileIds,
            sourceSocModel = bundle.sourceSocModel.takeIf { it.isNotBlank() && it != "Unknown SoC" },
            adaptedForDifferentDevice = adaptedForDifferentDevice,
            fromZip = isZip
        )
    }

    private fun parseBundleFromZip(bytes: ByteArray): FreqDeckBackupBundle {
        var mainBundleJson: String? = null
        val individualJsons = mutableListOf<String>()

        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory && entry.name.endsWith(".json", ignoreCase = true)) {
                    val content = zis.readBytes().toString(StandardCharsets.UTF_8).trim()
                    if (content.isNotEmpty()) {
                        val baseName = entry.name.substringAfterLast('/')
                        if (baseName.equals(ZIP_MAIN_CONFIG_ENTRY, ignoreCase = true)) {
                            mainBundleJson = content
                        } else {
                            individualJsons.add(content)
                        }
                    }
                }
                zis.closeEntry()
            }
        }

        if (mainBundleJson != null) {
            return parseBundleFromJson(mainBundleJson!!)
        }

        val collectedEntries = mutableListOf<ExportedProfileEntry>()
        for (raw in individualJsons) {
            runCatching { parseBundleFromJson(raw) }.getOrNull()?.let { parsed ->
                collectedEntries.addAll(parsed.profiles)
            }
        }

        require(collectedEntries.isNotEmpty()) {
            "ZIP archive does not contain a valid FreqDeck JSON config."
        }
        return FreqDeckBackupBundle(profiles = collectedEntries)
    }

    private fun parseBundleFromJson(rawJson: String): FreqDeckBackupBundle {
        // 1. Primary format: FreqDeckBackupBundle
        runCatching {
            val parsed = json.decodeFromString<FreqDeckBackupBundle>(rawJson)
            if (parsed.profiles.isNotEmpty()) return parsed
        }

        // 2. Fallback: Single ExportedProfileEntry
        runCatching {
            val entry = json.decodeFromString<ExportedProfileEntry>(rawJson)
            return FreqDeckBackupBundle(profiles = listOf(entry))
        }

        // 3. Fallback: Raw List<Profile> (e.g., profiles.json directly)
        runCatching {
            val list = json.decodeFromString<List<Profile>>(rawJson)
            if (list.isNotEmpty()) {
                return FreqDeckBackupBundle(profiles = list.map { ExportedProfileEntry(profile = it) })
            }
        }

        // 4. Fallback: Single raw Profile object
        runCatching {
            val single = json.decodeFromString<Profile>(rawJson)
            return FreqDeckBackupBundle(profiles = listOf(ExportedProfileEntry(profile = single)))
        }

        throw IllegalArgumentException("Unsupported or corrupted FreqDeck JSON config.")
    }

    private fun enrichProfileForExport(
        profile: Profile,
        topology: DeviceTopology?
    ): ExportedProfileEntry {
        if (topology == null) {
            return ExportedProfileEntry(profile = profile)
        }

        val ratios = profile.normalizedRatios.toMutableMap()
        for (policy in topology.cpuPolicies) {
            val freq = profile.cpuMaxFreqsKhz[policy.policyId] ?: continue
            val ratio = computeRatio(freq, policy.minFreqKhz, policy.maxFreqKhz)
            ratios[policy.rank] = ratio
        }

        val gpuFreqs = topology.gpuTopology.availableFreqsHz
        val gpuRatio = if (profile.gpuMaxFreqHz != null && gpuFreqs.isNotEmpty()) {
            val gpuMin = gpuFreqs.minOrNull() ?: 0L
            val gpuMax = gpuFreqs.maxOrNull() ?: 0L
            computeRatio(profile.gpuMaxFreqHz, gpuMin, gpuMax)
        } else if (profile.isStock) {
            1.0
        } else {
            null
        }

        return ExportedProfileEntry(
            profile = profile.copy(normalizedRatios = ratios),
            gpuRatio = gpuRatio
        )
    }

    private fun adaptEntryToTopology(
        entry: ExportedProfileEntry,
        targetTopology: DeviceTopology,
        preferExactFrequencies: Boolean
    ): Profile {
        val src = entry.profile

        if (src.isStock) {
            val stockMaxCpu = targetTopology.cpuPolicies.associate { it.policyId to it.maxFreqKhz }
            val stockMinCpu = targetTopology.cpuPolicies.associate { it.policyId to it.minFreqKhz }
            val stockGpu = targetTopology.gpuTopology.availableFreqsHz.maxOrNull()
            return src.copy(
                cpuMaxFreqsKhz = stockMaxCpu,
                cpuMinFreqsKhz = stockMinCpu,
                gpuMaxFreqHz = stockGpu,
                fpsLimit = null,
                lockSysfsNodes = false
            )
        }

        val targetPolicies = targetTopology.cpuPolicies.sortedBy { it.rank }
        val newMaxCpu = mutableMapOf<Int, Long>()
        val newMinCpu = mutableMapOf<Int, Long>()
        val newRatios = mutableMapOf<Int, Double>()

        val sortedSourceRatioEntries = src.normalizedRatios.entries.sortedBy { it.key }
        val allTargetPolicyIdsMatch = targetPolicies.isNotEmpty() &&
            targetPolicies.all { it.policyId in src.cpuMaxFreqsKhz }

        for ((idx, policy) in targetPolicies.withIndex()) {
            val exactMax = src.cpuMaxFreqsKhz[policy.policyId]
            val useExact = preferExactFrequencies && exactMax != null ||
                (sortedSourceRatioEntries.isEmpty() && allTargetPolicyIdsMatch && exactMax != null)

            val resolvedMaxKhz = if (useExact && exactMax != null) {
                snapFrequency(exactMax, policy.availableFreqsKhz)
            } else {
                val ratio = resolveRatioForTargetCluster(
                    targetIndex = idx,
                    targetClusterCount = targetPolicies.size,
                    sourceRatios = sortedSourceRatioEntries,
                    fallbackExactFreq = exactMax,
                    targetPolicy = policy
                )
                val targetKhz = (policy.minFreqKhz + ratio * (policy.maxFreqKhz - policy.minFreqKhz)).toLong()
                snapFrequency(targetKhz, policy.availableFreqsKhz)
            }

            val resolvedMinKhz = if (preferExactFrequencies && src.cpuMinFreqsKhz[policy.policyId] != null) {
                snapFrequency(src.cpuMinFreqsKhz[policy.policyId]!!, policy.availableFreqsKhz)
                    .coerceAtMost(resolvedMaxKhz)
            } else {
                policy.minFreqKhz.coerceAtMost(resolvedMaxKhz)
            }

            newMaxCpu[policy.policyId] = resolvedMaxKhz
            newMinCpu[policy.policyId] = resolvedMinKhz
            newRatios[policy.rank] = computeRatio(resolvedMaxKhz, policy.minFreqKhz, policy.maxFreqKhz)
        }

        val gpuFreqs = targetTopology.gpuTopology.availableFreqsHz
        val newGpuMaxHz = if (gpuFreqs.isNotEmpty()) {
            val gpuMin = gpuFreqs.minOrNull() ?: 0L
            val gpuMax = gpuFreqs.maxOrNull() ?: 0L
            when {
                preferExactFrequencies && src.gpuMaxFreqHz != null -> {
                    snapFrequency(src.gpuMaxFreqHz, gpuFreqs)
                }
                entry.gpuRatio != null -> {
                    val clampedRatio = entry.gpuRatio.coerceIn(0.0, 1.0)
                    val targetHz = (gpuMin + clampedRatio * (gpuMax - gpuMin)).toLong()
                    snapFrequency(targetHz, gpuFreqs)
                }
                src.gpuMaxFreqHz != null -> {
                    snapFrequency(src.gpuMaxFreqHz, gpuFreqs)
                }
                else -> null
            }
        } else {
            src.gpuMaxFreqHz
        }

        return src.copy(
            cpuMaxFreqsKhz = newMaxCpu,
            cpuMinFreqsKhz = newMinCpu,
            gpuMaxFreqHz = newGpuMaxHz,
            normalizedRatios = newRatios
        )
    }

    private fun resolveRatioForTargetCluster(
        targetIndex: Int,
        targetClusterCount: Int,
        sourceRatios: List<Map.Entry<Int, Double>>,
        fallbackExactFreq: Long?,
        targetPolicy: CpuPolicy
    ): Double {
        if (sourceRatios.isNotEmpty()) {
            if (sourceRatios.size == 1) {
                return sourceRatios.first().value.coerceIn(0.0, 1.0)
            }
            // Map target cluster rank [0..targetClusterCount-1] smoothly across source cluster ranks
            val normalizedPos = if (targetClusterCount <= 1) {
                0.5
            } else {
                targetIndex.toDouble() / (targetClusterCount - 1).toDouble()
            }
            val scaledPos = normalizedPos * (sourceRatios.size - 1).toDouble()
            val lo = scaledPos.toInt().coerceIn(0, sourceRatios.lastIndex)
            val hi = (lo + 1).coerceIn(0, sourceRatios.lastIndex)
            val frac = scaledPos - lo
            val interpolated = sourceRatios[lo].value * (1.0 - frac) + sourceRatios[hi].value * frac
            return interpolated.coerceIn(0.0, 1.0)
        }

        if (fallbackExactFreq != null) {
            return computeRatio(fallbackExactFreq, targetPolicy.minFreqKhz, targetPolicy.maxFreqKhz)
        }
        return 1.0
    }

    private fun computeRatio(value: Long, min: Long, max: Long): Double {
        if (max <= min) return 1.0
        return ((value - min).toDouble() / (max - min).toDouble()).coerceIn(0.0, 1.0)
    }
}
