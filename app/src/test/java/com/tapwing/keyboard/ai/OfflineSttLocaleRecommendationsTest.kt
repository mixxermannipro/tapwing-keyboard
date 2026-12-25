// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineSttLocaleRecommendationsTest {

    private val globalLocales = listOf(
        "de-DE", "de-AT", "de_CH",
        "en-US", "en-GB", "en-AU",
        "fr-FR", "fr-CA",
        "es-ES", "es-MX",
        "it-IT", "pt-PT", "pt-BR", "nl-NL", "pl-PL",
        "tr-TR", "ru-RU", "uk-UA", "ar-SA", "ar-EG", "el-GR",
        "he-IL", "iw-IL", "fa-IR", "vi-VN", "id-ID", "in-ID",
        "ja-JP", "zh-CN", "zh-TW", "nb-NO", "no-NO",
        "cs-CZ", "sk-SK", "hu-HU", "ro-RO", "hr-HR", "sv-SE", "da-DK", "fi-FI",
        "colemak", "dvorak"
    )

    private val ramTiers = listOf(2, 3, 4, 6, 8, 12)

    @Test
    fun normalizesRegionalAndLegacyLocaleCodesConsistently() {
        assertEquals("de", LocalModelCatalog.normalizeSpeechLocale("de-AT"))
        assertEquals("de", LocalModelCatalog.normalizeSpeechLocale("de_CH"))
        assertEquals("en", LocalModelCatalog.normalizeSpeechLocale("en-GB"))
        assertEquals("en", LocalModelCatalog.normalizeSpeechLocale("  EN_us "))
        assertEquals("en", LocalModelCatalog.normalizeSpeechLocale("colemak"))
        assertEquals("en", LocalModelCatalog.normalizeSpeechLocale("dvorak"))
        assertEquals("es", LocalModelCatalog.normalizeSpeechLocale("es-MX"))
        assertEquals("fr", LocalModelCatalog.normalizeSpeechLocale("fr-CA"))
        assertEquals("pt", LocalModelCatalog.normalizeSpeechLocale("pt-BR"))
        assertEquals("zh", LocalModelCatalog.normalizeSpeechLocale("zh-Hans-CN"))
        assertEquals("he", LocalModelCatalog.normalizeSpeechLocale("iw-IL"))
        assertEquals("id", LocalModelCatalog.normalizeSpeechLocale("in-ID"))
        assertEquals("nb", LocalModelCatalog.normalizeSpeechLocale("no-NO"))
        assertEquals("sr", LocalModelCatalog.normalizeSpeechLocale("sr-Latn-RS"))
        assertEquals("en", LocalModelCatalog.normalizeSpeechLocale(""))
        assertEquals("auto", LocalModelCatalog.normalizeSpeechLocale("auto"))
    }

    @Test
    fun recommendationsNeverExceedDeviceRamAndAlwaysSupportLocale() {
        val pinnedIds = LocalModelCatalog.speechModels.map { it.id }.toSet()

        for (locale in globalLocales) {
            for (ramGb in ramTiers) {
                for (multilingual in listOf(false, true)) {
                    val rec = LocalModelCatalog.recommendedForLocale(
                        locale = locale,
                        multilingual = multilingual,
                        totalRamGb = ramGb
                    )
                    assertTrue("Must use existing pinned speech model for $locale/$ramGb/$multilingual: ${rec.id}", rec.id in pinnedIds)
                    assertTrue("Model ${rec.id} must support $locale", rec.supportsLocale(locale))
                    assertTrue(
                        "Model ${rec.id} (minRam=${rec.minRamGb} GB) exceeds device RAM ${ramGb} GB for $locale/$multilingual",
                        rec.minRamGb <= ramGb
                    )
                    if (multilingual) {
                        assertTrue(
                            "Multilingual recommendation ${rec.id} for $locale/$ramGb must support code-switching",
                            rec.supportsMultilingualCodeSwitching
                        )
                    }
                    assertTrue("Pinned SHA-256 missing for ${rec.id}", rec.sha256.length == 64)
                    assertTrue("Pinned exactSizeBytes missing for ${rec.id}", rec.exactSizeBytes > 0L)
                }

                val curated = LocalModelCatalog.curatedPrimarySpeechModels(locale = locale, totalRamGb = ramGb)
                assertTrue("curatedPrimarySpeechModels($locale, $ramGb) must be non-empty", curated.isNotEmpty())
                assertEquals("curatedPrimarySpeechModels($locale, $ramGb) must be distinct", curated.size, curated.distinctBy { it.id }.size)
                for (spec in curated) {
                    assertTrue("${spec.id} must be pinned speech model", spec.id in pinnedIds)
                    assertTrue("${spec.id} must support $locale", spec.supportsLocale(locale))
                    assertTrue("${spec.id} (minRam=${spec.minRamGb}) exceeds $ramGb GB RAM for $locale", spec.minRamGb <= ramGb)
                }
            }
        }
    }

    @Test
    fun legacyNoRamCallsPreservePinnedCompatibilityAndNeverRecommendUnsupportedModels() {
        // Exact compatibility checks with existing API expectations.
        assertEquals("sherpa-fastconformer-de-pc-int8", LocalModelCatalog.recommendedForLocale("de-AT").id)
        assertEquals("sherpa-canary-180m-flash-int8", LocalModelCatalog.recommendedForLocale("en-GB").id)
        assertEquals("sherpa-canary-180m-flash-int8", LocalModelCatalog.recommendedForLocale("es-MX").id)
        assertEquals("sherpa-canary-180m-flash-int8", LocalModelCatalog.recommendedForLocale("fr-CA").id)
        assertEquals("sherpa-parakeet-ultra-0.6b-int8", LocalModelCatalog.recommendedForLocale("pt-BR").id)
        assertEquals("sherpa-parakeet-ultra-0.6b-int8", LocalModelCatalog.recommendedForLocale("it-IT").id)
        assertEquals("sherpa-parakeet-ultra-0.6b-int8", LocalModelCatalog.recommendedForLocale("nl-NL").id)
        assertEquals("sherpa-parakeet-ultra-0.6b-int8", LocalModelCatalog.recommendedForLocale("pl-PL").id)
        assertEquals("sherpa-parakeet-ultra-0.6b-int8", LocalModelCatalog.recommendedForLocale("ru-RU").id)
        assertEquals("sherpa-parakeet-ultra-0.6b-int8", LocalModelCatalog.recommendedForLocale("uk-UA").id)
        assertEquals("sherpa-parakeet-ultra-0.6b-int8", LocalModelCatalog.recommendedForLocale("el-GR").id)
        assertEquals("whisper-base-q5_1", LocalModelCatalog.recommendedForLocale("tr-TR").id)
        assertEquals("whisper-base-q5_1", LocalModelCatalog.recommendedForLocale("ar-SA").id)
        assertEquals("whisper-base-q5_1", LocalModelCatalog.recommendedForLocale("he-IL").id)
        assertEquals("whisper-base-q5_1", LocalModelCatalog.recommendedForLocale("fa-IR").id)
        assertEquals("whisper-base-q5_1", LocalModelCatalog.recommendedForLocale("vi-VN").id)
        assertEquals("whisper-base-q5_1", LocalModelCatalog.recommendedForLocale("id-ID").id)
        assertEquals("whisper-base-q5_1", LocalModelCatalog.recommendedForLocale("ja-JP").id)
        assertEquals("whisper-base-q5_1", LocalModelCatalog.recommendedForLocale("zh-CN").id)

        // Curated lists without RAM must never recommend German FastConformer for non-German locales.
        for (locale in globalLocales) {
            val curated = LocalModelCatalog.curatedPrimarySpeechModels(locale)
            assertTrue("curatedPrimarySpeechModels($locale) must be non-empty", curated.isNotEmpty())
            assertTrue(
                "Every curated model for $locale must support $locale: ${curated.map { it.id }}",
                curated.all { it.supportsLocale(locale) }
            )
            if (LocalModelCatalog.normalizeSpeechLocale(locale) != "de") {
                assertFalse(
                    "German-only model must not be curated for $locale",
                    curated.any { it.id == "sherpa-fastconformer-de-pc-int8" }
                )
            }
        }
    }

    @Test
    fun flagshipAndMidTierRamSelectOptimalLocalEnginesPerLanguageFamily() {
        // 2 GB ultra-low RAM
        assertEquals("sherpa-streaming-zipformer-de", LocalModelCatalog.recommendedForLocale("de-AT", totalRamGb = 2).id)
        assertEquals("whisper-tiny-q5_1", LocalModelCatalog.recommendedForLocale("de-AT", multilingual = true, totalRamGb = 2).id)
        assertEquals("whisper-tiny-q5_1", LocalModelCatalog.recommendedForLocale("en-GB", totalRamGb = 2).id)

        // 3-4 GB low/mid RAM
        assertEquals("sherpa-fastconformer-de-pc-int8", LocalModelCatalog.recommendedForLocale("de-DE", totalRamGb = 3).id)
        assertEquals("sherpa-canary-180m-flash-int8", LocalModelCatalog.recommendedForLocale("fr-CA", totalRamGb = 3).id)
        assertEquals("whisper-base-q5_1", LocalModelCatalog.recommendedForLocale("it-IT", totalRamGb = 3).id)
        assertEquals("whisper-small-q5_1", LocalModelCatalog.recommendedForLocale("ar-SA", totalRamGb = 4).id)
        assertEquals("whisper-small-q5_1", LocalModelCatalog.recommendedForLocale("tr-TR", multilingual = true, totalRamGb = 4).id)

        // 6 GB modern RAM: fast Sherpa-ONNX for every supported language family
        assertEquals("sherpa-parakeet-v2-en-int8", LocalModelCatalog.recommendedForLocale("en-GB", totalRamGb = 6).id)
        assertEquals("sherpa-parakeet-ultra-0.6b-int8", LocalModelCatalog.recommendedForLocale("el-GR", totalRamGb = 6).id)
        assertEquals("sherpa-parakeet-ultra-0.6b-int8", LocalModelCatalog.recommendedForLocale("pt-BR", totalRamGb = 6).id)
        assertEquals("sherpa-nemotron-3.5-streaming-multilingual-int8", LocalModelCatalog.recommendedForLocale("tr-TR", totalRamGb = 6).id)
        assertEquals("sherpa-nemotron-3.5-streaming-multilingual-int8", LocalModelCatalog.recommendedForLocale("ar-SA", totalRamGb = 6).id)
        assertEquals("sherpa-nemotron-3.5-streaming-multilingual-int8", LocalModelCatalog.recommendedForLocale("vi-VN", totalRamGb = 6).id)
        assertEquals("sherpa-nemotron-3.5-streaming-multilingual-int8", LocalModelCatalog.recommendedForLocale("ja-JP", totalRamGb = 6).id)
        assertEquals("sherpa-nemotron-3.5-streaming-multilingual-int8", LocalModelCatalog.recommendedForLocale("zh-CN", totalRamGb = 6).id)
        assertEquals("sherpa-nemotron-3.5-streaming-multilingual-int8", LocalModelCatalog.recommendedForLocale("no-NO", totalRamGb = 6).id)

        // Whisper-only locales scale cleanly to Large-v3-Turbo on 8+ GB
        assertEquals("whisper-small-q5_1", LocalModelCatalog.recommendedForLocale("he-IL", totalRamGb = 6).id)
        assertEquals("whisper-large-v3-turbo-q5_0", LocalModelCatalog.recommendedForLocale("he-IL", totalRamGb = 8).id)
        assertEquals("whisper-large-v3-turbo-q5_0", LocalModelCatalog.recommendedForLocale("fa-IR", totalRamGb = 8).id)
        assertEquals("whisper-large-v3-turbo-q5_0", LocalModelCatalog.recommendedForLocale("id-ID", totalRamGb = 8).id)
    }

    @Test
    fun speechRecommendationGuidanceReportsSizeAndRamAccurately() {
        val deRec = LocalModelCatalog.speechRecommendationGuidance("de-AT", multilingual = false, totalRamGb = 4)
        assertEquals("de", deRec.normalizedLocale)
        assertEquals(103, deRec.approxSizeMb)
        assertEquals(3, deRec.minRamGb)
        assertTrue(deRec.fitsDeviceRam)
        assertTrue(deRec.guidanceDe.contains("103 MB"))
        assertTrue(deRec.guidanceDe.contains("3 GB RAM"))
        assertTrue(deRec.guidanceEn.contains("103 MB"))
        assertTrue(deRec.guidanceEn.contains("3+ GB RAM"))

        val constrained = LocalModelCatalog.speechRecommendationGuidance("ja-JP", multilingual = false, totalRamGb = 1)
        assertEquals("ja", constrained.normalizedLocale)
        assertFalse(constrained.fitsDeviceRam)
        assertEquals("whisper-tiny-q5_1", constrained.spec.id)
        assertTrue(constrained.guidanceEn.contains("device: 1 GB"))
    }

    @Test
    fun modelManagerSelectsBestInstalledSpeechSpecRespectingLocaleAndRam() {
        assertNull(
            LocalModelManager.selectBestInstalledSpeechSpec(
                installedIds = emptySet(),
                preferredId = "",
                locale = "en-GB"
            )
        )

        // When preferred is empty, pick the catalog recommendation (Parakeet v2 EN) over Nemotron on 6 GB.
        val enPick = LocalModelManager.selectBestInstalledSpeechSpec(
            installedIds = setOf(
                "sherpa-nemotron-3.5-streaming-multilingual-int8",
                "sherpa-parakeet-v2-en-int8",
                "whisper-base-q5_1"
            ),
            preferredId = "",
            locale = "en-GB",
            preferMultilingual = false,
            totalRamGb = 6
        )
        assertNotNull(enPick)
        assertEquals("sherpa-parakeet-v2-en-int8", enPick?.id)

        // On 4 GB RAM, skip 6 GB Nemotron even if installed and select RAM-fitting Whisper Small for Arabic.
        val arLowRam = LocalModelManager.selectBestInstalledSpeechSpec(
            installedIds = setOf(
                "sherpa-nemotron-3.5-streaming-multilingual-int8",
                "whisper-small-q5_1"
            ),
            preferredId = "sherpa-nemotron-3.5-streaming-multilingual-int8",
            locale = "ar-SA",
            preferMultilingual = true,
            totalRamGb = 4
        )
        assertEquals("whisper-small-q5_1", arLowRam?.id)

        // Explicit preferred model that fits RAM and supports locale wins.
        val dePreferred = LocalModelManager.selectBestInstalledSpeechSpec(
            installedIds = setOf("sherpa-fastconformer-de-pc-int8", "sherpa-streaming-zipformer-de"),
            preferredId = "sherpa-streaming-zipformer-de",
            locale = "de-AT",
            preferMultilingual = false,
            totalRamGb = 6
        )
        assertEquals("sherpa-streaming-zipformer-de", dePreferred?.id)

        // Legacy Hebrew code falls back cleanly to installed Whisper model instead of German FastConformer.
        val iwFallback = LocalModelManager.selectBestInstalledSpeechSpec(
            installedIds = setOf("sherpa-fastconformer-de-pc-int8", "whisper-base-q5_1"),
            preferredId = "sherpa-fastconformer-de-pc-int8",
            locale = "iw-IL",
            preferMultilingual = false,
            totalRamGb = 4
        )
        assertEquals("whisper-base-q5_1", iwFallback?.id)

        // If only an oversized model is installed, still fall back rather than returning null.
        val lastResort = LocalModelManager.selectBestInstalledSpeechSpec(
            installedIds = setOf("sherpa-nemotron-3.5-streaming-multilingual-int8"),
            preferredId = "",
            locale = "tr-TR",
            preferMultilingual = false,
            totalRamGb = 3
        )
        assertEquals("sherpa-nemotron-3.5-streaming-multilingual-int8", lastResort?.id)
    }
}
