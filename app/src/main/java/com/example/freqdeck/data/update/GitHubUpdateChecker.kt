package com.example.freqdeck.data.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

@Serializable
private data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String? = null,
    val body: String? = null,
    @SerialName("html_url") val htmlUrl: String = "",
    @SerialName("published_at") val publishedAt: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAssetDto> = emptyList()
)

@Serializable
private data class GitHubAssetDto(
    val name: String = "",
    val size: Long = 0L,
    @SerialName("browser_download_url") val browserDownloadUrl: String = ""
)

data class UpdateInfo(
    val currentVersion: String,
    val latestVersion: String,
    val releaseName: String,
    val releaseNotes: String,
    val releaseUrl: String,
    val apkDownloadUrl: String?,
    val apkFileName: String?,
    val apkSizeBytes: Long?,
    val publishedAt: String?
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val info: UpdateInfo) : UpdateCheckResult
    data class UpToDate(val currentVersion: String, val latestVersion: String, val releaseUrl: String) : UpdateCheckResult
    data class NoReleasesYet(val repoUrl: String) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

object GitHubUpdateChecker {

    const val REPO_OWNER = "sbjovanovski"
    const val REPO_NAME = "freq-deck"
    const val REPO_SLUG = "$REPO_OWNER/$REPO_NAME"
    const val RELEASES_PAGE_URL = "https://github.com/$REPO_SLUG/releases"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/$REPO_SLUG/releases/latest"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /**
     * Checks the official GitHub repository's latest release tag against the currently
     * installed build's Git tag (e.g. `v0.1.0` -> `v0.1.1`).
     */
    suspend fun checkForUpdates(currentGitTag: String): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(LATEST_RELEASE_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "FreqDeck-Android/$currentGitTag")
                .build()

            client.newCall(request).execute().use { response ->
                if (response.code == 404) {
                    return@withContext UpdateCheckResult.NoReleasesYet(RELEASES_PAGE_URL)
                }
                if (!response.isSuccessful) {
                    return@withContext UpdateCheckResult.Error("GitHub API error (HTTP ${response.code})")
                }

                val bodyStr = response.body.string()
                if (bodyStr.isBlank()) {
                    return@withContext UpdateCheckResult.Error("Empty response from GitHub")
                }

                val dto = json.decodeFromString<GitHubReleaseDto>(bodyStr)
                val latestTag = dto.tagName.trim()
                if (latestTag.isBlank()) {
                    return@withContext UpdateCheckResult.NoReleasesYet(RELEASES_PAGE_URL)
                }

                val releaseUrl = dto.htmlUrl.ifBlank { RELEASES_PAGE_URL }
                val apkAsset = dto.assets.firstOrNull { asset ->
                    asset.name.endsWith(".apk", ignoreCase = true) &&
                        asset.browserDownloadUrl.isNotBlank()
                }

                if (isNewerVersion(latestTag, currentGitTag)) {
                    UpdateCheckResult.UpdateAvailable(
                        UpdateInfo(
                            currentVersion = normalizeVersionDisplay(currentGitTag),
                            latestVersion = normalizeVersionDisplay(latestTag),
                            releaseName = dto.name?.takeIf { it.isNotBlank() } ?: latestTag,
                            releaseNotes = dto.body?.trim().orEmpty().ifBlank { "No release notes provided." },
                            releaseUrl = releaseUrl,
                            apkDownloadUrl = apkAsset?.browserDownloadUrl,
                            apkFileName = apkAsset?.name,
                            apkSizeBytes = apkAsset?.size?.takeIf { it > 0L },
                            publishedAt = dto.publishedAt
                        )
                    )
                } else {
                    UpdateCheckResult.UpToDate(
                        currentVersion = normalizeVersionDisplay(currentGitTag),
                        latestVersion = normalizeVersionDisplay(latestTag),
                        releaseUrl = releaseUrl
                    )
                }
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error("Update check failed: ${e.localizedMessage ?: "Network error"}")
        }
    }

    suspend fun downloadApk(
        context: Context,
        downloadUrl: String,
        fileName: String,
        onProgress: (Float) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, "updates").apply {
            if (!exists()) mkdirs()
        }
        // Clean previous cached APKs so cache doesn't grow
        updatesDir.listFiles()?.forEach { runCatching { it.delete() } }

        val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .let { if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk" }
        val targetFile = File(updatesDir, safeName)

        val request = Request.Builder()
            .url(downloadUrl)
            .header("User-Agent", "FreqDeck-Android")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Download failed (HTTP ${response.code})")
            }
            val body = response.body
            val totalBytes = body.contentLength()

            body.byteStream().use { input ->
                FileOutputStream(targetFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var downloaded = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (totalBytes > 0L) {
                            onProgress((downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                    output.flush()
                }
            }
        }

        onProgress(1f)
        targetFile
    }

    fun createInstallIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * Compares semantic versions (ignoring leading 'v'/'V' and comparing numeric components).
     * Returns true strictly when [latestTag] represents a newer version than [currentVersion].
     */
    fun isNewerVersion(latestTag: String, currentVersion: String): Boolean {
        val latest = parseVersionParts(latestTag)
        val current = parseVersionParts(currentVersion)
        val maxLen = maxOf(latest.numeric.size, current.numeric.size)
        for (i in 0 until maxLen) {
            val l = latest.numeric.getOrElse(i) { 0 }
            val c = current.numeric.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        // Stable release (no pre-release suffix) is newer than pre-release of same numeric version
        if (latest.isPreRelease != current.isPreRelease) {
            return !latest.isPreRelease
        }
        return false
    }

    private data class ParsedVersion(val numeric: List<Int>, val isPreRelease: Boolean)

    private fun parseVersionParts(raw: String): ParsedVersion {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        val dashIdx = cleaned.indexOf('-')
        val numericPart = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
        val isPreRelease = dashIdx >= 0
        val parts = numericPart.split(".")
            .map { segment -> segment.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        return ParsedVersion(parts, isPreRelease)
    }

    private fun normalizeVersionDisplay(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("v", ignoreCase = true)) trimmed else "v$trimmed"
    }
}
