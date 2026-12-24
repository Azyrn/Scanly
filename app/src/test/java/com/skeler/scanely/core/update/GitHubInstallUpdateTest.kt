package com.skeler.scanely.core.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubInstallUpdateTest {

    private val play = "com.android.vending"
    private val browserInstall = "com.google.android.packageinstaller"

    @Test fun `an APK from GitHub looks for a release when Play offers nothing`() {
        assertTrue(looksForGitHubRelease(PlayUpdateState.None, browserInstall, debug = false))
        assertTrue(looksForGitHubRelease(PlayUpdateState.None, installer = null, debug = false))
    }

    // GitHub can publish a version before Play finishes reviewing it.
    @Test fun `an install from Play never does`() {
        assertFalse(looksForGitHubRelease(PlayUpdateState.None, play, debug = false))
    }

    @Test fun `Play's own offer or download wins`() {
        listOf(PlayUpdateState.Available, PlayUpdateState.Downloading(null), PlayUpdateState.Downloaded).forEach {
            assertFalse(looksForGitHubRelease(it, browserInstall, debug = false))
        }
    }

    // Debug builds have no Play listing to send anyone to.
    @Test fun `debug builds do not`() {
        assertFalse(looksForGitHubRelease(PlayUpdateState.None, browserInstall, debug = true))
    }
}
