// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.baselineprofile

import android.content.ComponentName
import android.content.Intent
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Macrobenchmark smoke benchmark for the Settings cold start (Issue #236).
 *
 * Macrobenchmark numbers are only meaningful on a physical device (not on
 * emulators); run with:
 *   ./gradlew :baselineprofile:connectedAndroidTest
 *
 * CompilationMode.None measures the fully interpreted/JIT path (worst case
 * without a Baseline Profile); compare against CompilationMode.Partial()
 * after a profile is in place. IME inflate / typing frame-time benchmarks
 * need an editor host and are documented as follow-ups in
 * docs/BASELINE_PROFILE.md.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun settingsColdStart() {
        benchmarkRule.measureRepeated(
            packageName = "com.tapwing.keyboard",
            metrics = listOf(StartupTimingMetric()),
            compilationMode = CompilationMode.None(),
            iterations = 5,
            setupBlock = { pressHome() },
            measureBlock = {
                startActivityAndWait(
                    Intent().setComponent(
                        ComponentName(
                            "com.tapwing.keyboard",
                            "com.tapwing.keyboard.settings.SettingsActivity"
                        )
                    )
                )
            }
        )
    }
}
