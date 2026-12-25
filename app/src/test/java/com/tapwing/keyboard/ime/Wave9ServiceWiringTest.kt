// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.ui.theme.LIQUID_GLASS_WINDOW_BLUR_DP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.roundToInt

class Wave9ServiceWiringTest {

    private fun locateFile(vararg candidates: String): File =
        candidates.map(::File).firstOrNull { it.exists() }
            ?: error("Could not locate any of: ${candidates.joinToString()}")

    @Test
    fun windowBackgroundBlurRadiusIsStrictlyGatedAndClearsToZeroWhenSuppressed() {
        val glassPrefs = TapwingPrefs(appleModeEnabled = true, highContrastKeys = false)
        val nonGlassPrefs = TapwingPrefs(appleModeEnabled = false, highContrastKeys = false)
        val highContrastGlassPrefs = TapwingPrefs(appleModeEnabled = true, highContrastKeys = true)

        assertEquals(
            (LIQUID_GLASS_WINDOW_BLUR_DP * 2.5f).roundToInt(),
            resolveWindowBackgroundBlurRadiusPx(
                prefs = glassPrefs,
                apiLevel = 31,
                powerSaveMode = false,
                crossWindowBlurEnabled = true,
                density = 2.5f
            )
        )
        assertEquals(
            0,
            resolveWindowBackgroundBlurRadiusPx(
                prefs = glassPrefs,
                apiLevel = 30,
                powerSaveMode = false,
                crossWindowBlurEnabled = true,
                density = 2.5f
            )
        )
        assertEquals(
            0,
            resolveWindowBackgroundBlurRadiusPx(
                prefs = glassPrefs,
                apiLevel = 35,
                powerSaveMode = true,
                crossWindowBlurEnabled = true,
                density = 2.5f
            )
        )
        assertEquals(
            0,
            resolveWindowBackgroundBlurRadiusPx(
                prefs = glassPrefs,
                apiLevel = 35,
                powerSaveMode = false,
                crossWindowBlurEnabled = false,
                density = 2.5f
            )
        )
        assertEquals(
            0,
            resolveWindowBackgroundBlurRadiusPx(
                prefs = nonGlassPrefs,
                apiLevel = 35,
                powerSaveMode = false,
                crossWindowBlurEnabled = true,
                density = 2.5f
            )
        )
        assertEquals(
            0,
            resolveWindowBackgroundBlurRadiusPx(
                prefs = highContrastGlassPrefs,
                apiLevel = 35,
                powerSaveMode = false,
                crossWindowBlurEnabled = true,
                density = 2.5f
            )
        )
    }

    @Test
    fun imeServiceWiresVoiceCommitDiffInkRecognizerAndWindowBlur() {
        val imeSrc = locateFile(
            "app/src/main/java/com/tapwing/keyboard/ime/TapwingInputMethodService.kt",
            "src/main/java/com/tapwing/keyboard/ime/TapwingInputMethodService.kt"
        ).readText()

        assertTrue(
            "TextInputCoordinator must wire onVoiceCommitDiff to voiceCoordinator.handleVoiceCommitDiff safely",
            "onVoiceCommitDiff = { event ->" in imeSrc &&
                "::voiceCoordinator.isInitialized" in imeSrc &&
                "voiceCoordinator.handleVoiceCommitDiff(event)" in imeSrc
        )
        assertTrue(
            "StylusHandwritingController must receive lazy MlKitDigitalInkRecognizer.create()",
            "inkRecognizer = MlKitDigitalInkRecognizer.create()" in imeSrc
        )
        val onDestroyIdx = imeSrc.indexOf("override fun onDestroy()")
        assertTrue(onDestroyIdx > 0)
        val onDestroyBlock = imeSrc.substring(onDestroyIdx, (onDestroyIdx + 700).coerceAtMost(imeSrc.length))
        assertTrue(
            "onDestroy must close stylusController to release the ink recognizer",
            "stylusController.close()" in onDestroyBlock
        )
        assertTrue(
            "Window blur must reuse resolveLiquidGlassBlurState and call setBackgroundBlurRadius",
            "resolveLiquidGlassBlurState(" in imeSrc &&
                "win.setBackgroundBlurRadius(radiusPx)" in imeSrc &&
                "isCrossWindowBlurEnabled" in imeSrc
        )
        assertFalse(
            "TapwingInputMethodService must not duplicate shouldUseHardwareBlur logic",
            "fun shouldUseHardwareBlur" in imeSrc
        )
    }

    @Test
    fun keyboardHostAndRootWireTranslatePanelSpeechCallbacksWithPrivacyGates() {
        val hostSrc = locateFile(
            "app/src/main/java/com/tapwing/keyboard/ime/KeyboardViewHost.kt",
            "src/main/java/com/tapwing/keyboard/ime/KeyboardViewHost.kt"
        ).readText()
        val rootSrc = locateFile(
            "app/src/main/java/com/tapwing/keyboard/ui/keyboard/TapwingKeyboardRoot.kt",
            "src/main/java/com/tapwing/keyboard/ui/keyboard/TapwingKeyboardRoot.kt"
        ).readText()

        assertTrue(
            "KeyboardViewHost must wire previewSpeechTranslation, commitPendingSpeechTranslation, undoLastSpeechTranslation, and cancelPendingSpeechTranslation",
            "bridge.voiceCoordinator.previewSpeechTranslation(" in hostSrc &&
                "bridge.voiceCoordinator.commitPendingSpeechTranslation()" in hostSrc &&
                "bridge.voiceCoordinator.undoLastSpeechTranslation()" in hostSrc &&
                "bridge.voiceCoordinator.cancelPendingSpeechTranslation()" in hostSrc
        )
        assertTrue(
            "onTranslateSpeech must fail closed in privateEditor, incognitoMode, or disallowed language tools",
            "snapshot.privateEditor || bridge.prefs.incognitoMode || !snapshot.languageToolsAllowed" in hostSrc
        )
        listOf(
            "onTranslateSpeech = onTranslateSpeech",
            "onStartVoiceDictation = onStartVoiceDictation",
            "onStopVoiceDictation = onStopVoiceDictation",
            "onCancelVoiceDictation = onCancelVoiceDictation",
            "onCommitTranslatedWithUndo = onCommitTranslatedWithUndo",
            "onUndoCommittedTranslation = onUndoCommittedTranslation"
        ).forEach { expected ->
            assertTrue("TapwingKeyboardRoot must forward $expected to TranslatePanel", expected in rootSrc)
        }
    }
}
