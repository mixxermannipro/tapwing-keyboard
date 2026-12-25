// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import com.tapwing.keyboard.dictionary.OfflineDictionaryPackManager

data class OpenSourceNotice(
    val name: String,
    val license: String,
    val copyrightOrAuthor: String,
    val url: String,
    val note: String = ""
)

/**
 * Central catalog of bundled third-party libraries and separately downloaded on-device models /
 * dictionaries with their upstream licenses, attribution notices, and links.
 */
object OpenSourceLicensesCatalog {

    /** Google ML Kit is linked in the play flavor only (Issue #326). */
    private val mlKitNotices: List<OpenSourceNotice> = if (DistributionCapabilities.INCLUDES_GOOGLE_ML_KIT) {
        listOf(
            OpenSourceNotice(
                name = "Google Play Services ML Kit (Text Recognition, Digital Ink & GenAI)",
                license = "Android Software Development Kit License / Google APIs Terms",
                copyrightOrAuthor = "Google LLC",
                url = "https://developers.google.com/ml-kit/terms",
                note = "Includes play-services-mlkit-text-recognition 19.0.2, digital-ink-recognition 19.0.0, genai-prompt 1.0.0, genai-proofreading 1.0.0-beta1, genai-rewriting 1.0.0-beta1, and genai-speech-recognition 1.0.0-beta1 (covered by GPLv3 Sec. 7 exception)"
            )
        )
    } else {
        emptyList()
    }

    val libraries: List<OpenSourceNotice> = mlKitNotices + listOf(
        OpenSourceNotice(
            name = "AndroidX & Jetpack Compose",
            license = "Apache-2.0",
            copyrightOrAuthor = "The Android Open Source Project",
            url = "https://developer.android.com/jetpack",
            note = "Core-KTX, Lifecycle, Activity-Compose, SavedState-KTX, DataStore, Autofill, Window 1.5.0, Material 3, ProfileInstaller (Baseline Profiles; Macrobenchmark is test-only and not bundled)"
        ),
        OpenSourceNotice(
            name = "Kotlin Standard Library & Coroutines",
            license = "Apache-2.0",
            copyrightOrAuthor = "JetBrains s.r.o. and Kotlin Contributors",
            url = "https://github.com/JetBrains/kotlinx.coroutines",
            note = "Includes kotlinx-coroutines-guava (transitive Guava / ListenableFuture, Apache-2.0)"
        ),
        OpenSourceNotice(
            name = "Sherpa-ONNX (k2-fsa)",
            license = "Apache-2.0",
            copyrightOrAuthor = "Xiaomi Corp. / k2-fsa contributors",
            url = "https://github.com/k2-fsa/sherpa-onnx",
            note = "Includes statically linked ONNX Runtime (MIT License, Microsoft Corporation)"
        ),
        OpenSourceNotice(
            name = "Llamatik & llama.cpp",
            license = "MIT / Apache-2.0",
            copyrightOrAuthor = "Llamatik & Georgi Gerganov / llama.cpp contributors",
            url = "https://github.com/ggerganov/llama.cpp"
        ),
        OpenSourceNotice(
            name = "OkHttp & Okio",
            license = "Apache-2.0",
            copyrightOrAuthor = "Square, Inc.",
            url = "https://square.github.io/okhttp/"
        ),
        OpenSourceNotice(
            name = "Apache Commons Compress",
            license = "Apache-2.0",
            copyrightOrAuthor = "The Apache Software Foundation",
            url = "https://commons.apache.org/proper/commons-compress/"
        ),
        OpenSourceNotice(
            name = "Unicode CLDR Emoji Annotations",
            license = "Unicode-3.0",
            copyrightOrAuthor = "Unicode, Inc.",
            url = "https://github.com/unicode-org/cldr",
            note = "Localized emoji search keywords (fr/es/it/pt/nl/pl/tr/ru/uk/ar/el) in emoji_kw_<lang>.tsv; DE/EN keywords are part of the base emoji catalog"
        ),
        OpenSourceNotice(
            name = "LiteRT-LM (litertlm-android)",
            license = "Apache-2.0",
            copyrightOrAuthor = "Google LLC / LiteRT Contributors",
            url = "https://github.com/google-ai-edge/LiteRT-LM",
            note = "On-device multimodal Audio-LLM inference runtime (Gemma 4 E2B / E4B .litertlm); transitive Gson and Guava (Apache-2.0); NPU -> GPU -> CPU backend order, no proprietary vendor NPU binaries in the foss flavor"
        )
    )

    val downloadableModels: List<OpenSourceNotice> by lazy {
        LocalModelCatalog.allModels.map { spec ->
            OpenSourceNotice(
                name = spec.displayName,
                license = spec.licenseName,
                copyrightOrAuthor = spec.attributionNotice,
                url = spec.licenseUrl.ifBlank { spec.repoUrl },
                note = spec.commercialUseNote
            )
        }
    }

    /**
     * Pinned neural swipe encoder models kept separate from [downloadableModels] so
     * [LocalModelCatalog.allModels] parity in existing license tests stays intact until the
     * runtime runner and downloader UI are integrated in follow-up issues (#336, #337).
     */
    val neuralSwipeModels: List<OpenSourceNotice> by lazy {
        LocalModelCatalog.neuralSwipeModels.map { spec ->
            OpenSourceNotice(
                name = spec.displayName,
                license = spec.licenseName,
                copyrightOrAuthor = spec.attributionNotice,
                url = spec.licenseUrl.ifBlank { spec.repoUrl },
                note = "${spec.commercialUseNote} Format: ${spec.format}. SHA-256: ${spec.sha256} (${spec.exactSizeBytes} bytes)."
            )
        }
    }

    /**
     * Pinned MIT-licensed Moonshine v2 streaming ASR models kept separate from
     * [downloadableModels] so [LocalModelCatalog.allModels] parity in existing license tests
     * stays intact until the streaming runner and downloader UI are integrated (#342, #343).
     */
    val moonshineModels: List<OpenSourceNotice> by lazy {
        LocalModelCatalog.moonshineModels.map { spec ->
            OpenSourceNotice(
                name = spec.displayName,
                license = spec.licenseName,
                copyrightOrAuthor = spec.attributionNotice,
                url = spec.licenseUrl.ifBlank { spec.repoUrl },
                note = "${spec.commercialUseNote} Commit: ${spec.commitSha} (${spec.baseDirPath}, ${spec.files.size} files, ${spec.totalSizeBytes} bytes)."
            )
        }
    }

    /**
     * Pinned MIT-licensed neural VAD models kept separate from [downloadableModels] so
     * [LocalModelCatalog.allModels] parity in existing license tests stays intact until the
     * downloader UI and native Sherpa-ONNX VAD session wiring are enabled (#320).
     */
    val vadModels: List<OpenSourceNotice> by lazy {
        LocalModelCatalog.vadModels.map { spec ->
            OpenSourceNotice(
                name = spec.displayName,
                license = spec.licenseName,
                copyrightOrAuthor = spec.attributionNotice,
                url = spec.licenseUrl.ifBlank { spec.repoUrl },
                note = "${spec.commercialUseNote} Commit: ${spec.commitSha} (${spec.fileName}, ${spec.exactSizeBytes} bytes, SHA-256: ${spec.sha256})."
            )
        }
    }

    val dictionaryPacks: List<OpenSourceNotice> by lazy {
        listOf(
            OpenSourceNotice(
                name = "Bundled Starter Dictionaries — Deutsch & English (de.tsv.gz, en.tsv.gz)",
                license = "CC-BY-SA-4.0 / CC-BY-2.0-FR",
                copyrightOrAuthor = "Hermit Dave / OpenSubtitles2018 FrequencyWords, Tatoeba contributors, gambolputty/german-nouns (German Wiktionary contributors)",
                url = "https://github.com/hermitdave/FrequencyWords",
                note = "Top 40,000 entries each for Day-1 typing & casing. Frequencies from FrequencyWords (commit 525f9b56, CC-BY-SA-4.0); mid-sentence truecasing & English contractions from Tatoeba (2026-12-19 exports, CC-BY-2.0-FR); German noun casing fallback for words unseen in Tatoeba from gambolputty/german-nouns (commit da71a2bc, CC-BY-SA-4.0). Built reproducibly with scripts/build-dictionaries/generate_bundled_dictionaries.py."
            ),
            OpenSourceNotice(
                name = "Bundled Starter Dictionaries — Global Locales (fr, es, it, pt, nl, pl, tr, ru, uk, ar, el)",
                license = "CC-BY-SA-4.0 / CC-BY-2.0-FR",
                copyrightOrAuthor = "Hermit Dave / OpenSubtitles2018 FrequencyWords & Tatoeba contributors",
                url = "https://github.com/hermitdave/FrequencyWords",
                note = "Top 20,000 entries each (1,298,419 bytes / 1,268.0 KB combined). Frequencies from FrequencyWords (commit 525f9b56, CC-BY-SA-4.0); non-sentence-start truecasing from Tatoeba 2026-12-19 exports (CC-BY-2.0-FR). Arabic harakat/tashkeel marks stripped and variant frequencies summed for unvocalized typing. Built reproducibly with scripts/build-dictionaries/generate_bundled_dictionaries.py; per-file SHA-256 checksums are documented in docs/provenance.md."
            )
        ) + OfflineDictionaryPackManager.availablePacks.map { pack ->
            OpenSourceNotice(
                name = "FrequencyWords — ${pack.displayName}",
                license = pack.licenseName,
                copyrightOrAuthor = "Hermit Dave / OpenSubtitles FrequencyWords",
                url = pack.licenseUrl
            )
        }
    }
}
