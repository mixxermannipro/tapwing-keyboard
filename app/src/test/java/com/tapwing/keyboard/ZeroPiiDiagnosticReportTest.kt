// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.data.ZeroPiiDiagnosticInput
import com.tapwing.keyboard.data.ZeroPiiDiagnosticReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZeroPiiDiagnosticReportTest {

    private fun baseInput() = ZeroPiiDiagnosticInput(
        appVersionName = "2.11.1",
        versionCode = 31L,
        abi = "arm64-v8a",
        androidApi = 36,
        totalRamGb = 7.5,
        thermalStatus = 0,
        powerSaveMode = false,
        activeLocaleCode = "de",
        voiceEngine = "AUTO_LOCAL_FIRST",
        voiceTier = "AUTO",
        aiProvider = "LOCAL_RULES",
        inlineAutofillStatus = "enabled",
        installedModelIds = listOf("sherpa-whisper-small", "gemma-4-e2b")
    )

    @Test
    fun rendersAllCodeFieldsDeterministically() {
        val report = ZeroPiiDiagnosticReport.render(baseInput())
        val expectedLines = listOf(
            "Tapwing Diagnostic Report (Zero-PII)",
            "app_version=2.11.1",
            "version_code=31",
            "abi=arm64-v8a",
            "android_api=36",
            "ram_gb=7.5",
            "thermal_status=0",
            "power_save_mode=off",
            "locale=de",
            "voice_engine=AUTO_LOCAL_FIRST",
            "voice_tier=AUTO",
            "ai_provider=LOCAL_RULES",
            "inline_autofill=enabled",
            "installed_models=sherpa-whisper-small,gemma-4-e2b",
            "installed_model_count=2"
        )
        for (line in expectedLines) {
            assertTrue("Missing report line: $line\n---\n$report", report.lines().contains(line))
        }
        assertEquals(report, ZeroPiiDiagnosticReport.render(baseInput()))
    }

    @Test
    fun secretsPathsAndTypedTextNeverReachTheReport() {
        val hostile = baseInput().copy(
            appVersionName = "2.11.1",
            abi = "/home/manuel/.ssh/id_rsa",
            activeLocaleCode = "mein geheimer eingegebener text",
            voiceEngine = "sk-live-1234567890abcdef",
            voiceTier = "Bearer abcdef0123456789",
            aiProvider = "api_key=supersecretvalue",
            inlineAutofillStatus = "C:\\Users\\Manuel\\passwords.txt",
            installedModelIds = listOf(
                "sk-proj-abcdef1234567890",
                "typed sentence with spaces",
                "/data/user/0/com.tapwing.keyboard/files/model.bin",
                "valid-model-id"
            )
        )
        val report = ZeroPiiDiagnosticReport.render(hostile)

        val forbidden = listOf(
            "manuel",
            "id_rsa",
            "geheim",
            "eingegebener",
            "sk-live",
            "1234567890abcdef",
            "Bearer",
            "abcdef0123456789",
            "supersecretvalue",
            "passwords.txt",
            "typed sentence",
            "model.bin",
            "/home/",
            "C:"
        )
        for (secret in forbidden) {
            assertFalse("Report leaked '$secret':\n$report", report.contains(secret))
        }
        // The one legitimate catalog-shaped ID survives; hostile ones are dropped.
        assertTrue("Expected valid model id in report:\n$report", report.contains("valid-model-id"))
        assertTrue("Expected unknown abi fallback:\n$report", report.contains("abi=unknown"))
        assertTrue("Expected unknown locale fallback:\n$report", report.contains("locale=unknown"))
    }

    @Test
    fun invalidNumbersDegradeToUnknownInsteadOfGarbage() {
        val report = ZeroPiiDiagnosticReport.render(
            baseInput().copy(
                versionCode = 0L,
                androidApi = 0,
                totalRamGb = Double.NaN,
                thermalStatus = 99,
                installedModelIds = emptyList()
            )
        )
        assertTrue(report.contains("version_code=unknown"))
        assertTrue(report.contains("android_api=unknown"))
        assertTrue(report.contains("ram_gb=unknown"))
        assertTrue(report.contains("thermal_status=unknown"))
        assertTrue(report.contains("installed_models=none"))
        assertTrue(report.contains("installed_model_count=0"))
    }

    @Test
    fun sanitizeCodeAllowlistRules() {
        assertEquals("arm64-v8a", ZeroPiiDiagnosticReport.sanitizeCode("arm64-v8a"))
        assertEquals("de_CH", ZeroPiiDiagnosticReport.sanitizeCode("de_CH"))
        assertEquals("2.11.1", ZeroPiiDiagnosticReport.sanitizeCode("2.11.1"))
        assertEquals("AUTO_LOCAL_FIRST", ZeroPiiDiagnosticReport.sanitizeCode("AUTO_LOCAL_FIRST"))
        assertEquals("unknown", ZeroPiiDiagnosticReport.sanitizeCode(null))
        assertEquals("unknown", ZeroPiiDiagnosticReport.sanitizeCode("   "))
        assertEquals("unknown", ZeroPiiDiagnosticReport.sanitizeCode("two words"))
        assertEquals("unknown", ZeroPiiDiagnosticReport.sanitizeCode("a/b"))
        assertEquals("unknown", ZeroPiiDiagnosticReport.sanitizeCode("a\\b"))
        assertEquals("unknown", ZeroPiiDiagnosticReport.sanitizeCode("sk-abc123"))
        assertEquals("unknown", ZeroPiiDiagnosticReport.sanitizeCode("has space and more"))
        assertEquals("unknown", ZeroPiiDiagnosticReport.sanitizeCode("emoji-🎉-id"))
        assertEquals(64, ZeroPiiDiagnosticReport.sanitizeCode("a".repeat(200)).length)
    }
}
