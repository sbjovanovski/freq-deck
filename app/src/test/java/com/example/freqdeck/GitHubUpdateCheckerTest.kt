package com.example.freqdeck

import com.example.freqdeck.data.update.GitHubUpdateChecker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubUpdateCheckerTest {

    @Test
    fun isNewerVersion_handlesStandardSemanticVersions() {
        assertTrue(GitHubUpdateChecker.isNewerVersion("v0.1.1", "v0.1.0"))
        assertFalse(GitHubUpdateChecker.isNewerVersion("v0.1.0", "v0.1.0"))
        assertTrue(GitHubUpdateChecker.isNewerVersion("v1.0.1", "1.0"))
        assertTrue(GitHubUpdateChecker.isNewerVersion("v1.1.0", "1.0.9"))
        assertTrue(GitHubUpdateChecker.isNewerVersion("2.0.0", "v1.9.9"))
        assertFalse(GitHubUpdateChecker.isNewerVersion("v1.0.0", "1.0"))
        assertFalse(GitHubUpdateChecker.isNewerVersion("v1.0.0", "v1.0.0"))
        assertFalse(GitHubUpdateChecker.isNewerVersion("v0.9.9", "1.0.0"))
    }

    @Test
    fun isNewerVersion_handlesPreReleases() {
        assertTrue(GitHubUpdateChecker.isNewerVersion("v1.2.0", "1.2.0-beta1"))
        assertFalse(GitHubUpdateChecker.isNewerVersion("v1.2.0-beta1", "1.2.0"))
        assertTrue(GitHubUpdateChecker.isNewerVersion("v1.2.0-rc1", "1.1.0"))
    }
}
