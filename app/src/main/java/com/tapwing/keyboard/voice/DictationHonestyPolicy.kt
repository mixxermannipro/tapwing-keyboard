// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.LocalModelSpec
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceProcessingMode

enum class DictationPrivacyOrigin {
    LOCAL_MODEL,
    ANDROID_ON_DEVICE,
    ANDROID_SYSTEM_MAY_USE_CLOUD,
    EXPLICIT_CLOUD
}

data class MissingLocalModelNotice(
    val modelId: String,
    val displayName: String,
    val approxSizeMb: Int,
    val isWeakerFallback: Boolean
)

data class DictationHonestyStatus(
    val origin: DictationPrivacyOrigin,
    val mayUseCloud: Boolean,
    val missingModelNotice: MissingLocalModelNotice?
)

/**
 * Pure policy computing honest voice dictation privacy & model status so users always see:
 * 1) whether dictation runs strictly on-device or via Android system speech (may use cloud),
 * 2) which recommended local model is missing, its size in MB, and that fallback is weaker.
 */
object DictationHonestyPolicy {

    fun evaluate(
        isLocalModelActive: Boolean,
        isAndroidOffline: Boolean,
        isExplicitCloud: Boolean,
        isSystemSpeechFallback: Boolean,
        prefs: TapwingPrefs,
        recommendedModel: LocalModelSpec,
        hasInstalledLocalModel: Boolean
    ): DictationHonestyStatus {
        val origin = when {
            isLocalModelActive -> DictationPrivacyOrigin.LOCAL_MODEL
            isExplicitCloud -> DictationPrivacyOrigin.EXPLICIT_CLOUD
            isAndroidOffline -> DictationPrivacyOrigin.ANDROID_ON_DEVICE
            isSystemSpeechFallback -> DictationPrivacyOrigin.ANDROID_SYSTEM_MAY_USE_CLOUD
            hasInstalledLocalModel -> DictationPrivacyOrigin.LOCAL_MODEL
            else -> DictationPrivacyOrigin.ANDROID_SYSTEM_MAY_USE_CLOUD
        }
        val mayUseCloud = origin == DictationPrivacyOrigin.ANDROID_SYSTEM_MAY_USE_CLOUD ||
            origin == DictationPrivacyOrigin.EXPLICIT_CLOUD
        val missingNotice = if (!hasInstalledLocalModel && prefs.voiceProcessingMode != VoiceProcessingMode.BEST_QUALITY) {
            MissingLocalModelNotice(
                modelId = recommendedModel.id,
                displayName = recommendedModel.displayName,
                approxSizeMb = recommendedModel.approxSizeMb,
                isWeakerFallback = !isExplicitCloud
            )
        } else {
            null
        }
        return DictationHonestyStatus(
            origin = origin,
            mayUseCloud = mayUseCloud,
            missingModelNotice = missingNotice
        )
    }
}
