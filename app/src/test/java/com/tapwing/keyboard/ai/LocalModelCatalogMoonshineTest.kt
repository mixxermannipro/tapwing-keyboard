// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModelCatalogMoonshineTest {

    private val expectedCommit = "e318117203f245fda2ca0142db6b8c057d86671c"
    private val expectedFileNames = setOf(
        "adapter.ort",
        "cross_kv.ort",
        "decoder_kv.ort",
        "encoder.ort",
        "frontend.model.ort",
        "frontend.weights.ort",
        "streaming_config.json",
        "tokenizer.bin"
    )
    private val sha256Regex = Regex("^[0-9a-f]{64}$")
    private val commitRegex = Regex("^[0-9a-f]{40}$")

    @Test
    fun allMoonshineEntriesAreCommitPinnedMitVerifiedAndComplete() {
        val models = LocalModelCatalog.moonshineModels
        assertEquals(13, models.size)
        assertEquals(models.size, models.map { it.id }.toSet().size)

        for (spec in models) {
            assertTrue("${spec.id} commitSha must be 40-hex", commitRegex.matches(spec.commitSha))
            assertEquals(expectedCommit, spec.commitSha)
            assertEquals("MIT", spec.licenseName)
            assertEquals("https://github.com/moonshine-ai/moonshine/blob/main/LICENSE", spec.licenseUrl)
            assertTrue("${spec.id} repoUrl must be https", spec.repoUrl.startsWith("https://"))
            assertTrue("${spec.id} baseRepoUrl must be https", spec.baseRepoUrl.startsWith("https://"))
            assertTrue("${spec.id} attributionNotice non-blank", spec.attributionNotice.isNotBlank())
            assertTrue("${spec.id} commercialUseNote non-blank", spec.commercialUseNote.isNotBlank())
            assertTrue("${spec.id} formatNote non-blank", spec.formatNote.isNotBlank())
            assertEquals("${spec.id} must pin the exact 8 runtime files", expectedFileNames, spec.files.map { it.fileName }.toSet())
            assertEquals("${spec.id} totalSizeBytes must equal sum of files", spec.files.sumOf { it.exactSizeBytes }, spec.totalSizeBytes)

            for (file in spec.files) {
                assertTrue("${spec.id}/${file.fileName} exactSizeBytes > 0", file.exactSizeBytes > 0L)
                assertTrue("${spec.id}/${file.fileName} sha256 must be 64-hex", sha256Regex.matches(file.sha256))
                val url = spec.fileDownloadUrl(file)
                assertTrue("URL must be commit-pinned HTTPS: $url", url.startsWith("https://huggingface.co/moonshine-ai/moonshine-voice-assets/resolve/$expectedCommit/"))
                assertTrue("URL must not track mutable main branch: $url", "/resolve/main/" !in url)
                assertTrue("URL must end with filename: $url", url.endsWith("/${file.fileName}"))
            }
        }
    }

    @Test
    fun localeLookupCoversVerifiedMitLanguagesAndExcludesUkrainianV1() {
        val ar = LocalModelCatalog.moonshineModelsForLocale("ar-EG")
        assertEquals(listOf("moonshine-v2-tiny-streaming-ar"), ar.map { it.id })
        assertTrue(LocalModelCatalog.findMoonshineById("moonshine-v2-tiny-streaming-ar")!!.supportsLocale("ar-SA"))

        val de = LocalModelCatalog.moonshineModelsForLocale("de-AT")
        assertEquals(
            setOf("moonshine-v2-tiny-streaming-de", "moonshine-v2-small-streaming-de"),
            de.map { it.id }.toSet()
        )

        val en = LocalModelCatalog.moonshineModelsForLocale("en-US")
        assertEquals(
            setOf(
                "moonshine-v2-tiny-streaming-en",
                "moonshine-v2-small-streaming-en",
                "moonshine-v2-medium-streaming-en"
            ),
            en.map { it.id }.toSet()
        )

        val es = LocalModelCatalog.moonshineModelsForLocale("es-ES")
        assertEquals(
            setOf("moonshine-v2-tiny-streaming-es", "moonshine-v2-small-streaming-es"),
            es.map { it.id }.toSet()
        )

        // Legacy non-streaming Ukrainian Moonshine v1 uses the non-commercial Community License and must stay excluded.
        assertTrue(LocalModelCatalog.moonshineModelsForLocale("uk-UA").isEmpty())
        assertTrue(LocalModelCatalog.moonshineModels.none { it.languageCode == "uk" })
    }

    @Test
    fun moonshineCatalogIsMirroredInLicensesAndDisjointFromAllModels() {
        val moonshineIds = LocalModelCatalog.moonshineModels.map { it.id }.toSet()
        val allIds = LocalModelCatalog.allModels.map { it.id }.toSet()
        assertTrue("moonshineModels must stay disjoint from allModels until #342/#343", moonshineIds.intersect(allIds).isEmpty())

        val notices = OpenSourceLicensesCatalog.moonshineModels
        assertEquals(LocalModelCatalog.moonshineModels.size, notices.size)
        for (notice in notices) {
            assertEquals("MIT", notice.license)
            assertTrue(notice.url.startsWith("https://"))
            assertTrue(notice.copyrightOrAuthor.contains("Moonshine AI"))
            assertTrue(notice.note.contains(expectedCommit))
        }
    }
}
