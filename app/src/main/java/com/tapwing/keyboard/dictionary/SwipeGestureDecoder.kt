// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.data.KeyboardLocales
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

data class KeyCenter(
    val char: Char,
    val x: Float,
    val y: Float
)

data class SwipePoint(
    val x: Float,
    val y: Float,
    val timestampMs: Long = 0L
)

/**
 * Independent on-device geometric glide/swipe decoder.
 * Uses (startKey, endKey) spatial bucketing + reusable ThreadLocal Sakoe-Chiba banded DTW buffers
 * for sub-millisecond decoding across stock vocabularies, 50k packs, and user-learned words.
 */
object SwipeGestureDecoder {

    private const val RESAMPLE_COUNT = 20
    private const val DTW_BAND = 4
    private val TURKISH_LOCALE: Locale = Locale.forLanguageTag("tr")

    private fun lowercaseForLang(text: String, baseLang: String): String =
        if (baseLang == "tr") {
            BundledDictionaryLoader.normalizeKey(text, baseLang)
        } else {
            text.lowercase(Locale.ROOT)
        }

    private fun capitalizeFirstForLang(text: String, baseLang: String): String =
        text.replaceFirstChar { ch ->
            if (baseLang == "tr") ch.titlecase(TURKISH_LOCALE) else ch.titlecase(Locale.ROOT)
        }

    private val dtwScratch = object : ThreadLocal<Pair<DoubleArray, DoubleArray>>() {
        override fun initialValue(): Pair<DoubleArray, DoubleArray> =
            DoubleArray(RESAMPLE_COUNT + 4) to DoubleArray(RESAMPLE_COUNT + 4)
    }

    private val ACCENT_FALLBACKS: Array<Pair<Char, Char>> = arrayOf(
        'ä' to 'a', 'á' to 'a', 'à' to 'a', 'â' to 'a', 'ã' to 'a', 'ą' to 'a',
        'ö' to 'o', 'ó' to 'o', 'ò' to 'o', 'ô' to 'o', 'õ' to 'o',
        'ü' to 'u', 'ú' to 'u', 'ù' to 'u', 'û' to 'u',
        'é' to 'e', 'è' to 'e', 'ê' to 'e', 'ë' to 'e', 'ę' to 'e',
        'í' to 'i', 'ì' to 'i', 'î' to 'i', 'ï' to 'i', 'ı' to 'i',
        'ß' to 's', 'ś' to 's', 'ş' to 's', 'š' to 's',
        'ç' to 'c', 'ć' to 'c', 'ñ' to 'n', 'ń' to 'n', 'ğ' to 'g', 'ł' to 'l', 'ż' to 'z', 'ź' to 'z'
    )

    private fun candidateRank(candidates: List<Pair<Char, Float>>, target: Char): Int {
        val folded = LanguageVocabularies.foldCharBase(target)
        var fallbackRank = -1
        for (i in candidates.indices) {
            val c = candidates[i].first
            if (c == target) return i
            if (fallbackRank == -1 && LanguageVocabularies.foldCharBase(c) == folded) {
                fallbackRank = i
            }
        }
        return fallbackRank
    }

    fun decodeSwipe(
        points: List<SwipePoint>,
        keyCenters: List<KeyCenter>,
        locale: String,
        previousWord: String? = null,
        dictionaryStore: AdaptiveDictionaryStore? = null,
        secondaryLocales: List<String> = emptyList(),
        atSentenceStart: Boolean = false,
        offlinePack: LoadedDictionaryPack? = null,
        previousTwoWord: String? = null,
        appPackage: String? = null,
        blockOffensiveWords: Boolean = true,
        neuralBackend: SwipeDecoderBackend? = null
    ): List<String> = decodeSwipeWithOutcome(
        points = points,
        keyCenters = keyCenters,
        locale = locale,
        previousWord = previousWord,
        dictionaryStore = dictionaryStore,
        secondaryLocales = secondaryLocales,
        atSentenceStart = atSentenceStart,
        offlinePack = offlinePack,
        previousTwoWord = previousTwoWord,
        appPackage = appPackage,
        blockOffensiveWords = blockOffensiveWords,
        neuralBackend = neuralBackend
    ).candidates

    /**
     * Decodes a swipe gesture using [neuralBackend] when available and supported for [locale],
     * falling back immediately to the geometric DTW decoder whenever the neural backend is
     * missing, unavailable, unsupported, returns empty candidates, or fails.
     *
     * [kotlinx.coroutines.CancellationException] is always propagated. No swipe points or
     * context are ever logged, persisted, or transmitted.
     */
    fun decodeSwipeWithOutcome(
        points: List<SwipePoint>,
        keyCenters: List<KeyCenter>,
        locale: String,
        previousWord: String? = null,
        dictionaryStore: AdaptiveDictionaryStore? = null,
        secondaryLocales: List<String> = emptyList(),
        atSentenceStart: Boolean = false,
        offlinePack: LoadedDictionaryPack? = null,
        previousTwoWord: String? = null,
        appPackage: String? = null,
        blockOffensiveWords: Boolean = true,
        neuralBackend: SwipeDecoderBackend? = null
    ): SwipeDecodeOutcome {
        if (neuralBackend == null) {
            return SwipeDecodeOutcome(
                candidates = decodeSwipeDtw(
                    points = points,
                    keyCenters = keyCenters,
                    locale = locale,
                    previousWord = previousWord,
                    dictionaryStore = dictionaryStore,
                    secondaryLocales = secondaryLocales,
                    atSentenceStart = atSentenceStart,
                    offlinePack = offlinePack,
                    previousTwoWord = previousTwoWord,
                    appPackage = appPackage,
                    blockOffensiveWords = blockOffensiveWords
                ),
                source = SwipeDecodeSource.DTW_FALLBACK,
                fallbackReason = SwipeFallbackReason.NO_NEURAL_BACKEND,
                backendName = CompositeSwipeDecoder.DTW_BACKEND_NAME
            )
        }

        val composite = createCompositeDecoder(
            neuralBackend = neuralBackend,
            locale = locale,
            dictionaryStore = dictionaryStore,
            secondaryLocales = secondaryLocales,
            offlinePack = offlinePack,
            previousTwoWord = previousTwoWord,
            appPackage = appPackage,
            blockOffensiveWords = blockOffensiveWords,
            latencyTracker = null
        )
        return composite.decodeWithFallback(
            SwipeDecodeRequest(
                points = points,
                keyCenters = keyCenters,
                locale = locale,
                maxResults = SwipeDecodeRequest.DEFAULT_MAX_RESULTS,
                atSentenceStart = atSentenceStart,
                previousWord = previousWord,
                blockOffensiveWords = blockOffensiveWords
            )
        )
    }

    /**
     * Asynchronous entry point running neural swipe inference on [dispatcher] (defaulting to
     * [Dispatchers.Default]) with a strict [budgetMs] timeout (defaulting to 15 ms) and optional
     * rolling p95 [latencyTracker], falling back immediately to geometric DTW on timeout,
     * budget overrun, unavailability, unsupported locale, empty result, or non-cancellation error.
     */
    suspend fun decodeSwipeAsync(
        points: List<SwipePoint>,
        keyCenters: List<KeyCenter>,
        locale: String,
        previousWord: String? = null,
        dictionaryStore: AdaptiveDictionaryStore? = null,
        secondaryLocales: List<String> = emptyList(),
        atSentenceStart: Boolean = false,
        offlinePack: LoadedDictionaryPack? = null,
        previousTwoWord: String? = null,
        appPackage: String? = null,
        blockOffensiveWords: Boolean = true,
        neuralBackend: SwipeDecoderBackend? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        budgetMs: Long = SwipeLatencyTracker.DEFAULT_BUDGET_MS,
        latencyTracker: SwipeLatencyTracker? = null
    ): List<String> = decodeSwipeWithOutcomeAsync(
        points = points,
        keyCenters = keyCenters,
        locale = locale,
        previousWord = previousWord,
        dictionaryStore = dictionaryStore,
        secondaryLocales = secondaryLocales,
        atSentenceStart = atSentenceStart,
        offlinePack = offlinePack,
        previousTwoWord = previousTwoWord,
        appPackage = appPackage,
        blockOffensiveWords = blockOffensiveWords,
        neuralBackend = neuralBackend,
        dispatcher = dispatcher,
        budgetMs = budgetMs,
        latencyTracker = latencyTracker
    ).candidates

    /**
     * Asynchronous variant of [decodeSwipeWithOutcome] running inference on [dispatcher] with a
     * strict [budgetMs] timeout and instant DTW fallback. [kotlinx.coroutines.CancellationException]
     * is always propagated. No swipe points or context are ever logged, persisted, or transmitted.
     */
    suspend fun decodeSwipeWithOutcomeAsync(
        points: List<SwipePoint>,
        keyCenters: List<KeyCenter>,
        locale: String,
        previousWord: String? = null,
        dictionaryStore: AdaptiveDictionaryStore? = null,
        secondaryLocales: List<String> = emptyList(),
        atSentenceStart: Boolean = false,
        offlinePack: LoadedDictionaryPack? = null,
        previousTwoWord: String? = null,
        appPackage: String? = null,
        blockOffensiveWords: Boolean = true,
        neuralBackend: SwipeDecoderBackend? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        budgetMs: Long = SwipeLatencyTracker.DEFAULT_BUDGET_MS,
        latencyTracker: SwipeLatencyTracker? = null
    ): SwipeDecodeOutcome {
        if (neuralBackend == null) {
            return withContext(dispatcher) {
                val startNanos = System.nanoTime()
                val candidates = decodeSwipeDtw(
                    points = points,
                    keyCenters = keyCenters,
                    locale = locale,
                    previousWord = previousWord,
                    dictionaryStore = dictionaryStore,
                    secondaryLocales = secondaryLocales,
                    atSentenceStart = atSentenceStart,
                    offlinePack = offlinePack,
                    previousTwoWord = previousTwoWord,
                    appPackage = appPackage,
                    blockOffensiveWords = blockOffensiveWords
                )
                val elapsedMs = (System.nanoTime() - startNanos).coerceAtLeast(0L) /
                    SwipeLatencyTracker.NANOS_PER_MILLI
                SwipeDecodeOutcome(
                    candidates = candidates,
                    source = SwipeDecodeSource.DTW_FALLBACK,
                    fallbackReason = SwipeFallbackReason.NO_NEURAL_BACKEND,
                    backendName = CompositeSwipeDecoder.DTW_BACKEND_NAME,
                    latencyMs = elapsedMs
                )
            }
        }

        val composite = createCompositeDecoder(
            neuralBackend = neuralBackend,
            locale = locale,
            dictionaryStore = dictionaryStore,
            secondaryLocales = secondaryLocales,
            offlinePack = offlinePack,
            previousTwoWord = previousTwoWord,
            appPackage = appPackage,
            blockOffensiveWords = blockOffensiveWords,
            latencyTracker = latencyTracker
        )
        return composite.decodeWithFallbackAsync(
            request = SwipeDecodeRequest(
                points = points,
                keyCenters = keyCenters,
                locale = locale,
                maxResults = SwipeDecodeRequest.DEFAULT_MAX_RESULTS,
                atSentenceStart = atSentenceStart,
                previousWord = previousWord,
                blockOffensiveWords = blockOffensiveWords
            ),
            dispatcher = dispatcher,
            budgetMs = budgetMs
        )
    }

    private fun createCompositeDecoder(
        neuralBackend: SwipeDecoderBackend,
        locale: String,
        dictionaryStore: AdaptiveDictionaryStore?,
        secondaryLocales: List<String>,
        offlinePack: LoadedDictionaryPack?,
        previousTwoWord: String?,
        appPackage: String?,
        blockOffensiveWords: Boolean,
        latencyTracker: SwipeLatencyTracker?
    ): CompositeSwipeDecoder {
        val baseLang = KeyboardLocales.baseLang(locale)
        val filteredBackend = if (dictionaryStore == null && !blockOffensiveWords) {
            neuralBackend
        } else {
            fun filterCandidates(raw: List<String>): List<String> = raw.filter { word ->
                val lower = lowercaseForLang(word.trim(), baseLang)
                lower.isNotEmpty() &&
                    dictionaryStore?.isBlockedWord(lower) != true &&
                    (!blockOffensiveWords || !LanguageVocabularies.isOffensiveWord(lower))
            }
            object : SwipeDecoderBackend {
                override val backendName: String
                    get() = neuralBackend.backendName
                override val supportedLocales: Set<String>
                    get() = neuralBackend.supportedLocales
                override val isAvailable: Boolean
                    get() = neuralBackend.isAvailable

                override fun supportsLocale(locale: String): Boolean =
                    neuralBackend.supportsLocale(locale)

                override fun decode(request: SwipeDecodeRequest): List<String> =
                    filterCandidates(neuralBackend.decode(request))

                override suspend fun decodeAsync(request: SwipeDecodeRequest): List<String> =
                    filterCandidates(neuralBackend.decodeAsync(request))
            }
        }

        return CompositeSwipeDecoder(
            neuralBackend = filteredBackend,
            dtwFallback = { request ->
                decodeSwipeDtw(
                    points = request.points,
                    keyCenters = request.keyCenters,
                    locale = request.locale,
                    previousWord = request.previousWord,
                    dictionaryStore = dictionaryStore,
                    secondaryLocales = secondaryLocales,
                    atSentenceStart = request.atSentenceStart,
                    offlinePack = offlinePack,
                    previousTwoWord = previousTwoWord,
                    appPackage = appPackage,
                    blockOffensiveWords = request.blockOffensiveWords
                )
            },
            latencyTracker = latencyTracker
        )
    }

    internal fun decodeSwipeDtw(
        points: List<SwipePoint>,
        keyCenters: List<KeyCenter>,
        locale: String,
        previousWord: String? = null,
        dictionaryStore: AdaptiveDictionaryStore? = null,
        secondaryLocales: List<String> = emptyList(),
        atSentenceStart: Boolean = false,
        offlinePack: LoadedDictionaryPack? = null,
        previousTwoWord: String? = null,
        appPackage: String? = null,
        blockOffensiveWords: Boolean = true
    ): List<String> {
        if (points.size < 2 || keyCenters.isEmpty()) return emptyList()

        val startPt = points.first()
        val endPt = points.last()
        val startCandidates = nearestKeys(startPt, keyCenters, count = 3)
        val endCandidates = nearestKeys(endPt, keyCenters, count = 3)
        if (startCandidates.isEmpty() || endCandidates.isEmpty()) return emptyList()

        val centerByChar = buildEffectiveKeyMap(keyCenters)
        val foldedCenterByChar = buildFoldedKeyMap(keyCenters)
        val resampled = resamplePath(points, targetCount = RESAMPLE_COUNT)
        val pathLength = computePathLength(resampled).coerceAtLeast(1f)

        val avgKeyGap = estimateKeyWidth(keyCenters).coerceAtLeast(40f)
        val dwelledKeys = detectDwelledKeys(points, keyCenters, avgKeyGap)
        val baseLang = KeyboardLocales.baseLang(locale)
        val primaryIndex = LanguageVocabularies.indexFor(locale)
        val primaryRankMap = primaryIndex.frequencyRank
        val secondaryIndices = secondaryLocales
            .filter { KeyboardLocales.baseLang(it) != baseLang }
            .distinctBy { KeyboardLocales.baseLang(it) }
            .map { it to LanguageVocabularies.indexFor(it) }
        val activeSecondaryLangs = detectActiveSecondaryLangs(
            previousWord = previousWord,
            previousTwoWord = previousTwoWord,
            baseLang = baseLang,
            primaryIndex = primaryIndex,
            offlinePack = offlinePack,
            secondaryIndices = secondaryIndices
        )

        // Compute the 3x3 = 9 spatial bucket keys matching (startCandidates x endCandidates)
        val bucketKeys = IntArray(startCandidates.size * endCandidates.size)
        var bkIdx = 0
        for (s in startCandidates) {
            val sBase = LanguageVocabularies.foldCharBase(s.first).code shl 16
            for (e in endCandidates) {
                bucketKeys[bkIdx++] = sBase or LanguageVocabularies.foldCharBase(e.first).code
            }
        }

        // Gather ONLY spatially matching candidates (50x fewer candidates than scanning full 10k pool!)
        val seenLower = HashSet<String>(256)
        val candidatesPool = ArrayList<String>(192)
        fun addIfMatches(word: String) {
            if (word.length < 2) return
            val lower = lowercaseForLang(word, baseLang)
            if (dictionaryStore?.isBlockedWord(lower) == true) return
            if (blockOffensiveWords && LanguageVocabularies.isOffensiveWord(lower)) return
            if (seenLower.add(lower)) candidatesPool += word
        }

        dictionaryStore?.swipeCandidatesForBuckets(bucketKeys)
            ?.filter { dictionaryStore.isKnownWord(it) }
            ?.forEach(::addIfMatches)
        for (key in bucketKeys) {
            primaryIndex.swipeBuckets[key]?.forEach(::addIfMatches)
            offlinePack?.swipeBuckets?.get(key)?.forEach(::addIfMatches)
            for ((_, secIndex) in secondaryIndices) {
                secIndex.swipeBuckets[key]?.forEach(::addIfMatches)
            }
        }
        // Fallback when offlinePack was constructed without precomputed swipeBuckets (e.g. unit test mocks)
        if (offlinePack != null && offlinePack.swipeBuckets.isEmpty() && offlinePack.topSwipePool.isNotEmpty()) {
            for (word in offlinePack.topSwipePool) {
                if (word.length >= 2) {
                    val lowerWord = lowercaseForLang(word, baseLang)
                    val f = baseSwipeChar(lowerWord[0], centerByChar)
                    val l = baseSwipeChar(lowerWord[lowerWord.length - 1], centerByChar)
                    if (candidateRank(startCandidates, f) >= 0 && candidateRank(endCandidates, l) >= 0) {
                        addIfMatches(word)
                    }
                }
            }
        }

        val contextNextRank = HashMap<String, Int>(16)
        fun recordContextNext(word: String, rank: Int) {
            val key = lowercaseForLang(word, baseLang)
            val prev = contextNextRank[key]
            if (prev == null || rank < prev) {
                contextNextRank[key] = rank
            }
        }
        if (!previousWord.isNullOrBlank()) {
            dictionaryStore?.predictNextWords(
                previousWord = previousWord,
                limit = 10,
                previousTwoWord = previousTwoWord,
                appPackage = appPackage,
                locale = locale
            )?.forEachIndexed { idx, w -> recordContextNext(w, idx) }
            LanguageVocabularies.commonNextWords(locale, previousWord, previousTwoWord.orEmpty())
                .forEachIndexed { idx, w -> recordContextNext(w, idx) }
            for ((secLoc, _) in secondaryIndices) {
                val rankOffset = if (KeyboardLocales.baseLang(secLoc) in activeSecondaryLangs) 0 else 2
                LanguageVocabularies.commonNextWords(secLoc, previousWord, previousTwoWord.orEmpty())
                    .forEachIndexed { idx, w -> recordContextNext(w, idx + rankOffset) }
            }
        }

        val scored = ArrayList<Pair<String, Double>>(32)
        for (word in candidatesPool) {
            val clean = word.trim()
            if (clean.length < 2) continue
            val lower = lowercaseForLang(clean, baseLang)

            val firstChar = baseSwipeChar(lower[0], centerByChar)
            val startRank = candidateRank(startCandidates, firstChar)
            if (startRank == -1) continue

            val lastChar = baseSwipeChar(lower[lower.length - 1], centerByChar)
            val endRank = candidateRank(endCandidates, lastChar)
            if (endRank == -1) continue

            val idealNative = buildIdealWordPath(lower, centerByChar, resampled.size)
            val idealFolded = if (LanguageVocabularies.hasSpecialDiacritic(lower)) {
                buildIdealWordPath(lower, foldedCenterByChar, resampled.size)
            } else null
            if (idealNative == null && idealFolded == null) continue

            val nativeDtw = if (idealNative != null) bandedDtwDistance(resampled, idealNative) / avgKeyGap else Double.MAX_VALUE
            val foldedDtw = if (idealFolded != null) bandedDtwDistance(resampled, idealFolded) / avgKeyGap else Double.MAX_VALUE
            val (dtwDist, idealPoints) = when {
                idealFolded != null && foldedDtw < nativeDtw -> foldedDtw to idealFolded
                idealNative != null -> nativeDtw to idealNative
                else -> continue
            }
            if (dtwDist > 1.75) continue

            val idealLen = computePathLength(idealPoints)
            val lenRatioPenalty = abs(pathLength - idealLen) / maxOf(pathLength, idealLen, 1f)

            val startEndPenalty = startCandidates[startRank].second / avgKeyGap +
                endCandidates[endRank].second / avgKeyGap

            val turnBonus = turningPointBonus(resampled, idealPoints, avgKeyGap)

            val personalScore = (dictionaryStore?.wordScore(clean) ?: 0).coerceAtMost(200)
            val contextBonus = when (val ctxRank = contextNextRank[lower]) {
                0 -> 0.62
                1 -> 0.52
                null -> 0.0
                else -> 0.42
            }
            val personalBonus = (personalScore / 200.0) * 0.35
            val freqBonus = frequencyPriorBonus(
                clean = clean,
                lower = lower,
                baseLang = baseLang,
                primaryRankMap = primaryRankMap,
                offlinePack = offlinePack,
                secondaryIndices = secondaryIndices,
                activeSecondaryLangs = activeSecondaryLangs
            )
            val doubleLetterBonus = doubleLetterDwellBonus(lower, dwelledKeys)

            val totalCost = dtwDist * 1.0 + startEndPenalty * 0.55 + lenRatioPenalty * 0.30 -
                contextBonus - personalBonus - freqBonus - doubleLetterBonus - turnBonus
            val casedWord = resolveSwipeWordCase(
                clean = clean,
                lower = lower,
                locale = locale,
                baseLang = baseLang,
                atSentenceStart = atSentenceStart,
                previousWord = previousWord,
                primaryIndex = primaryIndex,
                secondaryIndices = secondaryIndices,
                dictionaryStore = dictionaryStore,
                offlinePack = offlinePack
            )
            val finalWord = LanguageVocabularies.applySwissGermanOrthography(casedWord, locale)
            scored += finalWord to totalCost
        }

        return scored
            .sortedBy { it.second }
            .map { it.first }
            .distinct()
            .take(3)
    }

    private fun resolveSwipeWordCase(
        clean: String,
        lower: String,
        locale: String,
        baseLang: String,
        atSentenceStart: Boolean,
        previousWord: String?,
        primaryIndex: LanguageVocabularies.VocabIndex,
        secondaryIndices: List<Pair<String, LanguageVocabularies.VocabIndex>>,
        dictionaryStore: AdaptiveDictionaryStore?,
        offlinePack: LoadedDictionaryPack? = null
    ): String {
        val packCanonical = offlinePack
            ?.takeIf { it.lowerToCanonical.isNotEmpty() }
            ?.let { pack -> pack.lowerToCanonical[packKeyFor(clean, lower, baseLang, pack)] }
        val stockCanonical = primaryIndex.lowerToCanonical[lower]
        val userCanonical = dictionaryStore?.canonicalMidSentenceCasingFor(clean, locale)

        if (atSentenceStart) {
            val base = userCanonical ?: packCanonical ?: stockCanonical ?: clean
            return capitalizeFirstForLang(base, baseLang)
        }
        val prevLower = previousWord?.trim()?.let { lowercaseForLang(it, baseLang) }.orEmpty()
        if (baseLang == "de" &&
            prevLower in LanguageVocabularies.germanGreetingPrecursors &&
            lower in LanguageVocabularies.germanGreetingTimeNouns
        ) {
            return capitalizeFirstForLang(clean, baseLang)
        }
        if (LanguageVocabularies.isNeverAutoCapitalizeMidSentence(clean, locale)) {
            return lowercaseForLang(clean, baseLang)
        }
        if (userCanonical != null) {
            return userCanonical
        }
        val knownInSecondaryLower = secondaryIndices.any { (_, secIdx) ->
            val secCanon = secIdx.lowerToCanonical[lower]
            secCanon != null && secCanon.firstOrNull()?.isLowerCase() == true
        }
        if (packCanonical != null) {
            return if (baseLang == "de" && knownInSecondaryLower && packCanonical.firstOrNull()?.isUpperCase() == true) {
                lower
            } else {
                packCanonical
            }
        }
        if (baseLang == "de") {
            if (stockCanonical != null && stockCanonical.firstOrNull()?.isUpperCase() == true) {
                return stockCanonical
            }
            val knownInSecondary = secondaryIndices.any { (_, secIdx) ->
                secIdx.lowerToCanonical.containsKey(lower)
            }
            if (!knownInSecondary && (
                lower in LanguageVocabularies.germanCapitalNouns ||
                    LanguageVocabularies.isLikelyGermanNounBySuffix(lower)
                )
            ) {
                return capitalizeFirstForLang(clean, baseLang)
            }
        } else if (stockCanonical != null && stockCanonical != lower) {
            return stockCanonical
        }
        return clean
    }

    private fun packKeyFor(clean: String, lower: String, baseLang: String, pack: LoadedDictionaryPack): String =
        if (pack.langCode == baseLang) lower else BundledDictionaryLoader.normalizeKey(clean, pack.langCode)

    private fun detectActiveSecondaryLangs(
        previousWord: String?,
        previousTwoWord: String?,
        baseLang: String,
        primaryIndex: LanguageVocabularies.VocabIndex,
        offlinePack: LoadedDictionaryPack?,
        secondaryIndices: List<Pair<String, LanguageVocabularies.VocabIndex>>
    ): Set<String> {
        if (secondaryIndices.isEmpty()) return emptySet()
        val prevTrimmed = previousWord?.trim().orEmpty()
        val prev2Trimmed = previousTwoWord?.trim().orEmpty()
        if (prevTrimmed.isEmpty() && prev2Trimmed.isEmpty()) return emptySet()
        val prevLower = prevTrimmed.takeIf { it.isNotEmpty() }?.let { lowercaseForLang(it, baseLang) }
        val prev2Lower = prev2Trimmed.takeIf { it.isNotEmpty() }?.let { lowercaseForLang(it, baseLang) }

        fun inPrimary(raw: String, lower: String): Boolean {
            if (primaryIndex.lowerToCanonical.containsKey(lower)) return true
            val pack = offlinePack ?: return false
            return pack.wordFreq.containsKey(packKeyFor(raw, lower, baseLang, pack))
        }

        val prevInPrimary = prevLower != null && inPrimary(prevTrimmed, prevLower)
        val prev2InPrimary = prev2Lower != null && inPrimary(prev2Trimmed, prev2Lower)
        val active = HashSet<String>(secondaryIndices.size)
        for ((secLoc, secIndex) in secondaryIndices) {
            val prevInSecOnly = prevLower != null && !prevInPrimary && secIndex.lowerToCanonical.containsKey(prevLower)
            val prev2InSecOnly = prev2Lower != null && !prev2InPrimary && secIndex.lowerToCanonical.containsKey(prev2Lower)
            val hasSecPhrase = prevLower != null && prev2Lower != null &&
                LanguageVocabularies.hasPhraseNextWords(secLoc, prevLower, prev2Lower) &&
                !LanguageVocabularies.hasPhraseNextWords(baseLang, prevLower, prev2Lower)
            if (prevInSecOnly || hasSecPhrase || (prev2InSecOnly && (prevLower == null || !prevInPrimary))) {
                active += KeyboardLocales.baseLang(secLoc)
            }
        }
        return active
    }

    private fun frequencyPriorBonus(
        clean: String,
        lower: String,
        baseLang: String,
        primaryRankMap: Map<String, Int>,
        offlinePack: LoadedDictionaryPack?,
        secondaryIndices: List<Pair<String, LanguageVocabularies.VocabIndex>>,
        activeSecondaryLangs: Set<String>
    ): Double {
        var best = 0.0
        val primaryRank = primaryRankMap[lower]
        if (primaryRank != null) {
            best = (0.22 * (1.0 - (primaryRank.toDouble() / (primaryRankMap.size + 1)))).coerceIn(0.04, 0.22)
        } else if (offlinePack != null) {
            val freq = offlinePack.wordFreq[packKeyFor(clean, lower, baseLang, offlinePack)]
            if (freq != null) {
                best = (kotlin.math.ln1p(freq.toDouble()) / 20.0).coerceIn(0.0, 0.14)
            }
        }
        val primaryInStock = primaryRank != null
        for ((secLoc, secIndex) in secondaryIndices) {
            val secRank = secIndex.frequencyRank[lower] ?: continue
            val isActive = KeyboardLocales.baseLang(secLoc) in activeSecondaryLangs
            val maxBonus = when {
                isActive && !primaryInStock -> 0.22
                isActive -> 0.20
                else -> 0.17
            }
            val secBonus = (maxBonus * (1.0 - (secRank.toDouble() / (secIndex.frequencyRank.size + 1))))
                .coerceIn(0.03, maxBonus)
            if (secBonus > best) best = secBonus
        }
        return best
    }

    private fun detectDwelledKeys(
        points: List<SwipePoint>,
        centers: List<KeyCenter>,
        avgKeyGap: Float
    ): Set<Char> {
        if (points.size < 3 || centers.isEmpty()) return emptySet()
        val hasTimestamps = points.last().timestampMs > points.first().timestampMs
        if (!hasTimestamps) return emptySet()
        val radius = avgKeyGap * 0.45f
        val dwelled = HashSet<Char>(4)
        var anchorIdx = 0
        for (i in 1 until points.size) {
            val dist = hypot(points[i].x - points[anchorIdx].x, points[i].y - points[anchorIdx].y)
            if (dist <= radius) {
                val dt = points[i].timestampMs - points[anchorIdx].timestampMs
                if (dt >= 65L) {
                    val nearest = nearestKeys(points[anchorIdx], centers, count = 1).firstOrNull()?.first
                    if (nearest != null) {
                        dwelled += nearest
                        dwelled += LanguageVocabularies.foldCharBase(nearest)
                    }
                }
            } else {
                anchorIdx = i
            }
        }
        return dwelled
    }

    /**
     * Significant directional turning points (corners) of a path: interior
     * points where the direction changes sharply (cos(theta) < 0.2, i.e.
     * more than ~78 degrees) with both adjacent segments long enough to be
     * real travel, not resampling jitter.
     */
    internal fun turningPoints(path: List<SwipePoint>, minSegmentPx: Float): List<SwipePoint> {
        if (path.size < 3) return emptyList()
        val result = ArrayList<SwipePoint>(4)
        for (i in 1 until path.lastIndex) {
            val ax = path[i].x - path[i - 1].x
            val ay = path[i].y - path[i - 1].y
            val bx = path[i + 1].x - path[i].x
            val by = path[i + 1].y - path[i].y
            val lenA = hypot(ax, ay)
            val lenB = hypot(bx, by)
            if (lenA < minSegmentPx || lenB < minSegmentPx) continue
            val cosTheta = (ax * bx + ay * by) / (lenA * lenB)
            if (cosTheta < 0.2f) result += path[i]
        }
        return result
    }

    /**
     * Rewards candidates whose ideal path has turning points at the same
     * places the user turned. This separates straight-line neighbours
     * (mit/mir, und/uns) whose DTW distance is nearly tied but whose corner
     * structure differs. Bonus-only: paths without turns score 0, so
     * existing ranking is preserved for straight swipes.
     */
    private fun turningPointBonus(
        userPath: List<SwipePoint>,
        idealPath: List<SwipePoint>,
        avgKeyGap: Float
    ): Double {
        val userTurns = turningPoints(userPath, avgKeyGap * 0.35f)
        if (userTurns.isEmpty()) return 0.0
        val idealTurns = turningPoints(idealPath, avgKeyGap * 0.35f)
        if (idealTurns.isEmpty()) return 0.0
        val matched = userTurns.count { turn ->
            idealTurns.any { hypot(it.x - turn.x, it.y - turn.y) <= avgKeyGap * 1.5f }
        }
        if (matched == 0) return 0.0
        return (0.12 * matched.toDouble() / userTurns.size).coerceAtMost(0.12)
    }

    private fun doubleLetterDwellBonus(lower: String, dwelledKeys: Set<Char>): Double {
        if (dwelledKeys.isEmpty() || lower.length < 3) return 0.0
        for (i in 1 until lower.length) {
            if (lower[i] == lower[i - 1]) {
                val ch = lower[i]
                if (ch in dwelledKeys || LanguageVocabularies.foldCharBase(ch) in dwelledKeys) {
                    return 0.14
                }
            }
        }
        return 0.0
    }

    private fun buildEffectiveKeyMap(centers: List<KeyCenter>): Map<Char, KeyCenter> {
        val map = HashMap<Char, KeyCenter>(centers.size + 16)
        for (kc in centers) {
            map[kc.char.lowercaseChar()] = kc
        }
        for ((accented, base) in ACCENT_FALLBACKS) {
            if (!map.containsKey(accented)) {
                map[base]?.let { map[accented] = it }
            }
        }
        return map
    }

    private fun buildFoldedKeyMap(centers: List<KeyCenter>): Map<Char, KeyCenter> {
        val map = HashMap<Char, KeyCenter>(centers.size + 16)
        for (kc in centers) {
            map[kc.char.lowercaseChar()] = kc
        }
        for ((accented, base) in ACCENT_FALLBACKS) {
            map[base]?.let { map[accented] = it }
        }
        return map
    }

    private fun baseSwipeChar(ch: Char, centerByChar: Map<Char, KeyCenter>): Char {
        return centerByChar[ch]?.char?.lowercaseChar() ?: ch
    }

    private fun nearestKeys(pt: SwipePoint, centers: List<KeyCenter>, count: Int): List<Pair<Char, Float>> {
        return centers
            .map { it.char.lowercaseChar() to hypot(pt.x - it.x, pt.y - it.y) }
            .sortedBy { it.second }
            .take(count)
    }

    /**
     * Deterministic key-width estimator: computes the median nearest-same-row neighbor distance
     * across ALL rendered keys, completely independent of HashMap iteration order.
     */
    internal fun estimateKeyWidth(centers: List<KeyCenter>): Float {
        if (centers.size < 2) return 80f
        val rowNeighborGaps = ArrayList<Float>(centers.size)
        val fallbackGaps = ArrayList<Float>(centers.size)
        for (i in centers.indices) {
            val a = centers[i]
            var minRowGap = Float.MAX_VALUE
            var minAnyGap = Float.MAX_VALUE
            for (j in centers.indices) {
                if (i == j) continue
                val b = centers[j]
                val d = hypot(a.x - b.x, a.y - b.y)
                if (d <= 10f) continue
                if (d < minAnyGap) minAnyGap = d
                if (abs(a.y - b.y) <= 24f && d < minRowGap) {
                    minRowGap = d
                }
            }
            if (minRowGap < Float.MAX_VALUE) rowNeighborGaps += minRowGap
            if (minAnyGap < Float.MAX_VALUE) fallbackGaps += minAnyGap
        }
        val gaps = if (rowNeighborGaps.isNotEmpty()) rowNeighborGaps else fallbackGaps
        if (gaps.isEmpty()) return 80f
        gaps.sort()
        return gaps[gaps.size / 2]
    }

    private fun buildIdealWordPath(
        word: String,
        centers: Map<Char, KeyCenter>,
        samples: Int
    ): List<SwipePoint>? {
        val raw = ArrayList<SwipePoint>(word.length)
        var prevChar: Char? = null
        for (ch in word) {
            if (ch == prevChar) continue
            prevChar = ch
            val kc = centers[ch] ?: return null
            raw += SwipePoint(kc.x, kc.y)
        }
        return resamplePath(raw, samples)
    }

    private fun resamplePath(points: List<SwipePoint>, targetCount: Int): List<SwipePoint> {
        if (points.size <= 1) return List(targetCount) { points.firstOrNull() ?: SwipePoint(0f, 0f) }
        val totalLen = computePathLength(points)
        if (totalLen < 1f) return List(targetCount) { points.first() }

        val out = ArrayList<SwipePoint>(targetCount)
        val step = totalLen / (targetCount - 1)
        var accumulated = 0f
        var idx = 1
        var prev = points[0]
        out += prev

        while (out.size < targetCount - 1 && idx < points.size) {
            val curr = points[idx]
            val seg = hypot(curr.x - prev.x, curr.y - prev.y)
            if (accumulated + seg >= step) {
                val t = ((step - accumulated) / seg).coerceIn(0f, 1f)
                val nx = prev.x + t * (curr.x - prev.x)
                val ny = prev.y + t * (curr.y - prev.y)
                val np = SwipePoint(nx, ny)
                out += np
                prev = np
                accumulated = 0f
            } else {
                accumulated += seg
                prev = curr
                idx++
            }
        }
        while (out.size < targetCount) {
            out += points.last()
        }
        return out
    }

    private fun computePathLength(points: List<SwipePoint>): Float {
        var total = 0f
        for (i in 1 until points.size) {
            total += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        }
        return total
    }

    /**
     * Fast Sakoe-Chiba banded Dynamic Time Warping distance normalized by path length,
     * using reusable ThreadLocal scratch buffers for zero per-candidate heap allocations.
     */
    internal fun bandedDtwDistance(a: List<SwipePoint>, b: List<SwipePoint>, band: Int = DTW_BAND): Double {
        val n = a.size
        val m = b.size
        if (n == 0 || m == 0) return Double.MAX_VALUE
        val inf = 1e12
        val pair = dtwScratch.get()
        var prev: DoubleArray
        var curr: DoubleArray
        if (pair != null && m + 1 <= pair.first.size) {
            prev = pair.first
            curr = pair.second
            prev.fill(inf, 0, m + 1)
        } else {
            prev = DoubleArray(m + 1) { inf }
            curr = DoubleArray(m + 1) { inf }
        }
        prev[0] = 0.0
        for (i in 1..n) {
            val jStart = maxOf(1, i - band)
            val jEnd = minOf(m, i + band)
            // Only reset indices that could be read as boundary cells
            curr[0] = inf
            if (jStart > 1) curr[jStart - 1] = inf
            if (jEnd < m) curr[jEnd + 1] = inf
            val ax = a[i - 1].x
            val ay = a[i - 1].y
            for (j in jStart..jEnd) {
                val dx = (ax - b[j - 1].x).toDouble()
                val dy = (ay - b[j - 1].y).toDouble()
                val cost = hypot(dx, dy)
                val bestPrev = minOf(prev[j], curr[j - 1], prev[j - 1])
                curr[j] = cost + bestPrev
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[m] / maxOf(n, m)
    }
}
