// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import com.tapwing.keyboard.ai.ModelInstallState
import com.tapwing.keyboard.voice.MissingLocalModelNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceDownloadBannerTest {

    private val modelId = "sherpa-fastconformer-de-pc-int8"
    private val notice = MissingLocalModelNotice(
        modelId = modelId,
        displayName = "FastConformer Deutsch (125 MB)",
        approxSizeMb = 125,
        isWeakerFallback = true
    )

    @Test
    fun bannerTransitionsThroughIdleDownloadingExtractingInstalledAndError() {
        val idle = resolveVoiceBannerDownloadState(
            notice = notice,
            trackedModelId = null,
            dismissedModelId = null,
            activeLocale = "de",
            multilingual = false,
            installStates = emptyMap()
        )
        assertTrue(idle is VoiceBannerDownloadState.Idle)
        assertEquals(modelId, idle?.modelId)
        assertEquals(125, (idle as VoiceBannerDownloadState.Idle).approxSizeMb)

        val downloading = resolveVoiceBannerDownloadState(
            notice = notice,
            trackedModelId = modelId,
            dismissedModelId = null,
            activeLocale = "de",
            multilingual = false,
            installStates = mapOf(modelId to ModelInstallState.Downloading(0.42f, 42L, 100L))
        )
        assertTrue(downloading is VoiceBannerDownloadState.Downloading)
        assertEquals(42, (downloading as VoiceBannerDownloadState.Downloading).percent)

        val extracting = resolveVoiceBannerDownloadState(
            notice = null,
            trackedModelId = modelId,
            dismissedModelId = null,
            activeLocale = "de",
            multilingual = false,
            installStates = mapOf(modelId to ModelInstallState.Extracting(0.6f))
        )
        assertTrue(extracting is VoiceBannerDownloadState.Extracting)

        val installed = resolveVoiceBannerDownloadState(
            notice = null,
            trackedModelId = modelId,
            dismissedModelId = null,
            activeLocale = "de",
            multilingual = false,
            installStates = mapOf(modelId to ModelInstallState.Installed("/models/de", 125_000_000L))
        )
        assertTrue(installed is VoiceBannerDownloadState.Installed)

        val error = resolveVoiceBannerDownloadState(
            notice = null,
            trackedModelId = modelId,
            dismissedModelId = null,
            activeLocale = "de",
            multilingual = false,
            installStates = mapOf(modelId to ModelInstallState.Error("Offline"))
        )
        assertTrue(error is VoiceBannerDownloadState.Error)
        assertEquals("Offline", (error as VoiceBannerDownloadState.Error).message)
    }

    @Test
    fun dismissedIdleBannerStaysHiddenWhileActiveDownloadsStayVisible() {
        val dismissedIdle = resolveVoiceBannerDownloadState(
            notice = notice,
            trackedModelId = null,
            dismissedModelId = modelId,
            activeLocale = "de",
            multilingual = false,
            installStates = emptyMap()
        )
        assertNull(dismissedIdle)

        // Installed state without a tracked banner download never triggers an unsolicited banner
        val untrackedInstalled = resolveVoiceBannerDownloadState(
            notice = null,
            trackedModelId = null,
            dismissedModelId = null,
            activeLocale = "de",
            multilingual = false,
            installStates = mapOf(modelId to ModelInstallState.Installed("/models/de", 125_000_000L))
        )
        assertNull(untrackedInstalled)
    }
}
