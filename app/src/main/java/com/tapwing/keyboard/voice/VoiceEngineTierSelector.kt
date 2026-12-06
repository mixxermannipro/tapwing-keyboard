// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.data.VoiceEngineTierPreference

internal data class VoiceDeviceCapabilities(
    val totalRamGb: Int,
    val isPowerSaveMode: Boolean,
    val isThermalThrottled: Boolean,
    val isNetworkAvailable: Boolean,
    val hasGeminiNanoPrompt: Boolean,
    val hasInstalledAudioLlm: Boolean,
    val hasInstalledLocalLlm: Boolean,
    val hasInstalledLocalStt: Boolean,
    val hasConsentedCloudKey: Boolean,
    val isPrivateOrIncognito: Boolean
)

internal enum class ResolvedVoiceTier {
    CLOUD,
    LOCAL_AUDIO_LLM,
    GEMINI_NANO,
    LOCAL_PLUS,
    LOCAL_BASIC
}

/**
 * Selects the optimal dictation / intent-edit engine tier and builds a cascading
 * offline-safe fallback chain based on device RAM, battery-saver, thermals,
 * network availability, consent, and installed on-device models.
 */
internal object VoiceEngineTierSelector {

    fun resolveFallbackChain(
        preference: VoiceEngineTierPreference,
        caps: VoiceDeviceCapabilities,
        preferCloudWhenAuto: Boolean = false
    ): List<ResolvedVoiceTier> {
        val cloudAllowed = !caps.isPrivateOrIncognito &&
            caps.isNetworkAvailable &&
            caps.hasConsentedCloudKey
        val audioLlmEligible = caps.hasInstalledAudioLlm &&
            caps.totalRamGb >= 6 &&
            !caps.isThermalThrottled &&
            !caps.isPowerSaveMode
        val localPlusEligible = caps.hasInstalledLocalLlm &&
            caps.hasInstalledLocalStt &&
            caps.totalRamGb >= 4 &&
            !caps.isPowerSaveMode
        val nanoEligible = caps.hasGeminiNanoPrompt && caps.hasInstalledLocalStt

        val ordered = LinkedHashSet<ResolvedVoiceTier>()
        when (preference) {
            VoiceEngineTierPreference.CLOUD -> {
                if (cloudAllowed) ordered += ResolvedVoiceTier.CLOUD
                if (audioLlmEligible) ordered += ResolvedVoiceTier.LOCAL_AUDIO_LLM
                if (nanoEligible) ordered += ResolvedVoiceTier.GEMINI_NANO
                if (localPlusEligible) ordered += ResolvedVoiceTier.LOCAL_PLUS
                ordered += ResolvedVoiceTier.LOCAL_BASIC
            }
            VoiceEngineTierPreference.LOCAL_AUDIO_LLM -> {
                if (caps.hasInstalledAudioLlm && caps.totalRamGb >= 4 && !caps.isThermalThrottled) {
                    ordered += ResolvedVoiceTier.LOCAL_AUDIO_LLM
                }
                if (nanoEligible) ordered += ResolvedVoiceTier.GEMINI_NANO
                if (localPlusEligible) ordered += ResolvedVoiceTier.LOCAL_PLUS
                ordered += ResolvedVoiceTier.LOCAL_BASIC
            }
            VoiceEngineTierPreference.GEMINI_NANO -> {
                if (nanoEligible) ordered += ResolvedVoiceTier.GEMINI_NANO
                if (audioLlmEligible) ordered += ResolvedVoiceTier.LOCAL_AUDIO_LLM
                if (localPlusEligible) ordered += ResolvedVoiceTier.LOCAL_PLUS
                ordered += ResolvedVoiceTier.LOCAL_BASIC
            }
            VoiceEngineTierPreference.LOCAL_PLUS -> {
                if (caps.hasInstalledLocalLlm && caps.hasInstalledLocalStt) {
                    ordered += ResolvedVoiceTier.LOCAL_PLUS
                }
                ordered += ResolvedVoiceTier.LOCAL_BASIC
            }
            VoiceEngineTierPreference.LOCAL_BASIC -> {
                ordered += ResolvedVoiceTier.LOCAL_BASIC
            }
            VoiceEngineTierPreference.AUTO -> {
                if (preferCloudWhenAuto && cloudAllowed) {
                    ordered += ResolvedVoiceTier.CLOUD
                }
                if (audioLlmEligible) {
                    ordered += ResolvedVoiceTier.LOCAL_AUDIO_LLM
                }
                if (nanoEligible) {
                    ordered += ResolvedVoiceTier.GEMINI_NANO
                }
                if (localPlusEligible) {
                    ordered += ResolvedVoiceTier.LOCAL_PLUS
                }
                if (!preferCloudWhenAuto && cloudAllowed) {
                    ordered += ResolvedVoiceTier.CLOUD
                }
                ordered += ResolvedVoiceTier.LOCAL_BASIC
            }
        }
        return ordered.toList()
    }

    fun queryCapabilities(
        context: Context,
        prefs: TapwingPrefs,
        modelManager: LocalModelManager,
        hasConsentedCloudKey: Boolean,
        isPrivateOrIncognito: Boolean,
        hasGeminiNanoPrompt: Boolean
    ): VoiceDeviceCapabilities {
        val am = context.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo()
        val totalRamGb = if (am != null) {
            am.getMemoryInfo(memInfo)
            ((memInfo.totalMem + 512L * 1024L * 1024L) / (1024L * 1024L * 1024L)).toInt().coerceAtLeast(1)
        } else {
            4
        }
        val pm = context.getSystemService(PowerManager::class.java)
        val powerSave = runCatching { pm?.isPowerSaveMode == true }.getOrDefault(false)
        val thermalThrottled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                (pm?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE) >= PowerManager.THERMAL_STATUS_SEVERE
            }.getOrDefault(false)
        } else {
            false
        }
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val networkAvailable = runCatching {
            val active = cm?.activeNetwork ?: return@runCatching false
            val netCaps = cm.getNetworkCapabilities(active) ?: return@runCatching false
            netCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                netCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }.getOrDefault(false)

        val installedStt = modelManager.bestInstalledSpeechModel(
            preferredId = prefs.selectedWhisperModelId,
            locale = prefs.activeLocale,
            preferMultilingual = prefs.voiceMultilingualCodeSwitching
        ) != null
        val installedLlm = modelManager.bestInstalledLlmModel(prefs.selectedLlmModelId) != null
        val installedAudioLlm = modelManager.bestInstalledAudioLlmModel(prefs.selectedAudioLlmModelId) != null

        return VoiceDeviceCapabilities(
            totalRamGb = totalRamGb,
            isPowerSaveMode = powerSave,
            isThermalThrottled = thermalThrottled,
            isNetworkAvailable = networkAvailable,
            hasGeminiNanoPrompt = hasGeminiNanoPrompt,
            hasInstalledAudioLlm = installedAudioLlm,
            hasInstalledLocalLlm = installedLlm,
            hasInstalledLocalStt = installedStt,
            hasConsentedCloudKey = hasConsentedCloudKey && !prefs.incognitoMode && !isPrivateOrIncognito,
            isPrivateOrIncognito = isPrivateOrIncognito || prefs.incognitoMode
        )
    }

    fun shouldUseCloudAuto(engineMode: VoiceEngineMode): Boolean =
        engineMode == VoiceEngineMode.CLOUD || engineMode == VoiceEngineMode.GEMINI_LIVE
}
