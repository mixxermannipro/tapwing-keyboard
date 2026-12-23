// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.baselineprofile

import android.content.ComponentName
import android.content.Intent
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Baseline Profile generator for Tapwing (Issue #236, IME flows #374).
 *
 * Run on a device/emulator with:
 *   ./gradlew :baselineprofile:connectedAndroidTest
 *
 * The generated profile is written to
 * `app/src/main/baseline-prof.txt` (contribution location read by AGP when
 * packaging release builds) — see docs/BASELINE_PROFILE.md.
 *
 * Covered flows:
 * - Settings cold launch + one navigation level (Privacy).
 * - IME cold inflate + rapid typing + ?123/ABC page switches + Emoji and
 *   Clipboard panel entry, against the debug-only editor host
 *   `DebugImeTestActivity` (so a debug build of the app must be installed
 *   before running the generator). Every IME step is best-effort: a missing
 *   key/panel node or a non-Tapwing IME skips that step instead of aborting
 *   profile generation, and the Settings flow always runs regardless.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    /** Best effort: make Tapwing the active IME so the IME service process
     *  is warm/initialized during profiling. Failure (e.g. shell
     *  restrictions) must not abort profile generation. */
    private fun enableTapwingImeBestEffort() {
        try {
            val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
            uiAutomation.executeShellCommand(
                "ime enable com.tapwing.keyboard/.ime.TapwingInputMethodService"
            )
            uiAutomation.executeShellCommand(
                "ime set com.tapwing.keyboard/.ime.TapwingInputMethodService"
            )
        } catch (ignored: Exception) {
            // Continue with the flows below regardless.
        }
    }

    private fun clickIfPresent(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = 3_000
    ): Boolean {
        val obj = device.wait(Until.findObject(selector), timeoutMs) ?: return false
        return try {
            obj.click()
            device.waitForIdle()
            true
        } catch (ignored: Exception) {
            false
        }
    }

    private fun clickTextIfPresent(
        device: UiDevice,
        text: String,
        timeoutMs: Long = 3_000
    ): Boolean =
        clickIfPresent(device, By.text(text), timeoutMs)

    private fun clickDescriptionIfPresent(
        device: UiDevice,
        description: String,
        timeoutMs: Long = 3_000
    ): Boolean =
        clickIfPresent(device, By.desc(description), timeoutMs)

    @Test
    fun generateSettingsProfile() {
        enableTapwingImeBestEffort()

        baselineProfileRule.collect(
            packageName = "com.tapwing.keyboard",
            maxIterations = 3,
        ) {
            pressHome()
            startActivityAndWait(
                    Intent().setComponent(
                        ComponentName(
                            "com.tapwing.keyboard",
                            "com.tapwing.keyboard.settings.SettingsActivity"
                        )
                    )
                )
            device.waitForIdle()

            // One navigation level so settings route classes join the profile.
            // Label is localized (DE on German devices, EN otherwise).
            var privacyEntry = device.wait(Until.findObject(By.textContains("Datenschutz")), 3_000)
            if (privacyEntry == null) {
                privacyEntry = device.wait(Until.findObject(By.textContains("Privacy")), 3_000)
            }
            privacyEntry?.click()
            device.waitForIdle()
            device.pressBack()
            device.waitForIdle()
        }
    }

    @Test
    fun generateImeTypingProfile() {
        enableTapwingImeBestEffort()

        baselineProfileRule.collect(
            packageName = "com.tapwing.keyboard",
            maxIterations = 3,
        ) {
            pressHome()
            // Editor host: debug-only activity with a plain EditText. A
            // release build has no such host, so the IME steps below are
            // best-effort and silently skip when the host cannot start.
            val hostStarted = try {
                startActivityAndWait(
                    Intent().setComponent(
                        ComponentName(
                            "com.tapwing.keyboard",
                            "com.tapwing.keyboard.debug.DebugImeTestActivity"
                        )
                    )
                )
                true
            } catch (ignored: Exception) {
                false
            }
            if (!hostStarted) {
                device.waitForIdle()
                return@collect
            }

            // Focus the field: this cold-inflates the IME input view.
            clickIfPresent(device, By.clazz("android.widget.EditText"))
            device.wait(Until.findObject(By.pkg("com.tapwing.keyboard")), 5_000)

            // Rapid typing through real key taps (exercises the typing
            // path, suggestions and autocorrect).
            for (key in listOf("H", "a", "l", "l", "o")) {
                if (!clickTextIfPresent(device, key, timeoutMs = 2_000)) break
            }
            device.waitForIdle()

            // ?123 page switch, then back to letters.
            if (clickTextIfPresent(device, "?123")) {
                device.waitForIdle()
                clickTextIfPresent(device, "ABC")
                device.waitForIdle()
            }

            // Panel entry points (localized content descriptions; EN first).
            if (clickDescriptionIfPresent(device, "Open clipboard history")) device.pressBack()
            if (clickDescriptionIfPresent(device, "Emoji picker")) device.pressBack()
            if (clickDescriptionIfPresent(device, "Zwischenablage öffnen")) device.pressBack()
            if (clickDescriptionIfPresent(device, "Emoji-Auswahl")) device.pressBack()
            device.waitForIdle()
        }
    }
}
