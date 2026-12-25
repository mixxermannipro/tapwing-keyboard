// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import android.os.SystemClock
import android.util.Size
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.tapwing.keyboard.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

internal const val MAX_INLINE_SUGGESTIONS = 8
internal const val RESTART_RESPONSE_GRACE_MS = 3_200L

enum class InlineAutofillStatus {
    IDLE,
    REQUESTED,
    DISPLAYING,
    EMPTY_RESPONSE,
    INFLATE_FAILED,
    DISABLED,
    UNSUPPORTED
}

/**
 * Zero-PII runtime diagnostics for the Android 11+ Inline Autofill channel.
 * Holds only counts, timestamps, and status codes — never any credential text.
 */
@Immutable
data class InlineAutofillDiagnostics(
    val lastRequestTimeMs: Long = 0L,
    val lastResponseTimeMs: Long = 0L,
    val lastReceivedCount: Int = 0,
    val lastPinnedCount: Int = 0,
    val lastInflatedCount: Int = 0,
    val lastFailedCount: Int = 0,
    val status: InlineAutofillStatus = InlineAutofillStatus.IDLE
)

/**
 * Intentionally unannotated (not `@Immutable`): [pinnedViews] and [scrollableViews] hold
 * mutable [View] instances. Under Strong Skipping Mode, Compose compares this state by O(1)
 * reference equality; updates emit a new instance with an incremented [generation].
 */
data class InlineAutofillStripState(
    val pinnedViews: List<View> = emptyList(),
    val scrollableViews: List<View> = emptyList(),
    val generation: Long = 0L
) {
    val isEmpty: Boolean get() = pinnedViews.isEmpty() && scrollableViews.isEmpty()
    val allViews: List<View> get() = pinnedViews + scrollableViews
}

internal data class InlineSpecDimensions(
    val minWidthPx: Int,
    val minHeightPx: Int,
    val maxWidthPx: Int,
    val maxHeightPx: Int,
    val tooltipMinWidthPx: Int,
    val tooltipMinHeightPx: Int,
    val tooltipMaxWidthPx: Int,
    val tooltipMaxHeightPx: Int
)

/**
 * Coordinates Android 11+ Inline Autofill suggestion requests, font-scale-safe specs,
 * pinned vs. scrollable chip separation, lifecycle race protection, and zero-PII diagnostics.
 */
class InlineAutofillCoordinator(
    private val elapsedRealtimeMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val wallClockMs: () -> Long = { System.currentTimeMillis() }
) {

    var stripState by mutableStateOf(InlineAutofillStripState())
        private set

    val inlineAutofillViews: List<View>
        get() = stripState.allViews

    private var inlineRequestGeneration: Long = 0L
    private var lastResponseElapsedMs: Long = -1L
    private var lastResponseEditorKey: String? = null
    private var hasActiveRequest: Boolean = false
    private var activeRequestEditorKey: String? = null
    private var lastRequestElapsedMs: Long = -1L

    fun clear() {
        inlineRequestGeneration++
        lastResponseElapsedMs = -1L
        lastResponseEditorKey = null
        hasActiveRequest = false
        activeRequestEditorKey = null
        lastRequestElapsedMs = -1L
        if (!stripState.isEmpty) {
            stripState = InlineAutofillStripState(generation = inlineRequestGeneration)
        }
    }

    /**
     * Clears autofill chips on editor changes, while protecting freshly arrived responses
     * when the same editor restarts (e.g. Chrome WebViews or returning from Bitwarden biometric unlock)
     * or when an in-flight inline request belongs to the same editor.
     */
    fun clearForEditorChange(editorKey: String?, restarting: Boolean) {
        val now = elapsedRealtimeMs()
        if (shouldPreserveResponseOnRestart(
                hasActiveViews = !stripState.isEmpty,
                restarting = restarting,
                previousEditorKey = lastResponseEditorKey,
                newEditorKey = editorKey,
                lastResponseElapsedMs = lastResponseElapsedMs,
                nowElapsedMs = now
            )
        ) {
            return
        }
        if (shouldPreservePendingRequestOnEditorChange(
                hasActiveRequest = hasActiveRequest,
                activeRequestEditorKey = activeRequestEditorKey,
                newEditorKey = editorKey,
                lastRequestElapsedMs = lastRequestElapsedMs,
                nowElapsedMs = now
            )
        ) {
            if (activeRequestEditorKey.isNullOrBlank()) {
                activeRequestEditorKey = editorKey
            }
            return
        }
        clear()
    }

    // ViewStyle.BaseBuilder carries a library restriction annotation in androidx.autofill 1.3.0
    // even though ViewStyle.Builder is the documented public builder API for IME inline chips.
    @SuppressLint("RestrictedApi")
    @RequiresApi(Build.VERSION_CODES.R)
    fun createRequest(
        context: Context,
        enabled: Boolean,
        isDark: Boolean,
        uiExtras: Bundle,
        isAmoled: Boolean = false,
        isHighContrast: Boolean = false,
        activeLocale: String? = null,
        editorKey: String? = null
    ): InlineSuggestionsRequest? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            updateDiagnostics { it.copy(status = InlineAutofillStatus.UNSUPPORTED) }
            return null
        }
        if (!enabled) {
            updateDiagnostics { it.copy(status = InlineAutofillStatus.DISABLED) }
            return null
        }
        val res = context.resources
        val density = res.displayMetrics.density
        val fontScale = res.configuration.fontScale
        val safeFontScale = fontScale.coerceIn(1f, 1.4f)
        val dims = computeSpecDimensions(
            screenWidthDp = res.configuration.screenWidthDp,
            density = density,
            fontScale = fontScale
        )

        val chipDrawable = if (isDark) R.drawable.bg_autofill_chip_dark else R.drawable.bg_autofill_chip_light
        val titleColor = when {
            isHighContrast && isDark -> 0xFFFFFFFF.toInt()
            isHighContrast -> 0xFF000000.toInt()
            isDark -> 0xFFF3F4F6.toInt()
            else -> 0xFF1A1C1E.toInt()
        }
        val subtitleColor = when {
            isHighContrast && isDark -> 0xFFE5E7EB.toInt()
            isHighContrast -> 0xFF1F2937.toInt()
            isAmoled && isDark -> 0xFFB0B7C3.toInt()
            isDark -> 0xFFA6ADB8.toInt()
            else -> 0xFF5A6068.toInt()
        }
        val padH = (12f * density).toInt()
        val padV = (5f * density).toInt()
        val marginH = (3f * density).toInt()
        val marginV = (2f * density).toInt()

        val style = InlineSuggestionUi.newStyleBuilder()
            .setChipStyle(
                ViewStyle.Builder()
                    .setBackground(Icon.createWithResource(context, chipDrawable))
                    .setPadding(padH, padV, padH, padV)
                    .setLayoutMargin(marginH, marginV, marginH, marginV)
                    .build()
            )
            .setTitleStyle(
                TextViewStyle.Builder()
                    .setTextColor(titleColor)
                    .setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f * safeFontScale)
                    .build()
            )
            .setSubtitleStyle(
                TextViewStyle.Builder()
                    .setTextColor(subtitleColor)
                    .setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11f * safeFontScale)
                    .build()
            )
            .setStartIconStyle(
                ImageViewStyle.Builder()
                    .setMaxWidth((20f * density).toInt())
                    .setMaxHeight((20f * density).toInt())
                    .setLayoutMargin(0, 0, (6f * density).toInt(), 0)
                    .build()
            )
            .setEndIconStyle(
                ImageViewStyle.Builder()
                    .setMaxWidth((16f * density).toInt())
                    .setMaxHeight((16f * density).toInt())
                    .setLayoutMargin((6f * density).toInt(), 0, 0, 0)
                    .build()
            )
            .setSingleIconChipStyle(
                ViewStyle.Builder()
                    .setBackground(Icon.createWithResource(context, chipDrawable))
                    .setPadding((8f * density).toInt(), padV, (8f * density).toInt(), padV)
                    .setLayoutMargin(marginH, marginV, marginH, marginV)
                    .build()
            )
            .setSingleIconChipIconStyle(
                ImageViewStyle.Builder()
                    .setMaxWidth((20f * density).toInt())
                    .setMaxHeight((20f * density).toInt())
                    .build()
            )
            .build()

        val stylesBundle = UiVersions.newStylesBuilder()
            .addStyle(style)
            .build()

        val chipSpec = InlinePresentationSpec.Builder(
            Size(dims.minWidthPx, dims.minHeightPx),
            Size(dims.maxWidthPx, dims.maxHeightPx)
        )
            .setStyle(stylesBundle)
            .build()

        val tooltipSpec = InlinePresentationSpec.Builder(
            Size(dims.tooltipMinWidthPx, dims.tooltipMinHeightPx),
            Size(dims.tooltipMaxWidthPx, dims.tooltipMaxHeightPx)
        )
            .setStyle(stylesBundle)
            .build()

        hasActiveRequest = true
        activeRequestEditorKey = editorKey
        lastRequestElapsedMs = elapsedRealtimeMs()
        val localeList = buildSupportedLocales(activeLocale)
        updateDiagnostics {
            it.copy(
                lastRequestTimeMs = wallClockMs(),
                status = InlineAutofillStatus.REQUESTED
            )
        }

        return InlineSuggestionsRequest.Builder(listOf(chipSpec))
            .setMaxSuggestionCount(MAX_INLINE_SUGGESTIONS)
            .setSupportedLocales(localeList)
            .setExtras(Bundle(uiExtras))
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setInlineTooltipPresentationSpec(tooltipSpec)
                }
            }
            .build()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun handleResponse(
        context: Context,
        response: InlineSuggestionsResponse,
        isEnabled: () -> Boolean,
        editorKey: String? = null,
        isEditorActive: Boolean = true
    ): Boolean {
        if (!shouldAcceptResponse(
                isEditorActive = isEditorActive,
                hasActiveRequest = hasActiveRequest,
                activeRequestEditorKey = activeRequestEditorKey,
                responseEditorKey = editorKey
            )
        ) {
            return false
        }
        val nextGen = ++inlineRequestGeneration
        val nowWall = wallClockMs()

        if (!isEnabled()) {
            lastResponseElapsedMs = -1L
            lastResponseEditorKey = null
            stripState = InlineAutofillStripState(generation = nextGen)
            updateDiagnostics {
                it.copy(
                    lastResponseTimeMs = nowWall,
                    lastReceivedCount = response.inlineSuggestions.size,
                    lastPinnedCount = 0,
                    lastInflatedCount = 0,
                    lastFailedCount = 0,
                    status = InlineAutofillStatus.DISABLED
                )
            }
            return false
        }

        val suggestions = response.inlineSuggestions.take(MAX_INLINE_SUGGESTIONS)
        if (suggestions.isEmpty()) {
            lastResponseElapsedMs = -1L
            lastResponseEditorKey = null
            stripState = InlineAutofillStripState(generation = nextGen)
            updateDiagnostics {
                it.copy(
                    lastResponseTimeMs = nowWall,
                    lastReceivedCount = 0,
                    lastPinnedCount = 0,
                    lastInflatedCount = 0,
                    lastFailedCount = 0,
                    status = InlineAutofillStatus.EMPTY_RESPONSE
                )
            }
            // Per Android IME Inline Autofill contract, return true so empty responses
            // cleanly clear stale chips without spawning a stale fallback dropdown.
            return true
        }

        val pinnedFlags = BooleanArray(suggestions.size) { idx -> suggestions[idx].info.isPinned }
        val pinnedCount = pinnedFlags.count { it }
        val executor = ContextCompat.getMainExecutor(context)
        val rendered = arrayOfNulls<View>(suggestions.size)
        var requested = 0
        var completed = 0
        var failed = 0

        fun publishState() {
            if (nextGen != inlineRequestGeneration || !isEnabled()) return
            val pinned = ArrayList<View>(pinnedCount)
            val regular = ArrayList<View>(suggestions.size - pinnedCount)
            for (i in rendered.indices) {
                val v = rendered[i] ?: continue
                if (pinnedFlags[i]) pinned.add(v) else regular.add(v)
            }
            val inflatedTotal = pinned.size + regular.size
            if (inflatedTotal > 0) {
                lastResponseElapsedMs = elapsedRealtimeMs()
                lastResponseEditorKey = editorKey
            } else if (completed >= requested) {
                lastResponseElapsedMs = -1L
                lastResponseEditorKey = null
            }
            stripState = InlineAutofillStripState(
                pinnedViews = pinned,
                scrollableViews = regular,
                generation = nextGen
            )
            val status = when {
                inflatedTotal > 0 -> InlineAutofillStatus.DISPLAYING
                completed >= requested -> InlineAutofillStatus.INFLATE_FAILED
                else -> InlineAutofillStatus.REQUESTED
            }
            updateDiagnostics {
                it.copy(
                    lastResponseTimeMs = nowWall,
                    lastReceivedCount = suggestions.size,
                    lastPinnedCount = pinnedCount,
                    lastInflatedCount = inflatedTotal,
                    lastFailedCount = failed,
                    status = status
                )
            }
        }

        suggestions.forEachIndexed { index, suggestion ->
            val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
            val inflateCall = runCatching {
                suggestion.inflate(context, Size(wrap, wrap), executor) { view ->
                    completed++
                    if (view != null) {
                        rendered[index] = view
                    } else {
                        failed++
                    }
                    publishState()
                }
            }
            if (inflateCall.isSuccess) {
                requested++
            } else {
                failed++
            }
        }

        if (requested == 0) {
            lastResponseElapsedMs = -1L
            lastResponseEditorKey = null
            stripState = InlineAutofillStripState(generation = nextGen)
            updateDiagnostics {
                it.copy(
                    lastResponseTimeMs = nowWall,
                    lastReceivedCount = suggestions.size,
                    lastPinnedCount = pinnedCount,
                    lastInflatedCount = 0,
                    lastFailedCount = failed,
                    status = InlineAutofillStatus.INFLATE_FAILED
                )
            }
            // Return false so the password manager (e.g. Bitwarden) can fall back to popup mode.
            return false
        }

        lastResponseElapsedMs = elapsedRealtimeMs()
        lastResponseEditorKey = editorKey
        updateDiagnostics {
            it.copy(
                lastResponseTimeMs = nowWall,
                lastReceivedCount = suggestions.size,
                lastPinnedCount = pinnedCount,
                lastFailedCount = failed
            )
        }
        return true
    }

    private fun buildSupportedLocales(activeLocale: String?): LocaleList {
        val defaultList = LocaleList.getDefault()
        if (activeLocale.isNullOrBlank()) return defaultList
        val primary = Locale.forLanguageTag(activeLocale.replace('_', '-'))
        val ordered = LinkedHashSet<Locale>()
        if (primary.language.isNotBlank()) ordered.add(primary)
        for (i in 0 until defaultList.size()) {
            ordered.add(defaultList[i])
        }
        return LocaleList(*ordered.toTypedArray())
    }

    companion object {
        private val _diagnostics = MutableStateFlow(InlineAutofillDiagnostics())
        val diagnostics: StateFlow<InlineAutofillDiagnostics> = _diagnostics.asStateFlow()

        internal fun updateDiagnostics(transform: (InlineAutofillDiagnostics) -> InlineAutofillDiagnostics) {
            _diagnostics.value = transform(_diagnostics.value)
        }

        internal fun resetDiagnosticsForTesting() {
            _diagnostics.value = InlineAutofillDiagnostics()
        }

        /**
         * Pure JVM-testable calculation of font-scale-aware inline chip and tooltip dimensions.
         */
        internal fun computeSpecDimensions(
            screenWidthDp: Int,
            density: Float,
            fontScale: Float
        ): InlineSpecDimensions {
            val safeDensity = density.coerceAtLeast(1f)
            val safeFontScale = fontScale.coerceIn(1f, 1.4f)
            val safeScreenDp = screenWidthDp.coerceAtLeast(300)

            val minW = (32f * safeDensity).toInt()
            val minH = (28f * safeDensity).toInt()
            val maxW = ((safeScreenDp - 64).coerceIn(140, 360) * safeDensity).toInt()
            val maxH = ((42f * safeFontScale).coerceAtMost(54f) * safeDensity).toInt()

            val tooltipMinW = (120f * safeDensity).toInt()
            val tooltipMinH = (36f * safeDensity).toInt()
            val tooltipMaxW = ((safeScreenDp - 32).coerceIn(180, 420) * safeDensity).toInt()
            val tooltipMaxH = ((88f * safeFontScale).coerceAtMost(120f) * safeDensity).toInt()

            return InlineSpecDimensions(
                minWidthPx = minW,
                minHeightPx = minH,
                maxWidthPx = maxW,
                maxHeightPx = maxH,
                tooltipMinWidthPx = tooltipMinW,
                tooltipMinHeightPx = tooltipMinH,
                tooltipMaxWidthPx = tooltipMaxW,
                tooltipMaxHeightPx = tooltipMaxH
            )
        }

        /**
         * Matches the SuggestionStrip height to the font-scale-expanded autofill spec so tall
         * chips are never clipped vertically on devices with large accessibility text sizes.
         */
        internal fun computeStripHeightDp(fontScale: Float): Float {
            val safeFontScale = fontScale.coerceIn(1f, 1.4f)
            return (44f * safeFontScale).coerceIn(44f, 56f)
        }

        /**
         * Pure JVM-testable guard ensuring late/stale autofill responses arriving after
         * focus moved to a different editor or after `onFinishInput` are rejected.
         */
        internal fun shouldAcceptResponse(
            isEditorActive: Boolean,
            hasActiveRequest: Boolean,
            activeRequestEditorKey: String?,
            responseEditorKey: String?
        ): Boolean {
            if (!isEditorActive || !hasActiveRequest) return false
            if (!activeRequestEditorKey.isNullOrBlank() && activeRequestEditorKey != responseEditorKey) {
                return false
            }
            return true
        }

        /**
         * Pure JVM-testable guard keeping an in-flight inline request alive when
         * `onStartInputView` or a cold-start transition reports the same editor before
         * `onInlineSuggestionsResponse` finishes inflating.
         */
        internal fun shouldPreservePendingRequestOnEditorChange(
            hasActiveRequest: Boolean,
            activeRequestEditorKey: String?,
            newEditorKey: String?,
            lastRequestElapsedMs: Long,
            nowElapsedMs: Long,
            graceMs: Long = RESTART_RESPONSE_GRACE_MS,
            coldStartGraceMs: Long = 500L
        ): Boolean {
            if (!hasActiveRequest || lastRequestElapsedMs < 0L) return false
            val elapsed = nowElapsedMs - lastRequestElapsedMs
            if (elapsed !in 0L..graceMs) return false
            if (!activeRequestEditorKey.isNullOrBlank() && !newEditorKey.isNullOrBlank()) {
                return activeRequestEditorKey == newEditorKey
            }
            return activeRequestEditorKey.isNullOrBlank() &&
                !newEditorKey.isNullOrBlank() &&
                elapsed <= coldStartGraceMs
        }

        /**
         * Pure JVM-testable guard preventing transient focus restarts (e.g. WebViews or returning
         * from Bitwarden biometric unlock) from wiping freshly delivered inline autofill chips.
         * Never preserves chips across differing editor keys, even when `restarting == true`.
         */
        internal fun shouldPreserveResponseOnRestart(
            hasActiveViews: Boolean,
            @Suppress("UNUSED_PARAMETER") restarting: Boolean,
            previousEditorKey: String?,
            newEditorKey: String?,
            lastResponseElapsedMs: Long,
            nowElapsedMs: Long,
            graceMs: Long = RESTART_RESPONSE_GRACE_MS
        ): Boolean {
            if (!hasActiveViews || lastResponseElapsedMs < 0L) return false
            val elapsed = nowElapsedMs - lastResponseElapsedMs
            if (elapsed !in 0L..graceMs) return false
            if (previousEditorKey.isNullOrBlank() || newEditorKey.isNullOrBlank()) return false
            return previousEditorKey == newEditorKey
        }
    }
}
