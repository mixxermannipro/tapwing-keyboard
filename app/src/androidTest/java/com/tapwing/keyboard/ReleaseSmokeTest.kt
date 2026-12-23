// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.UserManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.mlkit.vision.text.TextRecognition
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.llamatik.library.platform.LlamaBridge
import com.llamatik.library.platform.WhisperBridge
import com.tapwing.keyboard.ime.TapwingInputMethodService
import com.tapwing.keyboard.settings.SettingsActivity
import com.tapwing.keyboard.ui.keyboard.KeyActionType
import com.tapwing.keyboard.ui.keyboard.KeyboardLayoutPage
import com.tapwing.keyboard.ui.keyboard.KeyboardLayouts
import com.tapwing.keyboard.ui.keyboard.ShiftState
import com.tapwing.keyboard.ui.keyboard.resolveShiftTap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Release (R8-minified) smoke test — Issue #238.
 *
 * Runs ONLY against the release build (`connectedReleaseAndroidTest`) so that
 * R8 stripping/obfuscation regressions (the 2.11.x ComponentRegistrar /
 * WorkDatabase_Impl / Initializer startup crashes) fail in CI instead of on
 * user devices. Dex-level class loading uses `initialize = false` for native
 * engines (Sherpa/Llamatik): proving the class survived R8 and links, without
 * requiring arm64 native libraries on the (x86_64) emulator.
 */
@RunWith(AndroidJUnit4::class)
class ReleaseSmokeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<SettingsActivity>()

    private fun targetContext(): Context =
        InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun settingsLaunchesAndNavigates() {
        val privacyLabel = composeRule.activity.getString(R.string.nav_privacy)
        composeRule.onNodeWithText(privacyLabel).assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(privacyLabel).assertIsDisplayed()
    }

    @Test
    fun imeServiceIsDeclaredDirectBootAwareAndInitializes() {
        val context = targetContext()
        val component = ComponentName(context, TapwingInputMethodService::class.java)
        val info = context.packageManager.getServiceInfo(component, 0)
        assertNotNull("Tapwing IME service must be declared in the release manifest", info)
        assertTrue(
            "Tapwing IME service must stay directBootAware for the locked-state guard",
            info.directBootAware
        )
        assertTrue(
            "Tapwing IME service must be enabled in the release build",
            context.packageManager.getComponentEnabledSetting(component) !=
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        )
        // Static initialization must survive R8 (no stripped static state).
        val clazz = Class.forName(TapwingInputMethodService::class.java.name, true, javaClass.classLoader)
        assertEquals(TapwingInputMethodService::class.java.name, clazz.name)
        // Direct-boot locked-state guard entry point must be reachable without a crash.
        val userManager = context.getSystemService(UserManager::class.java)
        assertNotNull(userManager)
        userManager?.isUserUnlocked
    }

    @Test
    fun proguardSensitiveClassesSurviveReleaseMinification() {
        // ML Kit OCR (Play-services delivered), Sherpa-ONNX and Llamatik are the
        // libraries whose ProGuard-sensitive entry points broke in 2.11.x.
        assertClassLoads(TextRecognition::class.java.name)
        assertClassLoads(OfflineRecognizer::class.java.name)
        assertClassLoads(LlamaBridge::class.java.name)
        assertClassLoads(WhisperBridge::class.java.name)
        // Room / WorkManager only arrive transitively (ML Kit GenAI / AndroidX
        // startup). If R8 kept them, they must link; absence is tolerated here
        // because Tapwing does not depend on them directly (verified against
        // the release dex when this test was added).
        listOf("androidx.room.RoomDatabase", "androidx.work.WorkManager").forEach { name ->
            try {
                Class.forName(name, false, javaClass.classLoader)
            } catch (expected: ClassNotFoundException) {
                // Not bundled in the release APK — nothing to smoke.
            }
        }
    }

    @Test
    fun keyboardPageTransitionsAndShiftStateMachineSurviveRelease() {
        val letters = KeyboardLayouts.rowsFor(
            page = KeyboardLayoutPage.LETTERS,
            locale = "de",
            showGermanUmlauts = true,
            showNumberRow = true
        ).flatten()
        assertTrue(
            "LETTERS page must offer the ?123 symbols toggle",
            letters.any { it.label == "?123" && it.type == KeyActionType.SYMBOLS_TOGGLE }
        )
        assertTrue(
            "LETTERS page must contain typeable letter keys",
            letters.any { it.output.singleOrNull()?.isLetter() == true }
        )

        val symbols = KeyboardLayouts.rowsFor(
            page = KeyboardLayoutPage.SYMBOLS,
            locale = "de",
            showGermanUmlauts = true,
            showNumberRow = true
        ).flatten()
        assertTrue(
            "SYMBOLS page must offer the =\\< extended-symbols toggle",
            symbols.any { it.label == "=\\<" && it.type == KeyActionType.SYMBOLS_EXT_TOGGLE }
        )
        assertTrue(
            "SYMBOLS page must offer the ABC back-to-letters toggle",
            symbols.any { it.label == "ABC" && it.type == KeyActionType.SYMBOLS_TOGGLE }
        )

        val symbolsExt = KeyboardLayouts.rowsFor(
            page = KeyboardLayoutPage.SYMBOLS_EXT,
            locale = "de",
            showGermanUmlauts = true,
            showNumberRow = true
        ).flatten()
        assertTrue(
            "SYMBOLS_EXT page must offer the ABC back-to-letters toggle",
            symbolsExt.any { it.label == "ABC" && it.type == KeyActionType.SYMBOLS_TOGGLE }
        )

        // Shift: OFF -tap-> ONCE -double-tap-> CAPS_LOCK -tap-> OFF.
        val once = resolveShiftTap(
            currentState = ShiftState.OFF,
            activatedByAutoCap = false,
            lastManualTapUptimeMs = 0L,
            nowUptimeMs = 1_000L
        )
        assertEquals(ShiftState.ONCE, once.nextState)
        val caps = resolveShiftTap(
            currentState = ShiftState.ONCE,
            activatedByAutoCap = false,
            lastManualTapUptimeMs = once.lastManualTapUptimeMs,
            nowUptimeMs = once.lastManualTapUptimeMs + 100L
        )
        assertEquals(ShiftState.CAPS_LOCK, caps.nextState)
    }

    private fun assertClassLoads(fqcn: String) {
        try {
            val clazz = Class.forName(fqcn, false, javaClass.classLoader)
            assertNotNull("Expected ProGuard-sensitive class to survive R8: $fqcn", clazz)
        } catch (e: ClassNotFoundException) {
            fail("ProGuard-sensitive class stripped from release build: $fqcn")
        } catch (e: LinkageError) {
            fail("ProGuard-sensitive class present but unlinkable in release build: $fqcn (${e.message})")
        }
    }
}
