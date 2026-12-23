// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import java.util.Locale

/**
 * Zero-PII diagnostic report (Issue #255).
 *
 * The report contains ONLY fixed-vocabulary codes and numbers: app version,
 * ABI, Android API level, RAM size, thermal/power-save codes, active
 * locale code, engine type enum names, installed model IDs from the local
 * catalog, and an inline-autofill status code. It must NEVER contain typed
 * text, clipboard content, API keys, profile/user data, or file paths.
 *
 * Defense in depth: every code field passes [sanitizeCode] at render time,
 * and the collector only ever passes catalog IDs / enum names / Build
 * constants — never free-form user input.
 */
data class ZeroPiiDiagnosticInput(
    val appVersionName: String,
    val versionCode: Long,
    val abi: String,
    val androidApi: Int,
    val totalRamGb: Double,
    val thermalStatus: Int,
    val powerSaveMode: Boolean,
    val activeLocaleCode: String,
    val voiceEngine: String,
    val voiceTier: String,
    val aiProvider: String,
    val inlineAutofillStatus: String,
    val installedModelIds: List<String>
)

object ZeroPiiDiagnosticReport {

    private const val MAX_CODE_LENGTH = 64
    private const val MAX_MODEL_IDS = 12

    // Substrings that mark a value as secret-shaped rather than a code.
    private val SECRET_MARKERS = listOf(
        "sk-", "api_key", "apikey", "api-key", "token", "secret", "password", "passwd", "bearer"
    )

    /**
     * Allowlist sanitizer for code fields. Anything that looks like a
     * sentence (whitespace), a path (slash/backslash), a secret marker, or
     * contains characters outside `[A-Za-z0-9._-]` collapses to "unknown"
     * instead of leaking into the report.
     */
    internal fun sanitizeCode(raw: String?): String {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return "unknown"
        if (value.any { it.isWhitespace() }) return "unknown"
        if (value.contains('/') || value.contains('\\')) return "unknown"
        val lower = value.lowercase(Locale.ROOT)
        if (SECRET_MARKERS.any { lower.contains(it) }) return "unknown"
        if (!value.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }) {
            return "unknown"
        }
        return value.take(MAX_CODE_LENGTH)
    }

    private fun sanitizeModelIds(ids: List<String>): List<String> =
        ids.map { sanitizeCode(it) }
            .filter { it != "unknown" }
            .distinct()

    fun render(input: ZeroPiiDiagnosticInput): String {
        val ramGb = if (input.totalRamGb.isFinite() && input.totalRamGb > 0.0) {
            String.format(Locale.ROOT, "%.1f", input.totalRamGb)
        } else {
            "unknown"
        }
        val thermal = if (input.thermalStatus in 0..6) input.thermalStatus.toString() else "unknown"
        val api = if (input.androidApi > 0) input.androidApi.toString() else "unknown"
        val versionCode = if (input.versionCode > 0) input.versionCode.toString() else "unknown"
        val models = sanitizeModelIds(input.installedModelIds)

        return buildString {
            appendLine("Tapwing Diagnostic Report (Zero-PII)")
            appendLine("app_version=${sanitizeCode(input.appVersionName)}")
            appendLine("version_code=$versionCode")
            appendLine("abi=${sanitizeCode(input.abi)}")
            appendLine("android_api=$api")
            appendLine("ram_gb=$ramGb")
            appendLine("thermal_status=$thermal")
            appendLine("power_save_mode=${if (input.powerSaveMode) "on" else "off"}")
            appendLine("locale=${sanitizeCode(input.activeLocaleCode)}")
            appendLine("voice_engine=${sanitizeCode(input.voiceEngine)}")
            appendLine("voice_tier=${sanitizeCode(input.voiceTier)}")
            appendLine("ai_provider=${sanitizeCode(input.aiProvider)}")
            appendLine("inline_autofill=${sanitizeCode(input.inlineAutofillStatus)}")
            appendLine("installed_models=${if (models.isEmpty()) "none" else models.take(MAX_MODEL_IDS).joinToString(",")}")
            appendLine("installed_model_count=${models.size}")
        }.trimEnd()
    }

    /**
     * Android-side collector. Only framework constants, package metadata,
     * enum names from [TapwingPrefs], and catalog model IDs are read —
     * no editor content, clipboard, keys, or user profile data is touched.
     */
    fun collect(
        context: Context,
        prefs: TapwingPrefs,
        installedModelIds: List<String>
    ): ZeroPiiDiagnosticInput {
        val packageInfo = runCatchingCompat {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        val activityManager = context.getSystemService(ActivityManager::class.java)
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memoryInfo)
        val hasMemory = memoryInfo.totalMem > 0
        val powerManager = context.getSystemService(PowerManager::class.java)
        val thermalStatus = runCatchingCompat { powerManager?.currentThermalStatus } ?: -1

        val autofillStatus = when {
            Build.VERSION.SDK_INT < 30 -> "unsupported_api"
            prefs.inlineAutofillEnabled -> "enabled"
            else -> "disabled"
        }

        return ZeroPiiDiagnosticInput(
            appVersionName = packageInfo?.versionName.orEmpty(),
            versionCode = packageInfo?.longVersionCode ?: 0L,
            abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
            androidApi = Build.VERSION.SDK_INT,
            totalRamGb = if (hasMemory && memoryInfo.totalMem > 0) {
                memoryInfo.totalMem / (1024.0 * 1024.0 * 1024.0)
            } else {
                0.0
            },
            thermalStatus = thermalStatus,
            powerSaveMode = powerManager?.isPowerSaveMode == true,
            activeLocaleCode = prefs.activeLocale,
            voiceEngine = prefs.voiceEngine.name,
            voiceTier = prefs.voiceEngineTier.name,
            aiProvider = prefs.aiProvider.name,
            inlineAutofillStatus = autofillStatus,
            installedModelIds = installedModelIds
        )
    }

    // Android-framework calls above must never crash diagnostics rendering;
    // a failed lookup degrades to "unknown" fields instead. (Not a suspend
    // path, so plain runCatching semantics are fine here — kept in a tiny
    // helper to make the intent explicit at each call site.)
    private inline fun <T> runCatchingCompat(block: () -> T?): T? = try {
        block()
    } catch (ignored: Exception) {
        null
    }
}
