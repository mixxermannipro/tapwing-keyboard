// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.ModelInstallState
import com.tapwing.keyboard.voice.MissingLocalModelNotice
import kotlin.math.roundToInt

/**
 * Pure UI state for the 1-click offline dictation download banner shown above/inside the keyboard strip.
 */
sealed interface VoiceBannerDownloadState {
    val modelId: String
    val displayName: String

    data class Idle(
        override val modelId: String,
        override val displayName: String,
        val approxSizeMb: Int
    ) : VoiceBannerDownloadState

    data class Downloading(
        override val modelId: String,
        override val displayName: String,
        val progress: Float,
        val percent: Int
    ) : VoiceBannerDownloadState

    data class Extracting(
        override val modelId: String,
        override val displayName: String,
        val progress: Float
    ) : VoiceBannerDownloadState

    data class Installed(
        override val modelId: String,
        override val displayName: String
    ) : VoiceBannerDownloadState

    data class Error(
        override val modelId: String,
        override val displayName: String,
        val message: String
    ) : VoiceBannerDownloadState
}

internal fun resolveVoiceBannerDownloadState(
    notice: MissingLocalModelNotice?,
    trackedModelId: String?,
    dismissedModelId: String?,
    activeLocale: String,
    multilingual: Boolean,
    installStates: Map<String, ModelInstallState>
): VoiceBannerDownloadState? {
    val targetSpec = trackedModelId?.let(LocalModelCatalog::findById)
        ?: notice?.modelId?.let(LocalModelCatalog::findById)
        ?: if (notice != null) LocalModelCatalog.recommendedForLocale(activeLocale, multilingual) else null
        ?: return null

    val modelId = targetSpec.id
    val rawName = if (notice != null && notice.modelId == modelId) notice.displayName else targetSpec.displayName
    val cleanName = rawName.substringBefore(" (").ifBlank { rawName }
    val approxSizeMb = if (notice != null && notice.modelId == modelId) notice.approxSizeMb else targetSpec.approxSizeMb
    val installState = installStates[modelId]

    if (dismissedModelId == modelId &&
        installState !is ModelInstallState.Downloading &&
        installState !is ModelInstallState.Extracting &&
        installState !is ModelInstallState.Installed
    ) {
        return null
    }

    return when (installState) {
        is ModelInstallState.Downloading -> {
            val clamped = installState.progress.coerceIn(0f, 1f)
            VoiceBannerDownloadState.Downloading(
                modelId = modelId,
                displayName = cleanName,
                progress = clamped,
                percent = (clamped * 100f).roundToInt().coerceIn(0, 100)
            )
        }
        is ModelInstallState.Extracting -> VoiceBannerDownloadState.Extracting(
            modelId = modelId,
            displayName = cleanName,
            progress = installState.progress.coerceIn(0f, 1f)
        )
        is ModelInstallState.Installed -> if (trackedModelId == modelId) {
            VoiceBannerDownloadState.Installed(
                modelId = modelId,
                displayName = cleanName
            )
        } else {
            null
        }
        is ModelInstallState.Error -> VoiceBannerDownloadState.Error(
            modelId = modelId,
            displayName = cleanName,
            message = installState.message
        )
        is ModelInstallState.NotInstalled, null -> if (notice != null) {
            VoiceBannerDownloadState.Idle(
                modelId = modelId,
                displayName = cleanName,
                approxSizeMb = approxSizeMb
            )
        } else {
            null
        }
    }
}
