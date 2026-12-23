// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.baselineprofile

import android.content.ComponentName
import android.content.Intent
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Baseline Profile generator for Tapwing (Issue #236).
 *
 * Run on a device/emulator with:
 *   ./gradlew :baselineprofile:connectedAndroidTest
 *
 * The generated profile is written to
 * `app/src/main/baseline-prof.txt` (contribution location read by AGP when
 * packaging release builds) — see docs/BASELINE_PROFILE.md.
 *
 * Covered flows: Settings cold launch + one navigation level (Privacy).
 * IME cold inflate, rapid typing, ?123/=\\< page switches, Emoji and
 * Clipboard panels need a text editor host to focus while Tapwing is the
 * active IME; the enable/set shell commands below pre-select Tapwing so a
 * future editor-host step can extend this generator (documented in
 * docs/BASELINE_PROFILE.md).
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun generateSettingsProfile() {
        // Best effort: make Tapwing the active IME so the IME service process
        // is warm/initialized during profiling. Failure here (e.g. shell
        // restrictions) must not abort profile generation for Settings.
        try {
            val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
            uiAutomation.executeShellCommand(
                "ime enable com.tapwing.keyboard/.ime.TapwingInputMethodService"
            )
            uiAutomation.executeShellCommand(
                "ime set com.tapwing.keyboard/.ime.TapwingInputMethodService"
            )
        } catch (ignored: Exception) {
            // Continue with the Settings flow only.
        }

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
}
