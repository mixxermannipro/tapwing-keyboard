// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.ime.AutofillEnvironmentState
import com.tapwing.keyboard.ime.AutofillProviderInfo
import com.tapwing.keyboard.ime.AutofillProviderInspector
import com.tapwing.keyboard.ime.EditorSessionController
import com.tapwing.keyboard.ime.InlineAutofillCoordinator
import com.tapwing.keyboard.ime.InlineAutofillStatus
import com.tapwing.keyboard.ime.MAX_INLINE_SUGGESTIONS
import com.tapwing.keyboard.ime.RESTART_RESPONSE_GRACE_MS
import com.tapwing.keyboard.ui.keyboard.InlineAutofillStripContainer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineAutofillUpgradeTest {

    @Test
    fun specDimensionsScaleSafelyWithFontScaleAndProvideTooltipRoom() {
        val normal = InlineAutofillCoordinator.computeSpecDimensions(
            screenWidthDp = 412,
            density = 3.0f,
            fontScale = 1.0f
        )
        val largeFont = InlineAutofillCoordinator.computeSpecDimensions(
            screenWidthDp = 412,
            density = 3.0f,
            fontScale = 1.3f
        )

        // Minimum chip height must be <= 28dp so Bitwarden compact icon chips are never rejected
        assertEquals((28f * 3.0f).toInt(), normal.minHeightPx)
        assertTrue(normal.minWidthPx <= normal.maxWidthPx)
        assertTrue(normal.minHeightPx < normal.maxHeightPx)

        // Large system fontScale expands maxHeightPx cleanly while keeping minHeightPx compatible
        assertTrue(largeFont.maxHeightPx > normal.maxHeightPx)
        assertEquals(normal.minHeightPx, largeFont.minHeightPx)

        // Tooltip spec gives enough height/width for Bitwarden rich tooltips on Android 12+
        assertTrue(normal.tooltipMaxWidthPx > normal.maxWidthPx)
        assertTrue(normal.tooltipMaxHeightPx > normal.maxHeightPx)
        assertTrue(largeFont.tooltipMaxHeightPx > normal.tooltipMaxHeightPx)
        assertEquals(8, MAX_INLINE_SUGGESTIONS)
        assertEquals(3_200L, RESTART_RESPONSE_GRACE_MS)
        assertEquals(((412 - 64).coerceIn(140, 360) * 3.0f).toInt(), normal.maxWidthPx)
    }

    @Test
    fun specDimensionsClampExtremeInputsGracefully() {
        val tiny = InlineAutofillCoordinator.computeSpecDimensions(
            screenWidthDp = 180,
            density = 0.5f,
            fontScale = 0.5f
        )
        val hugeFont = InlineAutofillCoordinator.computeSpecDimensions(
            screenWidthDp = 1000,
            density = 4.0f,
            fontScale = 2.5f
        )
        assertTrue(tiny.maxWidthPx >= tiny.minWidthPx)
        assertTrue(tiny.maxHeightPx > tiny.minHeightPx)
        // Clamped at 54dp * density for extreme fontScale
        assertEquals((54f * 4.0f).toInt(), hugeFont.maxHeightPx)
    }

    @Test
    fun restartGuardPreservesFreshResponseDuringTransientFocusRestart() {
        // Returning from Bitwarden biometric unlock or Passkey prompt within 3200ms
        assertTrue(
            InlineAutofillCoordinator.shouldPreserveResponseOnRestart(
                hasActiveViews = true,
                restarting = true,
                previousEditorKey = "com.chrome:101:129",
                newEditorKey = "com.chrome:101:129",
                lastResponseElapsedMs = 10_000L,
                nowElapsedMs = 12_500L
            )
        )

        // Same editor refocusing within grace window even if restarting == false
        assertTrue(
            InlineAutofillCoordinator.shouldPreserveResponseOnRestart(
                hasActiveViews = true,
                restarting = false,
                previousEditorKey = "com.chrome:101:129",
                newEditorKey = "com.chrome:101:129",
                lastResponseElapsedMs = 10_000L,
                nowElapsedMs = 12_900L
            )
        )

        // Different field must NOT preserve stale credentials
        assertFalse(
            InlineAutofillCoordinator.shouldPreserveResponseOnRestart(
                hasActiveViews = true,
                restarting = false,
                previousEditorKey = "com.chrome:101:129",
                newEditorKey = "com.chrome:202:33",
                lastResponseElapsedMs = 10_000L,
                nowElapsedMs = 10_150L
            )
        )

        // Expired grace window (> 3200ms) must clear
        assertFalse(
            InlineAutofillCoordinator.shouldPreserveResponseOnRestart(
                hasActiveViews = true,
                restarting = true,
                previousEditorKey = "com.chrome:101:129",
                newEditorKey = "com.chrome:101:129",
                lastResponseElapsedMs = 10_000L,
                nowElapsedMs = 13_500L
            )
        )

        // No active views => nothing to preserve
        assertFalse(
            InlineAutofillCoordinator.shouldPreserveResponseOnRestart(
                hasActiveViews = false,
                restarting = true,
                previousEditorKey = "com.chrome:101:129",
                newEditorKey = "com.chrome:101:129",
                lastResponseElapsedMs = 10_000L,
                nowElapsedMs = 10_100L
            )
        )
    }

    @Test
    fun windowCropBoundsStayConsistentAcrossImeWindowOffsetsAndStripHeightScales() {
        // IME window sits at screen y=1600px, but both viewport and child use window-local Y (0..120px)
        val visible = InlineAutofillStripContainer.computeWindowCropBounds(
            viewportWindowX = 40,
            viewportWindowY = 8,
            viewportWidth = 800,
            viewportHeight = 108,
            childWindowX = 64,
            childWindowY = 16,
            childWidth = 280,
            childHeight = 92
        )
        assertEquals(InlineAutofillStripContainer.LocalCropBounds(0, 0, 280, 92), visible)

        // Dynamic strip height expands cleanly for large font scales without clipping chips
        val normalHeight = InlineAutofillCoordinator.computeStripHeightDp(1.0f)
        val largeHeight = InlineAutofillCoordinator.computeStripHeightDp(1.3f)
        assertTrue(normalHeight >= 44f)
        assertTrue(largeHeight > normalHeight)
    }

    @Test
    fun surfaceCropBoundsClipScrollableInlineChipsExactlyToViewport() {
        // Viewport X: [100, 400], Y: [500, 560]
        // 1. Fully visible chip X: [120, 260], Y: [510, 550]
        val full = InlineAutofillStripContainer.computeLocalCropBounds(
            viewportLeft = 100, viewportTop = 500, viewportRight = 400, viewportBottom = 560,
            childLeft = 120, childTop = 510, childRight = 260, childBottom = 550
        )
        assertEquals(InlineAutofillStripContainer.LocalCropBounds(0, 0, 140, 40), full)

        // 2. Partially clipped on the left (scrolled under pinned icon / tools button)
        val clippedLeft = InlineAutofillStripContainer.computeLocalCropBounds(
            viewportLeft = 100, viewportTop = 500, viewportRight = 400, viewportBottom = 560,
            childLeft = 60, childTop = 510, childRight = 200, childBottom = 550
        )
        assertEquals(InlineAutofillStripContainer.LocalCropBounds(40, 0, 140, 40), clippedLeft)

        // 3. Partially clipped on the right (scrolled under microphone button)
        val clippedRight = InlineAutofillStripContainer.computeLocalCropBounds(
            viewportLeft = 100, viewportTop = 500, viewportRight = 400, viewportBottom = 560,
            childLeft = 340, childTop = 510, childRight = 480, childBottom = 550
        )
        assertEquals(InlineAutofillStripContainer.LocalCropBounds(0, 0, 60, 40), clippedRight)

        // 4. Completely scrolled past left edge => null (hidden)
        val hiddenLeft = InlineAutofillStripContainer.computeLocalCropBounds(
            viewportLeft = 100, viewportTop = 500, viewportRight = 400, viewportBottom = 560,
            childLeft = -40, childTop = 510, childRight = 100, childBottom = 550
        )
        assertNull(hiddenLeft)

        // 5. Completely scrolled past right edge => null (hidden)
        val hiddenRight = InlineAutofillStripContainer.computeLocalCropBounds(
            viewportLeft = 100, viewportTop = 500, viewportRight = 400, viewportBottom = 560,
            childLeft = 400, childTop = 510, childRight = 540, childBottom = 550
        )
        assertNull(hiddenRight)
    }

    @Test
    fun providerInspectorIdentifiesBitwardenAndSelectsValidSettingsTargetPackage() {
        val bitwarden = AutofillProviderInfo(
            packageName = "com.x8bit.bitwarden",
            serviceName = "com.x8bit.bitwarden.Autofill.AutofillService",
            displayName = "Bitwarden",
            isKnownPasswordManager = true
        )
        val google = AutofillProviderInfo(
            packageName = "com.google.android.gms",
            serviceName = "com.google.android.gms.autofill.service.AutofillService",
            displayName = "Google",
            isKnownPasswordManager = true
        )
        val custom = AutofillProviderInfo(
            packageName = "org.example.vault",
            serviceName = "org.example.vault.MyAutofill",
            displayName = "Example Vault",
            isKnownPasswordManager = false
        )

        // Bitwarden is preferred as settings target over generic providers (never Tapwing itself!)
        val target = AutofillProviderInspector.selectAutofillSettingsTargetPackage(
            listOf(custom, google, bitwarden)
        )
        assertEquals("com.x8bit.bitwarden", target)

        // Known manager fallback when Bitwarden is absent
        assertEquals(
            "com.google.android.gms",
            AutofillProviderInspector.selectAutofillSettingsTargetPackage(listOf(custom, google))
        )

        // Empty list yields null so caller skips ACTION_REQUEST_SET_AUTOFILL_SERVICE
        assertNull(AutofillProviderInspector.selectAutofillSettingsTargetPackage(emptyList()))

        // Resolving active component string matches installed Bitwarden cleanly
        val activeBw = AutofillProviderInspector.resolveActiveProvider(
            activeComponentFlat = "com.x8bit.bitwarden/com.x8bit.bitwarden.Autofill.AutofillService",
            installedProviders = listOf(google, bitwarden)
        )
        assertNotNull(activeBw)
        assertEquals("Bitwarden", activeBw?.displayName)
        assertTrue(activeBw?.isKnownPasswordManager == true)

        // Resolving Proton Pass even if not in query list still yields clean friendly name
        val activeProton = AutofillProviderInspector.resolveActiveProvider(
            activeComponentFlat = "proton.android.pass/.AutofillService",
            installedProviders = emptyList()
        )
        assertEquals("Proton Pass", activeProton?.displayName)
        assertTrue(activeProton?.isKnownPasswordManager == true)

        // Blank system setting resolves to null
        assertNull(AutofillProviderInspector.resolveActiveProvider("", listOf(bitwarden)))
    }

    @Test
    fun diagnosticsStateFlowStartsIdleAndTracksZeroPiiCounters() {
        InlineAutofillCoordinator.resetDiagnosticsForTesting()
        assertEquals(InlineAutofillStatus.IDLE, InlineAutofillCoordinator.diagnostics.value.status)

        InlineAutofillCoordinator.updateDiagnostics {
            it.copy(
                lastRequestTimeMs = 1000L,
                lastResponseTimeMs = 1050L,
                lastReceivedCount = 3,
                lastPinnedCount = 1,
                lastInflatedCount = 3,
                lastFailedCount = 0,
                status = InlineAutofillStatus.DISPLAYING
            )
        }
        val diag = InlineAutofillCoordinator.diagnostics.value
        assertEquals(InlineAutofillStatus.DISPLAYING, diag.status)
        assertEquals(3, diag.lastInflatedCount)
        assertEquals(1, diag.lastPinnedCount)
        InlineAutofillCoordinator.resetDiagnosticsForTesting()
    }

    @Test
    fun environmentStateTracksPasskeySupportDefaultAndFlag() {
        val env = AutofillEnvironmentState(
            inlineSupportedByOs = true,
            systemAutofillEnabled = true,
            activeProvider = null,
            installedProviders = emptyList(),
            bitwardenInstalled = true,
            passkeysSupportedByOs = true
        )
        assertTrue(env.hasActiveProvider)
        assertTrue(env.passkeysSupportedByOs)
    }

    @Test
    fun restartingNeverPreservesChipsAcrossDifferentEditorKeys() {
        assertFalse(
            InlineAutofillCoordinator.shouldPreserveResponseOnRestart(
                hasActiveViews = true,
                restarting = true,
                previousEditorKey = "com.example:0::129:6:1234",
                newEditorKey = "com.example:0::1:6:5678",
                lastResponseElapsedMs = 10_000L,
                nowElapsedMs = 10_100L
            )
        )
        assertFalse(
            InlineAutofillCoordinator.shouldPreserveResponseOnRestart(
                hasActiveViews = true,
                restarting = true,
                previousEditorKey = "",
                newEditorKey = "",
                lastResponseElapsedMs = 10_000L,
                nowElapsedMs = 10_100L
            )
        )
    }

    @Test
    fun shouldAcceptResponseRejectsLateOrStaleResponsesAfterEditorChange() {
        assertTrue(
            InlineAutofillCoordinator.shouldAcceptResponse(
                isEditorActive = true,
                hasActiveRequest = true,
                activeRequestEditorKey = "app:1:pw:129:6:0",
                responseEditorKey = "app:1:pw:129:6:0"
            )
        )
        // Late response arriving after focus moved to a new field
        assertFalse(
            InlineAutofillCoordinator.shouldAcceptResponse(
                isEditorActive = true,
                hasActiveRequest = true,
                activeRequestEditorKey = "app:2:notes:1:6:0",
                responseEditorKey = "app:1:pw:129:6:0"
            )
        )
        // Response arriving after onFinishInput
        assertFalse(
            InlineAutofillCoordinator.shouldAcceptResponse(
                isEditorActive = false,
                hasActiveRequest = true,
                activeRequestEditorKey = "app:1:pw:129:6:0",
                responseEditorKey = "app:1:pw:129:6:0"
            )
        )
        // Response arriving when no request is active
        assertFalse(
            InlineAutofillCoordinator.shouldAcceptResponse(
                isEditorActive = true,
                hasActiveRequest = false,
                activeRequestEditorKey = null,
                responseEditorKey = "app:1:pw:129:6:0"
            )
        )
    }

    @Test
    fun editorSessionControllerTreatsSameEditorInputViewStartAsUnchanged() {
        val controller = EditorSessionController()
        val info = android.view.inputmethod.EditorInfo().apply {
            packageName = "com.tapwing.keyboard.debug"
            fieldId = 42
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
        }
        val firstStart = controller.onStartEditor(info, enterKeyAlwaysNewline = false, restarting = false)
        assertTrue(firstStart)

        val viewStartSameEditor = controller.onStartEditor(
            info = info,
            enterKeyAlwaysNewline = false,
            restarting = false,
            fromInputViewStart = true
        )
        assertFalse(viewStartSameEditor)

        val viewStartDifferentEditor = controller.onStartEditor(
            info = android.view.inputmethod.EditorInfo().apply {
                packageName = "com.tapwing.keyboard.debug"
                fieldId = 99
                inputType = android.text.InputType.TYPE_CLASS_TEXT
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            },
            enterKeyAlwaysNewline = false,
            restarting = false,
            fromInputViewStart = true
        )
        assertTrue(viewStartDifferentEditor)
    }

    @Test
    fun pendingRequestGuardPreservesSameEditorAndColdStartButRejectsDifferentOrExpired() {
        // Same editor in-flight request preserved within graceMs
        assertTrue(
            InlineAutofillCoordinator.shouldPreservePendingRequestOnEditorChange(
                hasActiveRequest = true,
                activeRequestEditorKey = "app:1:login:129:6:0",
                newEditorKey = "app:1:login:129:6:0",
                lastRequestElapsedMs = 5_000L,
                nowElapsedMs = 6_200L
            )
        )

        // Cold-start null -> concrete editor key preserved within 500ms
        assertTrue(
            InlineAutofillCoordinator.shouldPreservePendingRequestOnEditorChange(
                hasActiveRequest = true,
                activeRequestEditorKey = null,
                newEditorKey = "app:1:login:129:6:0",
                lastRequestElapsedMs = 5_000L,
                nowElapsedMs = 5_400L
            )
        )

        // Cold-start null -> concrete editor key rejected after 500ms
        assertFalse(
            InlineAutofillCoordinator.shouldPreservePendingRequestOnEditorChange(
                hasActiveRequest = true,
                activeRequestEditorKey = null,
                newEditorKey = "app:1:login:129:6:0",
                lastRequestElapsedMs = 5_000L,
                nowElapsedMs = 5_600L
            )
        )

        // Differing editor rejected immediately
        assertFalse(
            InlineAutofillCoordinator.shouldPreservePendingRequestOnEditorChange(
                hasActiveRequest = true,
                activeRequestEditorKey = "app:1:login:129:6:0",
                newEditorKey = "app:2:secondary:1:6:0",
                lastRequestElapsedMs = 5_000L,
                nowElapsedMs = 5_050L
            )
        )

        // Expired same-editor request rejected
        assertFalse(
            InlineAutofillCoordinator.shouldPreservePendingRequestOnEditorChange(
                hasActiveRequest = true,
                activeRequestEditorKey = "app:1:login:129:6:0",
                newEditorKey = "app:1:login:129:6:0",
                lastRequestElapsedMs = 5_000L,
                nowElapsedMs = 8_500L
            )
        )
    }

    @Test
    fun resolveChipLayoutDimensionsPreservesPositiveInflatedBounds() {
        assertEquals(
            420 to 108,
            InlineAutofillStripContainer.resolveChipLayoutDimensions(420, 108)
        )
        assertEquals(
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT to 96,
            InlineAutofillStripContainer.resolveChipLayoutDimensions(0, 96)
        )
        assertEquals(
            320 to android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            InlineAutofillStripContainer.resolveChipLayoutDimensions(320, -2)
        )
        assertEquals(
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT to android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            InlineAutofillStripContainer.resolveChipLayoutDimensions(null, null)
        )
    }
}
