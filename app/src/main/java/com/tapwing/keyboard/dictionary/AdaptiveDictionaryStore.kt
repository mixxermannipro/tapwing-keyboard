// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import android.content.Context
import androidx.core.content.ContextCompat
import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.PersonalProfile
import com.tapwing.keyboard.data.SmartFieldType
import com.tapwing.keyboard.ime.SmartFieldDetector
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

data class DictionaryStats(
    val customWordCount: Int,
    val shortcutCount: Int,
    val snippetCount: Int = 0,
    val learnedWordCount: Int,
    val learnedBigramCount: Int,
    val learnedTrigramCount: Int = 0,
    val perAppProfileCount: Int = 0,
    val rejectedCount: Int,
    val voiceCorrectionCount: Int = 0
)

data class ImportSummary(
    val addedWords: Int,
    val addedShortcuts: Int,
    val sourceFormat: String = "text"
)

/**
 * Persistent custom dictionary & adaptive typing-learning store.
 * Learns unigrams, bigrams, trigrams, recency order, emoji habits, personal smart-fill entities,
 * per-app preferences, and rejected autocorrections while strictly separating sentence-start
 * capitalization from mid-sentence casing so words like "und" are never erroneously capitalized mid-sentence.
 */
class AdaptiveDictionaryStore(
    private val storageFile: File?,
    private val synchronousPersistence: Boolean = true,
    private val codec: com.tapwing.keyboard.data.TextEncryptionCodec = com.tapwing.keyboard.data.PlaintextPassThroughCodec
) {

    private val rwLock = ReentrantReadWriteLock()
    private val isLoaded = AtomicBoolean(false)

    private val customWords = linkedMapOf<String, Int>()
    private val customWordsLower = linkedMapOf<String, String>()
    private val shortcuts = linkedMapOf<String, String>()
    private val entryLocales = linkedMapOf<String, String>()

    private val learnedUnigrams = linkedMapOf<String, Int>()
    private val learnedUnigramsLower = linkedMapOf<String, String>()
    // O(1) 1-char & 2-char prefix bucket indices + 1-delete SymSpell index + swipe (first,last) bucket index
    private val prefix1Index = HashMap<Char, LinkedHashSet<String>>(32)
    private val prefix2Index = HashMap<String, LinkedHashSet<String>>(256)
    private val symSpell1Deletes = HashMap<String, LinkedHashSet<String>>(512)
    private val swipeBuckets = HashMap<Int, LinkedHashSet<String>>(512)
    // Tracks mid-sentence exact casing counts: lowercase -> (exactForm -> count)
    private val midSentenceCaseCounts = linkedMapOf<String, LinkedHashMap<String, Int>>()
    // Monotonic order index for recency weighting
    private val wordRecency = linkedMapOf<String, Long>()
    private var recencyClock: Long = 0L

    private val learnedBigrams = linkedMapOf<String, LinkedHashMap<String, Int>>()
    private val learnedTrigrams = linkedMapOf<String, LinkedHashMap<String, Int>>()
    private val sentenceStartWords = linkedMapOf<String, Int>()
    private val perAppSentenceStarts = linkedMapOf<String, LinkedHashMap<String, Int>>()
    // Tracks per-word language observations: lowerWord -> (baseLang -> count) for clean bilingual DE/EN separation
    private val learnedWordLocales = linkedMapOf<String, LinkedHashMap<String, Int>>()
    private val learnedEmojis = linkedMapOf<String, LinkedHashMap<String, Int>>()
    private val perAppUnigrams = linkedMapOf<String, LinkedHashMap<String, Int>>()
    private val perAppBigrams = linkedMapOf<String, LinkedHashMap<String, LinkedHashMap<String, Int>>>()
    private val perAppTones = linkedMapOf<String, String>()
    private val learnedCorrections = linkedMapOf<String, String>()
    // Tracks frequency of personal typo corrections: mistypedLower -> (chosenWord -> count)
    private val learnedCorrectionVotes = linkedMapOf<String, LinkedHashMap<String, Int>>()
    private val voiceCorrections = linkedMapOf<String, String>()
    private val recentEmojis = mutableListOf<String>()
    private val snippets = mutableListOf<TextSnippet>()
    private val rejectedCorrections = linkedSetOf<String>()
    private val rejectedCorrectionPairs = linkedSetOf<String>()
    private val blockedWords = linkedSetOf<String>()
    // Dynamic auto-learned personal smart-fill entries: SmartFieldType.name -> (value -> usageScore)
    private val learnedProfileFields = linkedMapOf<String, LinkedHashMap<String, Int>>()
    // Per-app preferred profile choice: appPackage -> (SmartFieldType.name -> preferredValue)
    private val perAppProfileChoices = linkedMapOf<String, LinkedHashMap<String, String>>()

    @Volatile
    private var lastLoadedModMs: Long = -1L
    @Volatile
    private var dirty: Boolean = false
    private var pendingFlush: java.util.concurrent.ScheduledFuture<*>? = null

    init {
        seedDefaultShortcutsIfEmpty()
        seedDefaultSnippetsIfEmpty()
        if (synchronousPersistence || storageFile == null) {
            loadFromDisk(mergeWithExisting = false)
            isLoaded.set(true)
        } else {
            ioExecutor.execute {
                loadFromDisk(mergeWithExisting = true)
                isLoaded.set(true)
            }
        }
    }

    private fun swipeBucketKeyFor(lower: String): Int {
        val first = LanguageVocabularies.foldCharBase(lower[0]).code
        val last = LanguageVocabularies.foldCharBase(lower[lower.length - 1]).code
        return (first shl 16) or last
    }

    private fun indexWord(word: String) {
        if (word.isEmpty()) return
        val lower = word.lowercase()
        prefix1Index.getOrPut(lower[0]) { linkedSetOf() }.add(word)
        if (lower.length >= 2) {
            val key = lower.substring(0, 2)
            prefix2Index.getOrPut(key) { linkedSetOf() }.add(word)
            swipeBuckets.getOrPut(swipeBucketKeyFor(lower)) { linkedSetOf() }.add(word)
        }
        if (lower.length in 3..24) {
            val sb = StringBuilder(lower.length - 1)
            for (i in lower.indices) {
                sb.setLength(0)
                sb.append(lower, 0, i)
                sb.append(lower, i + 1, lower.length)
                val del = sb.toString()
                val bucket = symSpell1Deletes.getOrPut(del) { linkedSetOf() }
                if (bucket.size < 8) bucket.add(word)
            }
        }
    }

    private fun unindexWord(word: String) {
        if (word.isEmpty()) return
        val lower = word.lowercase()
        prefix1Index[lower[0]]?.let { bucket ->
            bucket.remove(word)
            if (bucket.isEmpty()) prefix1Index.remove(lower[0])
        }
        if (lower.length >= 2) {
            val key = lower.substring(0, 2)
            prefix2Index[key]?.let { bucket ->
                bucket.remove(word)
                if (bucket.isEmpty()) prefix2Index.remove(key)
            }
            val swipeKey = swipeBucketKeyFor(lower)
            swipeBuckets[swipeKey]?.let { bucket ->
                bucket.remove(word)
                if (bucket.isEmpty()) swipeBuckets.remove(swipeKey)
            }
        }
        if (lower.length in 3..24) {
            val sb = StringBuilder(lower.length - 1)
            for (i in lower.indices) {
                sb.setLength(0)
                sb.append(lower, 0, i)
                sb.append(lower, i + 1, lower.length)
                val del = sb.toString()
                symSpell1Deletes[del]?.let { bucket ->
                    bucket.remove(word)
                    if (bucket.isEmpty()) symSpell1Deletes.remove(del)
                }
            }
        }
    }

    private fun rebuildPrefixIndex() {
        prefix1Index.clear()
        prefix2Index.clear()
        symSpell1Deletes.clear()
        swipeBuckets.clear()
        for (w in customWords.keys) indexWord(w)
        for (w in learnedUnigrams.keys) indexWord(w)
    }

    /**
     * O(1) spatial swipe candidate lookup across custom + learned words using folded (first, last) keys.
     */
    fun swipeCandidatesForBuckets(bucketKeys: IntArray): List<String> = rwLock.read {
        if (bucketKeys.isEmpty() || swipeBuckets.isEmpty()) return emptyList()
        val out = ArrayList<String>(32)
        for (key in bucketKeys) {
            swipeBuckets[key]?.let { out.addAll(it) }
        }
        return out
    }

    /**
     * O(1) SymSpell 1-delete candidate lookup over custom + learned words,
     * avoiding full 8,000-word set copies on every keystroke.
     */
    fun symSpellCandidates(lowerQuery: String, limit: Int = 32): List<String> = rwLock.read {
        if (lowerQuery.length < 3) return emptyList()
        val out = LinkedHashSet<String>(limit)
        symSpell1Deletes[lowerQuery]?.forEach { if (out.size < limit) out += it }
        val sb = StringBuilder(lowerQuery.length - 1)
        for (i in lowerQuery.indices) {
            if (out.size >= limit) break
            sb.setLength(0)
            sb.append(lowerQuery, 0, i)
            sb.append(lowerQuery, i + 1, lowerQuery.length)
            val del = sb.toString()
            customWordsLower[del]?.let { if (out.size < limit) out += it }
            learnedUnigramsLower[del]?.let { if (out.size < limit) out += it }
            symSpell1Deletes[del]?.forEach { if (out.size < limit) out += it }
        }
        return out.toList()
    }

    fun reloadIfModifiedOnDisk() {
        if (dirty) return
        val file = storageFile ?: return
        if (!file.isFile) return
        val mod = file.lastModified()
        if (mod != lastLoadedModMs) {
            loadFromDisk(mergeWithExisting = false)
            isLoaded.set(true)
        }
    }

    fun importText(rawContent: String): ImportSummary = rwLock.write {
        return mergeParsed(CustomDictionaryParser.parse(rawContent))
    }

    fun importBytes(bytes: ByteArray): ImportSummary = rwLock.write {
        return mergeParsed(CustomDictionaryParser.parseBytes(bytes))
    }

    fun importStream(inputStream: InputStream): ImportSummary = rwLock.write {
        return mergeParsed(CustomDictionaryParser.parseStream(inputStream))
    }

    private fun mergeParsed(parsed: ParsedDictionaryImport): ImportSummary {
        var wordsAdded = 0
        var shortcutsAdded = 0

        parsed.words.forEach { (word, weight) ->
            val clean = word.trim()
            if (clean.isNotEmpty()) {
                val prev = customWords[clean]
                if (prev == null) wordsAdded++
                customWords[clean] = maxOf(prev ?: 0, weight.coerceIn(1, 10_000))
                customWordsLower[clean.lowercase()] = clean
                indexWord(clean)
            }
        }

        parsed.shortcuts.forEach { (trigger, expansion) ->
            val t = trigger.trim().lowercase()
            val e = expansion.trim()
            if (t.isNotEmpty() && e.isNotEmpty()) {
                if (!shortcuts.containsKey(t)) shortcutsAdded++
                shortcuts[t] = e
            }
        }

        parsed.locales.forEach { (key, localeTag) ->
            val k = key.trim().lowercase()
            val loc = localeTag.trim()
            if (k.isNotEmpty() && loc.isNotEmpty()) {
                entryLocales[k] = loc
            }
        }

        saveToDisk()
        return ImportSummary(
            addedWords = wordsAdded,
            addedShortcuts = shortcutsAdded,
            sourceFormat = parsed.sourceFormat
        )
    }

    fun addCustomWord(word: String, weight: Int = 20) = rwLock.write {
        val clean = word.trim()
        if (clean.length < 2) return@write
        customWords[clean] = maxOf(customWords[clean] ?: 0, weight)
        customWordsLower[clean.lowercase()] = clean
        indexWord(clean)
        saveToDisk()
    }

    fun removeCustomWord(word: String) = rwLock.write {
        customWords.remove(word)
        customWordsLower.remove(word.lowercase())
        if (!learnedUnigrams.containsKey(word)) unindexWord(word)
        saveToDisk()
    }

    fun addShortcut(trigger: String, expansion: String) = rwLock.write {
        val t = trigger.trim().lowercase()
        val e = expansion.trim()
        if (t.isEmpty() || e.isEmpty()) return@write
        shortcuts[t] = e
        saveToDisk()
    }

    fun removeShortcut(trigger: String) = rwLock.write {
        shortcuts.remove(trigger.lowercase())
        saveToDisk()
    }

    fun recordTypedWord(
        word: String,
        previousWord: String?,
        learningEnabled: Boolean,
        incognito: Boolean,
        previousTwoWord: String? = null,
        wasSentenceStart: Boolean = false,
        locale: String = "de",
        appPackage: String? = null
    ) = rwLock.write {
        if (!learningEnabled || incognito) return@write
        if (learnWord(word, previousWord, previousTwoWord, wasSentenceStart, locale, appPackage)) saveToDisk()
    }

    private fun learnWord(
        word: String,
        previousWord: String?,
        previousTwoWord: String?,
        wasSentenceStart: Boolean,
        locale: String,
        appPackage: String?
    ): Boolean {
        val clean = word.trim()
        if (clean.isEmpty() || clean.none { it.isLetter() } || clean.any { !it.isLetter() && it !in "'’-" }) return false

        val lower = clean.lowercase()
        val isSingleLeadingCap = clean.length >= 2 &&
            clean[0].isUpperCase() &&
            clean.drop(1).all { it.isLowerCase() }

        // If typed at the start of a sentence with simple TitleCase (e.g. "Und", "Ich", "The"),
        // store its base unigram as lowercase unless it's already an explicitly capitalized custom word
        // or a known German noun.
        val customExact = customWordsLower[lower]
        val storedForm = when {
            customExact != null -> customExact
            wasSentenceStart && isSingleLeadingCap &&
                !(KeyboardLocales.baseLang(locale) == "de" && lower in LanguageVocabularies.germanCapitalNouns) -> lower
            else -> clean
        }

        val existingForm = learnedUnigramsLower[lower]
        val unigramKey = if (existingForm != null && !wasSentenceStart) {
            // Keep existing unless mid-sentence usage establishes the new casing
            existingForm
        } else if (existingForm != null) {
            existingForm
        } else {
            storedForm
        }

        val currentCount = learnedUnigrams[unigramKey] ?: 0
        learnedUnigrams[unigramKey] = (currentCount + 1).coerceAtMost(20_000)
        learnedUnigramsLower.putIfAbsent(lower, unigramKey)
        indexWord(unigramKey)
        recencyClock++
        wordRecency[lower] = recencyClock

        val baseLang = KeyboardLocales.baseLang(locale)
        val langMap = learnedWordLocales.getOrPut(lower) { linkedMapOf() }
        langMap[baseLang] = ((langMap[baseLang] ?: 0) + 1).coerceAtMost(10_000)

        if (!wasSentenceStart) {
            val caseMap = midSentenceCaseCounts.getOrPut(lower) { linkedMapOf() }
            caseMap[clean] = ((caseMap[clean] ?: 0) + 1).coerceAtMost(10_000)
            // Update displayed preferred form if this mid-sentence form clearly dominates
            val dominant = dominantMidSentenceForm(lower)
            if (dominant != null && dominant != unigramKey) {
                val movedCount = learnedUnigrams.remove(unigramKey) ?: (currentCount + 1)
                if (!customWords.containsKey(unigramKey)) unindexWord(unigramKey)
                learnedUnigrams[dominant] = movedCount
                learnedUnigramsLower[lower] = dominant
                indexWord(dominant)
            }
        }

        trimUnigramsIfNeeded()

        val prev = previousWord?.trim()?.lowercase().orEmpty()
        if (prev.isNotEmpty()) {
            val nextMap = touchOrPutLru(learnedBigrams, prev) { linkedMapOf() }
            val nextStored = if (wasSentenceStart && isSingleLeadingCap && lower in LanguageVocabularies.germanNeverAutoCapMidSentence) {
                lower
            } else {
                storedForm
            }
            nextMap[nextStored] = ((nextMap[nextStored] ?: 0) + 1).coerceAtMost(10_000)
            trimSubMap(nextMap, MAX_FOLLOWERS_PER_HEAD)
            trimOuterMap(learnedBigrams, MAX_BIGRAM_HEADS)

            val prev2 = previousTwoWord?.trim()?.lowercase().orEmpty()
            if (prev2.isNotEmpty()) {
                val trigramKey = "$prev2 $prev"
                val triMap = touchOrPutLru(learnedTrigrams, trigramKey) { linkedMapOf() }
                triMap[nextStored] = ((triMap[nextStored] ?: 0) + 1).coerceAtMost(10_000)
                trimSubMap(triMap, MAX_TRIGRAM_FOLLOWERS)
                trimOuterMap(learnedTrigrams, MAX_TRIGRAM_CONTEXTS)
            }
        }

        val cleanPkg = appPackage?.trim()?.takeIf { it.isNotEmpty() }
        if (wasSentenceStart) {
            sentenceStartWords[storedForm] = ((sentenceStartWords[storedForm] ?: 0) + 1).coerceAtMost(5_000)
            trimSubMap(sentenceStartWords, MAX_SENTENCE_START_WORDS)
            if (cleanPkg != null) {
                val appStarts = touchOrPutLru(perAppSentenceStarts, cleanPkg) { linkedMapOf() }
                appStarts[storedForm] = ((appStarts[storedForm] ?: 0) + 1).coerceAtMost(5_000)
                trimSubMap(appStarts, MAX_SENTENCE_START_WORDS)
                trimOuterMap(perAppSentenceStarts, MAX_APP_PROFILES)
            }
        }
        if (cleanPkg != null) {
            val appMap = touchOrPutLru(perAppUnigrams, cleanPkg) { linkedMapOf() }
            appMap[storedForm] = ((appMap[storedForm] ?: 0) + 1).coerceAtMost(5_000)
            trimSubMap(appMap, MAX_PER_APP_WORDS)
            trimOuterMap(perAppUnigrams, MAX_APP_PROFILES)

            if (prev.isNotEmpty()) {
                val appBiHead = touchOrPutLru(perAppBigrams, cleanPkg) { linkedMapOf() }
                val appFollowers = touchOrPutLru(appBiHead, prev) { linkedMapOf() }
                val nextStored = if (wasSentenceStart && isSingleLeadingCap && lower in LanguageVocabularies.germanNeverAutoCapMidSentence) {
                    lower
                } else {
                    storedForm
                }
                appFollowers[nextStored] = ((appFollowers[nextStored] ?: 0) + 1).coerceAtMost(5_000)
                trimSubMap(appFollowers, MAX_TRIGRAM_FOLLOWERS)
                trimOuterMap(appBiHead, MAX_PER_APP_BIGRAMS)
                trimOuterMap(perAppBigrams, MAX_APP_PROFILES)
            }
        }
        return true
    }

    fun recordAppWritingAction(appPackage: String?, action: WritingAction, learningEnabled: Boolean, incognito: Boolean) = rwLock.write {
        if (!learningEnabled || incognito) return@write
        val pkg = appPackage?.trim()?.takeIf { it.isNotEmpty() } ?: return@write
        if (action in setOf(WritingAction.PROFESSIONAL, WritingAction.CASUAL, WritingAction.CONCISE, WritingAction.EMOTIVE)) {
            perAppTones.remove(pkg)
            perAppTones[pkg] = action.name
            trimOuterMap(perAppTones, MAX_APP_PROFILES)
            saveToDisk()
        }
    }

    fun preferredToneForApp(appPackage: String?): WritingAction? = rwLock.read {
        val pkg = appPackage?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        perAppTones[pkg]?.let { raw ->
            return runCatching { WritingAction.valueOf(raw) }.getOrNull()
        }
        val lowerPkg = pkg.lowercase()
        return when {
            lowerPkg.contains("whatsapp") || lowerPkg.contains("telegram") ||
                lowerPkg.contains("signal") || lowerPkg.contains("discord") ||
                lowerPkg.contains("instagram") || lowerPkg.contains("messaging") -> WritingAction.CASUAL
            lowerPkg.contains("gm") || lowerPkg.contains("outlook") ||
                lowerPkg.contains("office") || lowerPkg.contains("teams") ||
                lowerPkg.contains("slack") || lowerPkg.contains("linkedin") -> WritingAction.PROFESSIONAL
            else -> null
        }
    }

    fun listSnippets(): List<TextSnippet> = rwLock.read {
        snippets.toList()
    }

    fun addOrUpdateSnippet(trigger: String, title: String, body: String, existingId: String? = null) = rwLock.write {
        val cleanTrigger = trigger.trim().lowercase().let {
            if (it.startsWith("/")) it else "/$it"
        }
        val cleanTitle = title.trim().ifEmpty { cleanTrigger }
        val cleanBody = body.trim()
        if (cleanTrigger.length < 2 || cleanBody.isEmpty()) return@write

        val idx = if (existingId != null) snippets.indexOfFirst { it.id == existingId } else -1
        val item = TextSnippet(
            id = existingId ?: UUID.randomUUID().toString(),
            trigger = cleanTrigger,
            title = cleanTitle,
            body = cleanBody
        )
        if (idx >= 0) {
            snippets[idx] = item
        } else {
            snippets.removeAll { it.trigger.equals(cleanTrigger, ignoreCase = true) }
            snippets.add(0, item)
        }
        saveToDisk()
    }

    fun deleteSnippet(id: String) = rwLock.write {
        snippets.removeAll { it.id == id }
        saveToDisk()
    }

    fun lookupSnippet(token: String): TextSnippet? = rwLock.read {
        val lower = token.trim().lowercase()
        if (lower.isEmpty()) return null
        return snippets.firstOrNull { it.trigger.equals(lower, ignoreCase = true) }
    }

    fun recordEmojiAfterWord(word: String, emoji: String, learningEnabled: Boolean, incognito: Boolean) = rwLock.write {
        if (!learningEnabled || incognito) return@write
        val lower = word.trim().lowercase()
        val cleanEmoji = emoji.trim()
        if (lower.length < 2 || cleanEmoji.isEmpty()) return@write
        val map = learnedEmojis.getOrPut(lower) { linkedMapOf() }
        map[cleanEmoji] = ((map[cleanEmoji] ?: 0) + 1).coerceAtMost(500)
        trimSubMap(map, 6)
        trimOuterMap(learnedEmojis, 400)
        saveToDisk()
    }

    fun preferredEmojiFor(word: String): String? = rwLock.read {
        val lower = word.trim().lowercase()
        return learnedEmojis[lower]?.maxByOrNull { it.value }?.key
    }

    fun recordRecentEmoji(emoji: String, learningEnabled: Boolean, incognito: Boolean) = rwLock.write {
        if (!learningEnabled || incognito) return@write
        val clean = emoji.trim()
        if (clean.isEmpty()) return@write
        recentEmojis.remove(clean)
        recentEmojis.add(0, clean)
        while (recentEmojis.size > MAX_RECENT_EMOJIS) {
            recentEmojis.removeAt(recentEmojis.lastIndex)
        }
        saveToDisk()
    }

    fun listRecentEmojis(): List<String> = rwLock.read {
        recentEmojis.toList()
    }

    fun recordChosenCorrection(
        mistypedWord: String,
        chosenWord: String,
        learningEnabled: Boolean,
        incognito: Boolean
    ) = rwLock.write {
        if (!learningEnabled || incognito) return@write
        val rawLower = mistypedWord.trim().lowercase()
        val chosen = chosenWord.trim()
        if (rawLower.length < 2 || chosen.length < 2 || rawLower == chosen.lowercase()) return@write
        rejectedCorrections.remove(rawLower)
        rejectedCorrectionPairs.remove("$rawLower->${chosen.lowercase()}")
        val votes = touchOrPutLru(learnedCorrectionVotes, rawLower) { linkedMapOf() }
        votes[chosen] = ((votes[chosen] ?: 0) + 1).coerceAtMost(1_000)
        trimSubMap(votes, 4)
        trimOuterMap(learnedCorrectionVotes, MAX_LEARNED_CORRECTIONS)
        val bestChoice = votes.entries.maxByOrNull { it.value }?.key ?: chosen
        learnedCorrections.remove(rawLower)
        learnedCorrections[rawLower] = bestChoice
        if (learnedCorrections.size > MAX_LEARNED_CORRECTIONS) {
            val oldest = learnedCorrections.keys.firstOrNull()
            if (oldest != null) {
                learnedCorrections.remove(oldest)
                learnedCorrectionVotes.remove(oldest)
            }
        }
        saveToDisk()
    }

    fun preferredCorrectionFor(word: String): String? = rwLock.read {
        val lower = word.trim().lowercase()
        if (lower in rejectedCorrections) return null
        val target = learnedCorrections[lower] ?: return null
        if ("$lower->${target.lowercase()}" in rejectedCorrectionPairs) return null
        return target
    }

    /**
     * Records a user correction made after voice dictation (e.g. ASR heard "Maier" -> user corrected to "Meyer").
     * Future voice transcripts automatically apply this mapping and also boost the target word in the custom vocabulary.
     */
    fun recordVoiceCorrection(
        heardWord: String,
        correctedWord: String,
        learningEnabled: Boolean,
        incognito: Boolean
    ) = rwLock.write {
        if (!learningEnabled || incognito) return@write
        val heardLower = heardWord.trim().lowercase()
        val target = correctedWord.trim()
        if (heardLower.length < 2 || target.length < 2) return@write
        if (heardLower == target.lowercase() && heardWord.trim() == target) return@write
        voiceCorrections.remove(heardLower)
        voiceCorrections[heardLower] = target
        if (voiceCorrections.size > MAX_VOICE_CORRECTIONS) {
            val oldest = voiceCorrections.keys.firstOrNull()
            if (oldest != null) voiceCorrections.remove(oldest)
        }
        // Also reinforce the corrected spelling as a learned word so STT/LLM prompts prioritize it.
        learnedUnigrams[target] = maxOf((learnedUnigrams[target] ?: 0) + 2, 3)
        learnedUnigramsLower[target.lowercase()] = target
        indexWord(target)
        recencyClock++
        wordRecency[target.lowercase()] = recencyClock
        saveToDisk()
    }

    fun preferredVoiceCorrectionFor(word: String): String? = rwLock.read {
        val lower = word.trim().lowercase()
        if (lower.length < 2) return null
        return voiceCorrections[lower]
    }

    fun listVoiceCorrections(): List<Pair<String, String>> = rwLock.read {
        voiceCorrections.entries.toList().asReversed().map { it.key to it.value }
    }

    fun removeVoiceCorrection(heardWord: String) = rwLock.write {
        if (voiceCorrections.remove(heardWord.trim().lowercase()) != null) {
            saveToDisk()
        }
    }

    /**
     * Returns the user's observed language affinity in [0.0, 1.0] for [word] in [baseLang],
     * or null if no language observations exist for that word.
     */
    fun wordLanguageAffinity(word: String, baseLang: String): Double? = rwLock.read {
        val langMap = learnedWordLocales[word.trim().lowercase()] ?: return null
        if (langMap.isEmpty()) return null
        val total = langMap.values.sum()
        if (total <= 0) return null
        return (langMap[baseLang] ?: 0).toDouble() / total.toDouble()
    }

    /** Returns the dominant observed base language for [word] when observed >= 2 times with >= 70% share. */
    fun dominantLanguageFor(word: String): String? = rwLock.read {
        val langMap = learnedWordLocales[word.trim().lowercase()] ?: return null
        val total = langMap.values.sum()
        if (total < 2) return null
        val top = langMap.entries.maxByOrNull { it.value } ?: return null
        return if (top.value.toDouble() / total.toDouble() >= 0.70) top.key else null
    }

    /**
     * Returns the highest-signal personal vocabulary for STT biasing and LLM cleanup/writing prompts:
     * custom dictionary entries, voice-corrected spellings, per-app frequent terms, and top learned words.
     */
    fun topVocabularyForVoice(appPackage: String? = null, limit: Int = 30): Set<String> = rwLock.read {
        val out = linkedSetOf<String>()
        val seenLower = hashSetOf<String>()
        fun add(raw: String) {
            val clean = raw.trim()
            if (clean.length !in 2..36 || clean.none { it.isLetter() }) return
            val lower = clean.lowercase()
            if (seenLower.add(lower)) out += clean
        }

        // 1) Explicit custom dictionary entries (highest priority: names, brands, jargon)
        customWords.entries
            .sortedByDescending { it.value }
            .forEach { (w, _) ->
                if (out.size < limit) add(w)
            }
        // 2) Targets of learned voice corrections
        voiceCorrections.values.reversed().forEach { target ->
            if (out.size < limit) add(target)
        }
        // 3) Per-app vocabulary for the active app (e.g. work acronyms in Slack/Outlook, names in WhatsApp)
        val cleanPkg = appPackage?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanPkg != null && out.size < limit) {
            perAppUnigrams[cleanPkg]?.entries
                ?.sortedByDescending { it.value }
                ?.forEach { (w, count) ->
                    if (out.size < limit && count >= 2) add(w)
                }
        }
        // 4) Frequently typed / recently reinforced learned words (skip trivial short function words)
        learnedUnigrams.entries
            .asSequence()
            .filter { (w, count) -> count >= 2 && w.length >= 4 }
            .sortedByDescending { (w, count) ->
                count * 10L + ((wordRecency[w.lowercase()] ?: 0L) * 5L / maxOf(1L, recencyClock))
            }
            .forEach { (w, _) ->
                if (out.size < limit) add(w)
            }
        return out
    }

    /**
     * Conservative fuzzy match against explicit custom dictionary words for STT post-processing.
     * Fixes near-miss ASR spellings of personal names/brands (e.g. "Tapwig" -> "Tapwing", "Kubernetis" -> "Kubernetes")
     * while NEVER overwriting already-known words, common given names, or minimal-pair nouns (e.g. Manuel vs Mandel).
     */
    fun bestFuzzyCustomMatch(word: String, locale: String): String? = rwLock.read {
        val clean = word.trim()
        if (clean.length < 5 || customWords.isEmpty()) return null
        val lower = clean.lowercase()
        // Exact/learned match is handled elsewhere; never rewrite already-known standard words or common names.
        if (customWordsLower.containsKey(lower) || learnedUnigramsLower.containsKey(lower)) return null
        if (lower in PROTECTED_DISTINCT_WORDS) return null
        if (LanguageVocabularies.isNeverAutoCapitalizeMidSentence(clean, locale)) return null
        if (LanguageVocabularies.containsStandardWord(clean, locale)) return null

        val maxDist = if (clean.length >= 8) 2 else 1
        var bestCandidate: String? = null
        var bestDist = Int.MAX_VALUE
        var bestWeight = -1

        for ((customWord, weight) in customWords) {
            if (customWord.length < 5) continue
            val customLower = customWord.lowercase()
            if (rejectedCorrections.contains(lower) || rejectedCorrectionPairs.contains("$lower->$customLower")) continue
            if (kotlin.math.abs(customLower.length - lower.length) > maxDist) continue
            // Never swap words that differ solely by a trailing 1-char inflection/gender letter (e.g. Manuel vs Manuela).
            if (isSingleTrailingSuffixDiff(lower, customLower)) continue
            // Require matching first letter (or German phonetic pair c/k, f/v, v/w, s/z) to avoid false hits.
            if (!compatibleInitial(lower[0], customLower[0])) continue
            val dist = levenshteinBounded(lower, customLower, maxDist)
            if (dist in 1..maxDist && (dist < bestDist || (dist == bestDist && weight > bestWeight))) {
                bestDist = dist
                bestWeight = weight
                bestCandidate = customWord
            }
        }
        return bestCandidate
    }

    private fun isSingleTrailingSuffixDiff(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) != 1) return false
        val shorter = if (a.length < b.length) a else b
        val longer = if (a.length < b.length) b else a
        return longer.startsWith(shorter) && longer.last() in TRAILING_INFLECTION_CHARS
    }

    private fun compatibleInitial(a: Char, b: Char): Boolean {
        if (a == b) return true
        return when (a) {
            'c' -> b == 'k' || b == 'z'
            'k' -> b == 'c'
            'f' -> b == 'v' || b == 'p'
            'v' -> b == 'f' || b == 'w'
            'w' -> b == 'v'
            's' -> b == 'z'
            'z' -> b == 's' || b == 'c'
            else -> false
        }
    }

    private fun levenshteinBounded(a: String, b: String, maxDist: Int): Int {
        val n = a.length
        val m = b.length
        if (kotlin.math.abs(n - m) > maxDist) return maxDist + 1
        var prev = IntArray(m + 1) { it }
        var curr = IntArray(m + 1)
        for (i in 1..n) {
            curr[0] = i
            var rowMin = curr[0]
            for (j in 1..m) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                val v = minOf(
                    prev[j] + 1,
                    curr[j - 1] + 1,
                    prev[j - 1] + cost
                )
                curr[j] = v
                if (v < rowMin) rowMin = v
            }
            if (rowMin > maxDist) return maxDist + 1
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[m]
    }

    fun recordTextBatch(
        text: String,
        learningEnabled: Boolean,
        incognito: Boolean,
        locale: String = "de",
        appPackage: String? = null
    ) = rwLock.write {
        if (!learningEnabled || incognito || text.isBlank()) return@write
        val sentences = text.split(BATCH_SENTENCE_SPLIT_REGEX)
        for (sentence in sentences) {
            val words = BATCH_WORD_REGEX.findAll(sentence).map { it.value }.toList()
            var p1: String? = null
            var p2: String? = null
            words.forEachIndexed { idx, w ->
                learnWord(
                    word = w,
                    previousWord = p1,
                    previousTwoWord = p2,
                    wasSentenceStart = idx == 0,
                    locale = locale,
                    appPackage = appPackage
                )
                p2 = p1
                p1 = w
            }
        }
        saveToDisk()
    }

    fun recordCorrectionRejected(
        originalWord: String,
        learningEnabled: Boolean,
        incognito: Boolean,
        rejectedTarget: String? = null
    ) = rwLock.write {
        if (!learningEnabled || incognito) return@write
        val clean = originalWord.trim()
        if (clean.length < 2) return@write
        val lower = clean.lowercase()
        rejectedCorrections += lower
        if (!rejectedTarget.isNullOrBlank()) {
            rejectedCorrectionPairs += "$lower->${rejectedTarget.trim().lowercase()}"
        }
        learnedCorrections.remove(lower)
        learnedCorrectionVotes.remove(lower)
        learnedUnigrams[clean] = maxOf(learnedUnigrams[clean] ?: 0, 3)
        learnedUnigramsLower[lower] = clean
        indexWord(clean)
        recencyClock++
        wordRecency[lower] = recencyClock
        saveToDisk()
    }

    fun unrejectCorrection(word: String) = rwLock.write {
        val lower = word.trim().lowercase()
        rejectedCorrections.remove(lower)
        rejectedCorrectionPairs.removeIf { it.startsWith("$lower->") }
        saveToDisk()
    }

    fun removeLearnedWord(word: String) = rwLock.write {
        val clean = word.trim()
        val lower = clean.lowercase()
        if (lower.isEmpty()) return@write
        val existingKey = learnedUnigramsLower.remove(lower)
        if (existingKey != null) {
            learnedUnigrams.remove(existingKey)
            if (!customWords.containsKey(existingKey)) unindexWord(existingKey)
        }
        learnedUnigrams.remove(clean)
        if (!customWords.containsKey(clean)) unindexWord(clean)
        midSentenceCaseCounts.remove(lower)
        wordRecency.remove(lower)
        learnedWordLocales.remove(lower)

        // Clean bigram heads & followers
        learnedBigrams.remove(lower)
        learnedBigrams.values.forEach { followers ->
            followers.entries.removeIf { it.key.equals(lower, ignoreCase = true) }
        }
        // Clean trigram contexts & followers
        learnedTrigrams.entries.removeIf { (ctx, _) ->
            ctx.split(' ').any { it.equals(lower, ignoreCase = true) }
        }
        learnedTrigrams.values.forEach { followers ->
            followers.entries.removeIf { it.key.equals(lower, ignoreCase = true) }
        }
        // Clean emoji habits
        learnedEmojis.remove(lower)
        // Clean per-app unigrams & bigrams
        perAppUnigrams.values.forEach { appWords ->
            appWords.entries.removeIf { it.key.equals(lower, ignoreCase = true) }
        }
        perAppBigrams.values.forEach { appHeads ->
            appHeads.remove(lower)
            appHeads.values.forEach { followers ->
                followers.entries.removeIf { it.key.equals(lower, ignoreCase = true) }
            }
        }
        // Clean learned & voice corrections referencing this word
        sentenceStartWords.entries.removeIf { it.key.equals(lower, ignoreCase = true) }
        perAppSentenceStarts.values.forEach { appStarts ->
            appStarts.entries.removeIf { it.key.equals(lower, ignoreCase = true) }
        }
        learnedCorrections.entries.removeIf { (k, v) ->
            k.equals(lower, ignoreCase = true) || v.equals(lower, ignoreCase = true)
        }
        learnedCorrectionVotes.remove(lower)
        learnedCorrectionVotes.values.forEach { votes ->
            votes.entries.removeIf { it.key.equals(lower, ignoreCase = true) }
        }
        voiceCorrections.entries.removeIf { (k, v) ->
            k.equals(lower, ignoreCase = true) || v.equals(lower, ignoreCase = true)
        }
        rejectedCorrections.remove(lower)
        rejectedCorrectionPairs.removeIf { it.startsWith("$lower->") || it.endsWith("->$lower") }
        // Permanently suppress stock / 50k suggestions for removed word
        blockedWords += lower
        saveToDisk()
    }

    fun isBlockedWord(word: String): Boolean = rwLock.read {
        word.trim().lowercase() in blockedWords
    }

    fun unblockWord(word: String) = rwLock.write {
        if (blockedWords.remove(word.trim().lowercase())) {
            saveToDisk()
        }
    }

    fun isKnownWord(word: String): Boolean = rwLock.read {
        val lower = word.lowercase()
        if (lower in rejectedCorrections) return true
        if (customWordsLower.containsKey(lower)) return true
        val key = learnedUnigramsLower[lower] ?: return false
        return (learnedUnigrams[key] ?: 0) >= 2
    }

    /**
     * Returns an explicit canonical casing for [word] ONLY if it comes from the user's explicit
     * custom dictionary OR has been consistently typed with that casing mid-sentence.
     * Never forces uppercase on words that were merely capitalized at sentence starts.
     */
    fun canonicalMidSentenceCasingFor(word: String, locale: String): String? = rwLock.read {
        val lower = word.lowercase()
        customWords[word]?.let { return word }
        customWordsLower[lower]?.let { custom ->
            if (custom != word) return custom
        }
        if (LanguageVocabularies.isNeverAutoCapitalizeMidSentence(word, locale)) {
            return null
        }
        val dominant = dominantMidSentenceForm(lower)
        if (dominant != null && dominant != word) {
            return dominant
        }
        return null
    }

    private fun dominantMidSentenceForm(lower: String): String? {
        val counts = midSentenceCaseCounts[lower] ?: return null
        if (counts.isEmpty()) return null
        val lowerCount = counts[lower] ?: 0
        val bestUpper = counts.entries
            .filter { it.key != lower }
            .maxByOrNull { it.value } ?: return null
        // Mixed-case brand/camelCase terms (e.g. "iPhone", "GitHub", "TapwingAI") typed mid-sentence
        // with zero lowercase occurrences immediately establish canonical casing; TitleCase requires >= 2 uses.
        val isMixedCaseBrand = bestUpper.key.drop(1).any { it.isUpperCase() }
        val minCount = if (isMixedCaseBrand && lowerCount == 0) 1 else 2
        return if (bestUpper.value >= minCount && bestUpper.value > lowerCount * 2) {
            bestUpper.key
        } else {
            null
        }
    }

    fun lookupShortcut(token: String, locale: String): String? = rwLock.read {
        val lower = token.trim().lowercase()
        val spec = KeyboardLocales.specFor(locale)
        val cal = Calendar.getInstance()
        return when (lower) {
            "/datum", "/date" -> SimpleDateFormat(spec.datePattern, Locale.getDefault()).format(Date())
            "/zeit", "/time" -> SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            "/woche", "/week" -> {
                val wk = cal.get(Calendar.WEEK_OF_YEAR)
                if (spec.baseLanguage == "de") "KW $wk" else "Week $wk"
            }
            "/monat", "/month" -> SimpleDateFormat("MMMM", Locale.forLanguageTag(spec.bcp47Tag)).format(Date())
            "/jahr", "/year" -> SimpleDateFormat("yyyy", Locale.getDefault()).format(Date())
            else -> {
                val entryLocale = entryLocales[lower]
                if (entryLocale != null && KeyboardLocales.baseLang(entryLocale) != KeyboardLocales.baseLang(locale)) {
                    null
                } else {
                    shortcuts[lower]
                }
            }
        }
    }

    fun rankedPrefixCandidates(
        prefix: String,
        limit: Int = 5,
        previousWord: String? = null,
        previousTwoWord: String? = null,
        atSentenceStart: Boolean = false,
        appPackage: String? = null,
        locale: String? = null
    ): List<String> = rwLock.read {
        val lower = prefix.lowercase()
        if (lower.isEmpty()) return emptyList()
        val scored = linkedMapOf<String, Double>()
        val targetBaseLang = locale?.let { KeyboardLocales.baseLang(it) }

        val prevLower = previousWord?.trim()?.lowercase().orEmpty()
        val prev2Lower = previousTwoWord?.trim()?.lowercase().orEmpty()
        val bigramMap = if (prevLower.isNotEmpty()) learnedBigrams[prevLower] else null
        val trigramMap = if (prevLower.isNotEmpty() && prev2Lower.isNotEmpty()) {
            learnedTrigrams["$prev2Lower $prevLower"]
        } else null
        val cleanApp = appPackage?.trim()?.takeIf { it.isNotEmpty() }
        val appMap = cleanApp?.let { perAppUnigrams[it] }
        val appBigramFollowers = if (cleanApp != null && prevLower.isNotEmpty()) {
            perAppBigrams[cleanApp]?.get(prevLower)
        } else null

        fun addScore(word: String, baseScore: Double) {
            val cleanWord = if (!atSentenceStart &&
                word.firstOrNull()?.isUpperCase() == true &&
                prefix.firstOrNull()?.isLowerCase() == true &&
                word.lowercase() in LanguageVocabularies.germanNeverAutoCapMidSentence
            ) {
                word.lowercase()
            } else {
                word
            }
            if (!cleanWord.lowercase().startsWith(lower) || cleanWord == prefix) return
            val wordLower = cleanWord.lowercase()
            val recencyBonus = ((wordRecency[wordLower] ?: 0L).toDouble() / maxOf(1L, recencyClock)) * 180.0
            val biBoost = (bigramMap?.get(cleanWord) ?: bigramMap?.get(wordLower) ?: 0) * 400.0
            val appBiBoost = (appBigramFollowers?.get(cleanWord) ?: appBigramFollowers?.get(wordLower) ?: 0) * 600.0
            val triBoost = (trigramMap?.get(cleanWord) ?: trigramMap?.get(wordLower) ?: 0) * 750.0
            val appBoost = (appMap?.get(cleanWord) ?: appMap?.get(wordLower) ?: 0) * 260.0
            val langMultiplier = if (targetBaseLang != null && !customWordsLower.containsKey(wordLower)) {
                val langMap = learnedWordLocales[wordLower]
                if (!langMap.isNullOrEmpty()) {
                    val total = langMap.values.sum().coerceAtLeast(1)
                    val share = (langMap[targetBaseLang] ?: 0).toDouble() / total.toDouble()
                    when {
                        share >= 0.5 -> 1.15
                        share == 0.0 && total >= 2 -> 0.55
                        else -> 0.90
                    }
                } else 1.0
            } else 1.0
            val total = (baseScore + recencyBonus + biBoost + appBiBoost + triBoost + appBoost) * langMultiplier
            scored[cleanWord] = maxOf(scored[cleanWord] ?: 0.0, total)
        }

        val bucket = if (lower.length >= 2) {
            prefix2Index[lower.substring(0, 2)]
        } else {
            prefix1Index[lower[0]]
        }
        if (bucket != null) {
            for (word in bucket) {
                val customWeight = customWords[word]
                if (customWeight != null) {
                    addScore(word, 1_000.0 + customWeight)
                }
                val learnedCount = learnedUnigrams[word]
                val hasContextConfirmation = (bigramMap?.get(word) ?: bigramMap?.get(word.lowercase()) ?: 0) > 0 ||
                    (trigramMap?.get(word) ?: trigramMap?.get(word.lowercase()) ?: 0) > 0 ||
                    (appBigramFollowers?.get(word) ?: appBigramFollowers?.get(word.lowercase()) ?: 0) > 0 ||
                    (appMap?.get(word) ?: appMap?.get(word.lowercase()) ?: 0) >= 2
                // Require at least 2 observations (or explicit context/custom confirmation) so 1-time typos do not pollute suggestions.
                if (learnedCount != null && (learnedCount >= 2 || hasContextConfirmation || customWeight != null)) {
                    addScore(word, 500.0 + learnedCount * 15.0)
                }
            }
        }
        appMap?.forEach { (word, count) ->
            if (count >= 2 || customWords.containsKey(word) || (learnedUnigrams[word] ?: 0) >= 2) {
                addScore(word, 650.0 + count * 30.0)
            }
        }
        appBigramFollowers?.forEach { (word, count) ->
            addScore(word, 780.0 + count * 40.0)
        }
        bigramMap?.forEach { (word, count) ->
            addScore(word, 700.0 + count * 20.0)
        }
        trigramMap?.forEach { (word, count) ->
            addScore(word, 820.0 + count * 50.0)
        }

        return scored.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key }
    }

    /**
     * Dynamically auto-learns a verified personal info value (e.g. email, phone, name, address)
     * entered by the user, plus tracks per-app preference (e.g. work email in Outlook, private in Chrome).
     */
    fun recordLearnedProfileValue(
        fieldType: SmartFieldType,
        rawValue: String,
        appPackage: String? = null,
        learningEnabled: Boolean = true,
        incognito: Boolean = false
    ) = rwLock.write {
        if (!learningEnabled || incognito || fieldType == SmartFieldType.NONE) return@write
        val clean = rawValue.trim()
        if (!SmartFieldDetector.isValidAutoLearnValue(fieldType, clean)) return@write
        val bucket = learnedProfileFields.getOrPut(fieldType.name) { linkedMapOf() }
        // Deduplicate case-insensitively for emails/names while keeping latest clean casing
        val existingKey = bucket.keys.firstOrNull { it.equals(clean, ignoreCase = true) }
        val prevCount = existingKey?.let { bucket.remove(it) } ?: 0
        bucket[clean] = (prevCount + 1).coerceAtMost(5_000)
        trimSubMap(bucket, MAX_PROFILE_VALUES_PER_TYPE)

        // If full name learned, also learn first & last name parts dynamically
        if (fieldType == SmartFieldType.FULL_NAME && ' ' in clean) {
            val parts = clean.split(' ').filter { it.isNotBlank() }
            if (parts.size >= 2) {
                val first = parts.first()
                val last = parts.drop(1).joinToString(" ")
                if (SmartFieldDetector.isValidAutoLearnValue(SmartFieldType.FIRST_NAME, first)) {
                    val fb = learnedProfileFields.getOrPut(SmartFieldType.FIRST_NAME.name) { linkedMapOf() }
                    fb[first] = ((fb[first] ?: 0) + 1).coerceAtMost(5_000)
                    trimSubMap(fb, MAX_PROFILE_VALUES_PER_TYPE)
                }
                if (SmartFieldDetector.isValidAutoLearnValue(SmartFieldType.LAST_NAME, last)) {
                    val lb = learnedProfileFields.getOrPut(SmartFieldType.LAST_NAME.name) { linkedMapOf() }
                    lb[last] = ((lb[last] ?: 0) + 1).coerceAtMost(5_000)
                    trimSubMap(lb, MAX_PROFILE_VALUES_PER_TYPE)
                }
            }
        }

        val cleanPkg = appPackage?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanPkg != null) {
            val appMap = perAppProfileChoices.getOrPut(cleanPkg) { linkedMapOf() }
            appMap[fieldType.name] = clean
            trimOuterMap(perAppProfileChoices, MAX_APP_PROFILES)
        }
        saveToDisk()
    }

    /** Records that the user picked a specific Smart-Fill chip in an app so that app prefers it next time. */
    fun recordProfileSelection(
        fieldType: SmartFieldType,
        value: String,
        appPackage: String? = null,
        learningEnabled: Boolean = true,
        incognito: Boolean = false
    ) = rwLock.write {
        if (!learningEnabled || incognito || fieldType == SmartFieldType.NONE) return@write
        val clean = value.trim()
        if (clean.isEmpty()) return@write
        val cleanPkg = appPackage?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanPkg != null) {
            val appMap = perAppProfileChoices.getOrPut(cleanPkg) { linkedMapOf() }
            appMap[fieldType.name] = clean
            trimOuterMap(perAppProfileChoices, MAX_APP_PROFILES)
            saveToDisk()
        }
    }

    /**
     * Merges explicitly configured PersonalProfile entries with dynamically auto-learned values,
     * ranking the per-app preferred choice first and filtering smoothly by any typed prefix.
     */
    fun suggestProfileValues(
        fieldType: SmartFieldType,
        profile: PersonalProfile?,
        locale: String,
        prefix: String = "",
        appPackage: String? = null,
        limit: Int = 3
    ): List<String> = rwLock.read {
        if (fieldType == SmartFieldType.NONE || limit <= 0) return emptyList()
        val ordered = LinkedHashMap<String, String>() // lower -> display

        fun addCandidate(raw: String?) {
            val clean = raw?.trim().orEmpty()
            if (clean.isEmpty()) return
            ordered.putIfAbsent(clean.lowercase(), clean)
        }

        // 1. Per-app preferred choice gets top priority (e.g. work email in Outlook, personal in Chrome)
        val cleanPkg = appPackage?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanPkg != null) {
            perAppProfileChoices[cleanPkg]?.get(fieldType.name)?.let { addCandidate(it) }
        }

        // 2. Explicit user-configured PersonalProfile entries
        if (profile != null) {
            when (fieldType) {
                SmartFieldType.FIRST_NAME -> {
                    addCandidate(profile.firstName)
                    if (profile.fullName.isNotEmpty() && profile.fullName != profile.firstName) {
                        addCandidate(profile.fullName)
                    }
                }
                SmartFieldType.LAST_NAME -> addCandidate(profile.lastName)
                SmartFieldType.FULL_NAME -> {
                    addCandidate(profile.fullName)
                    addCandidate(profile.firstName)
                }
                SmartFieldType.EMAIL -> profile.emails.forEach { addCandidate(it) }
                SmartFieldType.PHONE -> profile.phones.forEach { addCandidate(it) }
                SmartFieldType.STREET_ADDRESS -> {
                    addCandidate(profile.fullAddress.takeIf { it.isNotBlank() && it != profile.street })
                    addCandidate(profile.street)
                }
                SmartFieldType.POSTAL_CODE -> addCandidate(profile.postalCode)
                SmartFieldType.CITY -> addCandidate(profile.city)
                SmartFieldType.COUNTRY -> addCandidate(profile.country)
                SmartFieldType.BIRTHDATE -> {
                    val formatted = profile.formattedBirthDate(locale)
                    addCandidate(formatted)
                    if (profile.birthDate.isNotBlank() && profile.birthDate != formatted) {
                        addCandidate(profile.birthDate)
                    }
                }
                SmartFieldType.AGE -> {
                    profile.computedAgeYears()?.let { age ->
                        addCandidate(age.toString())
                    }
                }
                SmartFieldType.COMPANY -> addCandidate(profile.company)
                SmartFieldType.WEBSITE -> addCandidate(profile.website)
                SmartFieldType.NONE -> Unit
            }
        }

        // 3. Dynamically auto-learned values sorted by usage count
        learnedProfileFields[fieldType.name]
            ?.entries
            ?.sortedByDescending { it.value }
            ?.forEach { (value, _) -> addCandidate(value) }

        val trimmedPrefix = prefix.trim()
        val filtered = if (trimmedPrefix.isEmpty()) {
            ordered.values.toList()
        } else {
            val digitsPrefix = if (fieldType == SmartFieldType.PHONE) trimmedPrefix.filter(Char::isDigit) else ""
            ordered.values.filter { cand ->
                if (cand.equals(trimmedPrefix, ignoreCase = true)) return@filter false
                if (cand.startsWith(trimmedPrefix, ignoreCase = true)) return@filter true
                if (fieldType == SmartFieldType.PHONE && digitsPrefix.isNotEmpty()) {
                    val candDigits = cand.filter(Char::isDigit)
                    candDigits.startsWith(digitsPrefix) || candDigits.contains(digitsPrefix)
                } else {
                    false
                }
            }
        }
        return filtered.take(limit)
    }

    fun listLearnedProfileValues(): Map<SmartFieldType, List<String>> = rwLock.read {
        val out = linkedMapOf<SmartFieldType, List<String>>()
        learnedProfileFields.forEach { (typeName, values) ->
            val type = runCatching { SmartFieldType.valueOf(typeName) }.getOrNull() ?: return@forEach
            val sorted = values.entries.sortedByDescending { it.value }.map { it.key }
            if (sorted.isNotEmpty()) out[type] = sorted
        }
        return out
    }

    fun removeLearnedProfileValue(fieldType: SmartFieldType, value: String) = rwLock.write {
        val bucket = learnedProfileFields[fieldType.name] ?: return@write
        bucket.remove(value)
        if (bucket.isEmpty()) learnedProfileFields.remove(fieldType.name)
        perAppProfileChoices.values.forEach { appMap ->
            if (appMap[fieldType.name]?.equals(value, ignoreCase = true) == true) {
                appMap.remove(fieldType.name)
            }
        }
        saveToDisk()
    }

    fun clearAllLearnedProfileValues() = rwLock.write {
        if (learnedProfileFields.isEmpty() && perAppProfileChoices.isEmpty()) return@write
        learnedProfileFields.clear()
        perAppProfileChoices.clear()
        saveToDisk()
    }

    fun allKnownVocabularyWords(): Set<String> = rwLock.read {
        val out = linkedSetOf<String>()
        out.addAll(customWords.keys)
        out.addAll(learnedUnigrams.keys)
        return out
    }

    fun wordScore(word: String): Int = rwLock.read {
        val custom = customWords[word] ?: customWords[customWordsLower[word.lowercase()]] ?: 0
        val learned = learnedUnigrams[word] ?: learnedUnigrams[learnedUnigramsLower[word.lowercase()]] ?: 0
        val recency = ((wordRecency[word.lowercase()] ?: 0L) * 20 / maxOf(1L, recencyClock)).toInt()
        return custom * 2 + learned * 5 + recency
    }

    fun predictNextWords(
        previousWord: String,
        limit: Int = 3,
        previousTwoWord: String? = null,
        appPackage: String? = null,
        locale: String? = null
    ): List<String> = predictNextWordsScored(
        previousWord = previousWord,
        limit = limit,
        previousTwoWord = previousTwoWord,
        appPackage = appPackage,
        locale = locale
    ).map { it.first }

    /**
     * Interpolated Stupid-Backoff next-word predictor combining trigram, per-app bigram,
     * global bigram, unigram frequency prior, recency decay, and optional active-language affinity.
     */
    fun predictNextWordsScored(
        previousWord: String,
        limit: Int = 3,
        previousTwoWord: String? = null,
        appPackage: String? = null,
        locale: String? = null
    ): List<Pair<String, Double>> = rwLock.read {
        val prevLower = previousWord.trim().lowercase()
        if (prevLower.isEmpty() || limit <= 0) return emptyList()
        val scores = linkedMapOf<String, Double>()
        val forms = linkedMapOf<String, String>()
        val cleanPkg = appPackage?.trim()?.takeIf { it.isNotEmpty() }
        val maxClock = maxOf(1L, recencyClock).toDouble()
        val targetBaseLang = locale?.let { KeyboardLocales.baseLang(it) }

        fun addContext(words: Map<String, Int>?, weight: Double) {
            if (words.isNullOrEmpty()) return
            val total = words.values.sum().toDouble() + 1.0
            for ((word, count) in words.entries) {
                val key = word.lowercase()
                forms.putIfAbsent(key, word)
                val prob = count.toDouble() / total
                scores[key] = (scores[key] ?: 0.0) + weight * prob
            }
        }

        val prev2Lower = previousTwoWord?.trim()?.lowercase().orEmpty()
        if (prev2Lower.isNotEmpty()) {
            addContext(learnedTrigrams["$prev2Lower $prevLower"], 0.62)
        }
        addContext(cleanPkg?.let { perAppBigrams[it]?.get(prevLower) }, 0.22)
        addContext(learnedBigrams[prevLower], 0.12)

        if (scores.isEmpty()) return emptyList()

        // Smooth interpolation with recency decay, unigram frequency prior, and bilingual language affinity
        for (key in scores.keys) {
            val recencyRatio = (wordRecency[key] ?: 0L).toDouble() / maxClock
            val unigramForm = learnedUnigramsLower[key]
            val uniCount = unigramForm?.let { learnedUnigrams[it] } ?: 0
            val prior = kotlin.math.ln1p(uniCount.toDouble()) * 0.008
            val langFactor = if (targetBaseLang != null) {
                val langMap = learnedWordLocales[key]
                if (!langMap.isNullOrEmpty()) {
                    val total = langMap.values.sum().coerceAtLeast(1)
                    val share = (langMap[targetBaseLang] ?: 0).toDouble() / total.toDouble()
                    when {
                        share >= 0.5 -> 1.18
                        share == 0.0 && total >= 2 -> 0.45
                        else -> 0.90
                    }
                } else 1.0
            } else 1.0
            scores[key] = ((scores[key] ?: 0.0) + recencyRatio * 0.04 + prior) * langFactor
        }

        return scores.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Double>> { it.value }
                    .thenByDescending { wordRecency[it.key] ?: 0L }
            )
            .take(limit)
            .map { (key, score) ->
                (dominantMidSentenceForm(key) ?: forms.getValue(key)) to score
            }
    }

    /**
     * Returns confirmed user sentence-start words (requiring count >= 2 or custom word status
     * so single-occurrence typos never pollute sentence starts), blending per-app and global priors.
     */
    fun predictSentenceStartWords(
        limit: Int = 3,
        appPackage: String? = null,
        locale: String? = null
    ): List<String> = rwLock.read {
        if (limit <= 0) return emptyList()
        val scores = linkedMapOf<String, Double>()
        val forms = linkedMapOf<String, String>()
        val cleanPkg = appPackage?.trim()?.takeIf { it.isNotEmpty() }
        val maxClock = maxOf(1L, recencyClock).toDouble()
        val targetBaseLang = locale?.let { KeyboardLocales.baseLang(it) }

        fun accumulate(map: Map<String, Int>?, weight: Double) {
            if (map.isNullOrEmpty()) return
            val total = map.values.sum().toDouble() + 1.0
            for ((word, count) in map) {
                val lower = word.lowercase()
                if (count < 2 && !customWordsLower.containsKey(lower)) continue
                forms.putIfAbsent(lower, word)
                val langFactor = if (targetBaseLang != null) {
                    val langMap = learnedWordLocales[lower]
                    if (!langMap.isNullOrEmpty()) {
                        val langTotal = langMap.values.sum().coerceAtLeast(1)
                        val share = (langMap[targetBaseLang] ?: 0).toDouble() / langTotal.toDouble()
                        if (share >= 0.5) 1.20 else if (share == 0.0 && langTotal >= 2) 0.50 else 1.0
                    } else 1.0
                } else 1.0
                scores[lower] = (scores[lower] ?: 0.0) + weight * (count.toDouble() / total) * langFactor
            }
        }

        accumulate(cleanPkg?.let { perAppSentenceStarts[it] }, 2.5)
        accumulate(sentenceStartWords, 1.0)
        if (scores.isEmpty()) return emptyList()

        return scores.entries
            .sortedByDescending { (k, v) -> v + ((wordRecency[k] ?: 0L).toDouble() / maxClock) * 0.1 }
            .take(limit)
            .map { (k, _) -> forms.getValue(k) }
    }

    fun listCustomWords(): List<Pair<String, Int>> = rwLock.read {
        customWords.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    fun listTopLearnedWords(limit: Int = 40): List<Pair<String, Int>> = rwLock.read {
        learnedUnigrams.entries.sortedByDescending { it.value }.take(limit).map { it.key to it.value }
    }

    fun listRejectedCorrections(): List<String> = rwLock.read {
        rejectedCorrections.sorted()
    }

    fun listShortcuts(): List<Pair<String, String>> = rwLock.read {
        shortcuts.entries.sortedBy { it.key }.map { it.key to it.value }
    }

    fun exportJson(): String = rwLock.read {
        CustomDictionaryParser.exportToJson(
            words = customWords,
            shortcuts = shortcuts,
            learnedUnigrams = learnedUnigrams,
            entryLocales = entryLocales
        )
    }

    fun exportGboardTsv(defaultLocaleTag: String = "de-DE"): String = rwLock.read {
        CustomDictionaryParser.exportToGboardTsv(
            words = customWords,
            shortcuts = shortcuts,
            learnedUnigrams = learnedUnigrams,
            defaultLocaleTag = defaultLocaleTag,
            entryLocales = entryLocales
        )
    }

    fun exportGboardZip(outputStream: OutputStream, defaultLocaleTag: String = "de-DE"): Int = rwLock.read {
        CustomDictionaryParser.exportToGboardZip(
            outputStream = outputStream,
            words = customWords,
            shortcuts = shortcuts,
            learnedUnigrams = learnedUnigrams,
            defaultLocaleTag = defaultLocaleTag,
            entryLocales = entryLocales
        )
    }

    fun clearLearnedData() = rwLock.write {
        learnedUnigrams.clear()
        learnedUnigramsLower.clear()
        midSentenceCaseCounts.clear()
        wordRecency.clear()
        learnedBigrams.clear()
        learnedTrigrams.clear()
        sentenceStartWords.clear()
        perAppSentenceStarts.clear()
        learnedWordLocales.clear()
        learnedEmojis.clear()
        perAppUnigrams.clear()
        perAppBigrams.clear()
        perAppTones.clear()
        learnedCorrections.clear()
        learnedCorrectionVotes.clear()
        voiceCorrections.clear()
        recentEmojis.clear()
        rejectedCorrections.clear()
        rejectedCorrectionPairs.clear()
        blockedWords.clear()
        learnedProfileFields.clear()
        perAppProfileChoices.clear()
        rebuildPrefixIndex()
        saveToDisk()
    }

    /** Clears ALL custom words, shortcuts, snippets, and learned data (for full local data wipe). */
    fun clearAllData() {
        val json = rwLock.write {
            pendingFlush?.cancel(false)
            pendingFlush = null
            customWords.clear()
            customWordsLower.clear()
            shortcuts.clear()
            entryLocales.clear()
            snippets.clear()
            learnedUnigrams.clear()
            learnedUnigramsLower.clear()
            midSentenceCaseCounts.clear()
            wordRecency.clear()
            recencyClock = 0L
            learnedBigrams.clear()
            learnedTrigrams.clear()
            sentenceStartWords.clear()
            perAppSentenceStarts.clear()
            learnedWordLocales.clear()
            learnedEmojis.clear()
            perAppUnigrams.clear()
            perAppBigrams.clear()
            perAppTones.clear()
            learnedCorrections.clear()
            learnedCorrectionVotes.clear()
            voiceCorrections.clear()
            recentEmojis.clear()
            rejectedCorrections.clear()
            rejectedCorrectionPairs.clear()
            blockedWords.clear()
            learnedProfileFields.clear()
            perAppProfileChoices.clear()
            rebuildPrefixIndex()
            dirty = false
            serializeStateLocked()
        }
        storageFile?.let { file ->
            writeSnapshot(file, json)
        }
    }

    fun clearCustomWords() = rwLock.write {
        customWords.clear()
        customWordsLower.clear()
        val shortcutKeys = shortcuts.keys
        entryLocales.keys.retainAll { it in shortcutKeys }
        rebuildPrefixIndex()
        saveToDisk()
    }

    fun stats(): DictionaryStats = rwLock.read {
        val bigramPairs = learnedBigrams.values.sumOf { it.size }
        val trigramPairs = learnedTrigrams.values.sumOf { it.size }
        return DictionaryStats(
            customWordCount = customWords.size,
            shortcutCount = shortcuts.size,
            snippetCount = snippets.size,
            learnedWordCount = learnedUnigrams.size,
            learnedBigramCount = bigramPairs,
            learnedTrigramCount = trigramPairs,
            perAppProfileCount = perAppUnigrams.size,
            rejectedCount = rejectedCorrections.size,
            voiceCorrectionCount = voiceCorrections.size
        )
    }

    private fun seedDefaultShortcutsIfEmpty() {
        if (shortcuts.isEmpty()) {
            shortcuts["mfg"] = "Mit freundlichen Grüßen"
            shortcuts["lg"] = "Liebe Grüße"
            shortcuts["vg"] = "Viele Grüße"
            shortcuts["br"] = "Best regards"
            shortcuts["omw"] = "On my way!"
        }
    }

    private fun seedDefaultSnippetsIfEmpty() {
        if (snippets.isEmpty()) {
            snippets += TextSnippet(
                id = "default_sig",
                trigger = "/sig",
                title = "Signatur",
                body = "Viele Grüße\n{NAME}\n{EMAIL}"
            )
            snippets += TextSnippet(
                id = "default_termin",
                trigger = "/termin",
                title = "Termin-Vorschlag",
                body = "Hallo,\nwie wäre es am {WOCHENTAG}, {DATUM} um {ZEIT} Uhr?\nViele Grüße\n{NAME}"
            )
            snippets += TextSnippet(
                id = "default_meeting_en",
                trigger = "/meet",
                title = "Meeting Reply (EN)",
                body = "Hi,\nLet's connect on {DATE} ({WEEK}) at {TIME}.\nBest,\n{NAME}"
            )
        }
    }

    private fun trimUnigramsIfNeeded() {
        if (learnedUnigrams.size <= MAX_UNIGRAMS) return
        val maxClock = maxOf(1L, recencyClock)
        // LFU + LRU hybrid eviction: protect recently typed personal words even if count is still low.
        val toRemove = learnedUnigrams.entries
            .sortedBy { (word, count) ->
                val rec = wordRecency[word.lowercase()] ?: 0L
                count * 10L + (rec * 25L / maxClock)
            }
            .take(learnedUnigrams.size - MAX_UNIGRAMS)
            .map { it.key }
        toRemove.forEach { key ->
            learnedUnigrams.remove(key)
            if (!customWords.containsKey(key)) unindexWord(key)
            val lower = key.lowercase()
            learnedUnigramsLower.remove(lower)
            midSentenceCaseCounts.remove(lower)
            wordRecency.remove(lower)
            learnedWordLocales.remove(lower)
        }
    }

    private fun trimSubMap(map: MutableMap<String, Int>, maxSize: Int) {
        if (map.size <= maxSize) return
        val lowest = map.entries.minByOrNull { it.value }?.key
        if (lowest != null) map.remove(lowest)
    }

    private inline fun <K, V> touchOrPutLru(map: LinkedHashMap<K, V>, key: K, create: () -> V): V {
        val existing = map.remove(key)
        val value = existing ?: create()
        map[key] = value
        return value
    }

    private fun <V> trimOuterMap(map: MutableMap<String, V>, maxSize: Int) {
        if (map.size <= maxSize) return
        // Prefer LFU eviction (lowest total frequency) for count maps, breaking ties by LRU order;
        // fall back to LRU oldest key (head of LinkedHashMap maintained by touchOrPutLru) for non-count maps.
        var victimKey: String? = null
        var lowestScore = Long.MAX_VALUE
        var hasNumericScores = false
        for ((k, v) in map) {
            if (v is Map<*, *>) {
                var sum = 0L
                for (subVal in v.values) {
                    if (subVal is Int) {
                        sum += subVal
                        hasNumericScores = true
                    } else if (subVal is Map<*, *>) {
                        for (innerVal in subVal.values) {
                            if (innerVal is Int) {
                                sum += innerVal
                                hasNumericScores = true
                            }
                        }
                    }
                }
                if (hasNumericScores && sum < lowestScore) {
                    lowestScore = sum
                    victimKey = k
                }
            }
        }
        val toRemove = if (hasNumericScores && victimKey != null) victimKey else map.keys.firstOrNull()
        if (toRemove != null) map.remove(toRemove)
    }

    private fun loadFromDisk(mergeWithExisting: Boolean = false) {
        val file = storageFile ?: return
        if (!file.isFile) return
        val decoded = com.tapwing.keyboard.data.EncryptedFileStore.readDecrypted(file, codec) ?: return
        val root = runCatching { JSONObject(decoded.plaintext) }.getOrNull() ?: return
        val modMs = file.lastModified()
        rwLock.write {
            runCatching {
                if (!mergeWithExisting) {
                    customWords.clear()
                    customWordsLower.clear()
                }
                root.optJSONObject("customWords")?.let { obj ->
                    obj.keys().forEach { k ->
                        val v = obj.optInt(k, 10)
                        if (!mergeWithExisting || !customWords.containsKey(k)) {
                            customWords[k] = v
                            customWordsLower[k.lowercase()] = k
                        }
                    }
                }

                root.optJSONObject("shortcuts")?.let { obj ->
                    if (!mergeWithExisting) shortcuts.clear()
                    obj.keys().forEach { k ->
                        val v = obj.optString(k, "")
                        if (v.isNotEmpty() && (!mergeWithExisting || !shortcuts.containsKey(k))) {
                            shortcuts[k] = v
                        }
                    }
                    if (shortcuts.isEmpty()) seedDefaultShortcutsIfEmpty()
                }

                if (!mergeWithExisting) {
                    learnedUnigrams.clear()
                    learnedUnigramsLower.clear()
                }
                root.optJSONObject("learnedUnigrams")?.let { obj ->
                    obj.keys().forEach { k ->
                        val diskCount = obj.optInt(k, 1)
                        val existing = learnedUnigrams[k]
                        learnedUnigrams[k] = if (mergeWithExisting && existing != null) {
                            (existing + diskCount).coerceAtMost(50_000)
                        } else {
                            diskCount
                        }
                        learnedUnigramsLower[k.lowercase()] = k
                    }
                }

            midSentenceCaseCounts.clear()
            root.optJSONObject("midSentenceCases")?.let { obj ->
                obj.keys().forEach { lower ->
                    val sub = obj.optJSONObject(lower) ?: return@forEach
                    val map = linkedMapOf<String, Int>()
                    sub.keys().forEach { form -> map[form] = sub.optInt(form, 1) }
                    if (map.isNotEmpty()) midSentenceCaseCounts[lower] = map
                }
            }

            wordRecency.clear()
            recencyClock = root.optLong("recencyClock", 0L)
            root.optJSONObject("wordRecency")?.let { obj ->
                obj.keys().forEach { k ->
                    val v = obj.optLong(k, 0L)
                    if (v > 0L) {
                        wordRecency[k] = v
                        if (v > recencyClock) recencyClock = v
                    }
                }
            }

            learnedBigrams.clear()
            root.optJSONObject("learnedBigrams")?.let { obj ->
                obj.keys().forEach { prev ->
                    val sub = obj.optJSONObject(prev) ?: return@forEach
                    val map = linkedMapOf<String, Int>()
                    sub.keys().forEach { next -> map[next] = sub.optInt(next, 1) }
                    if (map.isNotEmpty()) learnedBigrams[prev] = map
                }
            }

            learnedTrigrams.clear()
            root.optJSONObject("learnedTrigrams")?.let { obj ->
                obj.keys().forEach { ctx ->
                    val sub = obj.optJSONObject(ctx) ?: return@forEach
                    val map = linkedMapOf<String, Int>()
                    sub.keys().forEach { next -> map[next] = sub.optInt(next, 1) }
                    if (map.isNotEmpty()) learnedTrigrams[ctx] = map
                }
            }

            learnedEmojis.clear()
            root.optJSONObject("learnedEmojis")?.let { obj ->
                obj.keys().forEach { word ->
                    val sub = obj.optJSONObject(word) ?: return@forEach
                    val map = linkedMapOf<String, Int>()
                    sub.keys().forEach { emoji -> map[emoji] = sub.optInt(emoji, 1) }
                    if (map.isNotEmpty()) learnedEmojis[word] = map
                }
            }

            perAppUnigrams.clear()
            root.optJSONObject("perAppUnigrams")?.let { obj ->
                obj.keys().forEach { pkg ->
                    val sub = obj.optJSONObject(pkg) ?: return@forEach
                    val map = linkedMapOf<String, Int>()
                    sub.keys().forEach { w -> map[w] = sub.optInt(w, 1) }
                    if (map.isNotEmpty()) perAppUnigrams[pkg] = map
                }
            }

            perAppBigrams.clear()
            root.optJSONObject("perAppBigrams")?.let { obj ->
                obj.keys().forEach { pkg ->
                    val headsObj = obj.optJSONObject(pkg) ?: return@forEach
                    val headMap = linkedMapOf<String, LinkedHashMap<String, Int>>()
                    headsObj.keys().forEach { prev ->
                        val follObj = headsObj.optJSONObject(prev) ?: return@forEach
                        val follMap = linkedMapOf<String, Int>()
                        follObj.keys().forEach { next -> follMap[next] = follObj.optInt(next, 1) }
                        if (follMap.isNotEmpty()) headMap[prev] = follMap
                    }
                    if (headMap.isNotEmpty()) perAppBigrams[pkg] = headMap
                }
            }

            sentenceStartWords.clear()
            root.optJSONObject("sentenceStartWords")?.let { obj ->
                obj.keys().forEach { w ->
                    val count = obj.optInt(w, 1)
                    if (count > 0) sentenceStartWords[w] = count
                }
            }

            perAppSentenceStarts.clear()
            root.optJSONObject("perAppSentenceStarts")?.let { obj ->
                obj.keys().forEach { pkg ->
                    val sub = obj.optJSONObject(pkg) ?: return@forEach
                    val map = linkedMapOf<String, Int>()
                    sub.keys().forEach { w ->
                        val count = sub.optInt(w, 1)
                        if (count > 0) map[w] = count
                    }
                    if (map.isNotEmpty()) perAppSentenceStarts[pkg] = map
                }
            }

            learnedWordLocales.clear()
            root.optJSONObject("learnedWordLocales")?.let { obj ->
                obj.keys().forEach { w ->
                    val sub = obj.optJSONObject(w) ?: return@forEach
                    val map = linkedMapOf<String, Int>()
                    sub.keys().forEach { lang ->
                        val count = sub.optInt(lang, 1)
                        if (count > 0) map[lang] = count
                    }
                    if (map.isNotEmpty()) learnedWordLocales[w] = map
                }
            }

            learnedCorrections.clear()
            root.optJSONObject("learnedCorrections")?.let { obj ->
                obj.keys().forEach { k ->
                    val v = obj.optString(k, "").trim()
                    if (v.isNotEmpty()) learnedCorrections[k] = v
                }
            }

            learnedCorrectionVotes.clear()
            root.optJSONObject("learnedCorrectionVotes")?.let { obj ->
                obj.keys().forEach { k ->
                    val sub = obj.optJSONObject(k) ?: return@forEach
                    val map = linkedMapOf<String, Int>()
                    sub.keys().forEach { chosen ->
                        val count = sub.optInt(chosen, 1)
                        if (count > 0) map[chosen] = count
                    }
                    if (map.isNotEmpty()) learnedCorrectionVotes[k] = map
                }
            }

            voiceCorrections.clear()
            root.optJSONObject("voiceCorrections")?.let { obj ->
                obj.keys().forEach { k ->
                    val v = obj.optString(k, "").trim()
                    if (v.isNotEmpty()) voiceCorrections[k] = v
                }
            }

            recentEmojis.clear()
            root.optJSONArray("recentEmojis")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val e = arr.optString(i, "").trim()
                    if (e.isNotEmpty()) recentEmojis += e
                }
            }

            perAppTones.clear()
            root.optJSONObject("perAppTones")?.let { obj ->
                obj.keys().forEach { pkg ->
                    val tone = obj.optString(pkg, "").trim()
                    if (tone.isNotEmpty()) perAppTones[pkg] = tone
                }
            }

            root.optJSONArray("snippets")?.let { arr ->
                snippets.clear()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val trig = o.optString("trigger", "").trim()
                    val body = o.optString("body", "")
                    if (trig.isNotEmpty() && body.isNotEmpty()) {
                        snippets += TextSnippet(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            trigger = trig,
                            title = o.optString("title", trig),
                            body = body
                        )
                    }
                }
                if (snippets.isEmpty()) seedDefaultSnippetsIfEmpty()
            }

            entryLocales.clear()
            root.optJSONObject("entryLocales")?.let { obj ->
                obj.keys().forEach { k ->
                    val loc = obj.optString(k, "").trim()
                    if (loc.isNotEmpty()) entryLocales[k.lowercase()] = loc
                }
            }

            if (!mergeWithExisting) {
                rejectedCorrections.clear()
                rejectedCorrectionPairs.clear()
            }
            root.optJSONArray("rejected")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i, "")
                    if (v.isNotEmpty()) rejectedCorrections += v
                }
            }
            root.optJSONArray("rejectedPairs")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i, "")
                    if (v.isNotEmpty()) rejectedCorrectionPairs += v
                }
            }

            if (!mergeWithExisting) blockedWords.clear()
            root.optJSONArray("blockedWords")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i, "").trim().lowercase()
                    if (v.isNotEmpty()) blockedWords += v
                }
            }

            learnedProfileFields.clear()
            root.optJSONObject("learnedProfileFields")?.let { obj ->
                obj.keys().forEach { typeName ->
                    val sub = obj.optJSONObject(typeName) ?: return@forEach
                    val map = linkedMapOf<String, Int>()
                    sub.keys().forEach { value ->
                        val v = value.trim()
                        if (v.isNotEmpty()) map[v] = sub.optInt(value, 1)
                    }
                    if (map.isNotEmpty()) learnedProfileFields[typeName] = map
                }
            }

            perAppProfileChoices.clear()
            root.optJSONObject("perAppProfileChoices")?.let { obj ->
                obj.keys().forEach { pkg ->
                    val sub = obj.optJSONObject(pkg) ?: return@forEach
                    val map = linkedMapOf<String, String>()
                    sub.keys().forEach { typeName ->
                        val chosen = sub.optString(typeName, "").trim()
                        if (chosen.isNotEmpty()) map[typeName] = chosen
                    }
                    if (map.isNotEmpty()) perAppProfileChoices[pkg] = map
                }
            }

                rebuildPrefixIndex()
                lastLoadedModMs = modMs
            }
        }
        if (decoded.wasLegacyPlaintext) {
            saveToDisk()
        }
    }

    fun flush() {
        val file = storageFile ?: return
        val json: String? = rwLock.write {
            pendingFlush?.cancel(false)
            pendingFlush = null
            if (!dirty) return@write null
            dirty = false
            serializeStateLocked()
        }
        if (json != null) {
            writeSnapshot(file, json)
        }
    }

    private fun saveToDisk() {
        val file = storageFile ?: return
        dirty = true
        if (synchronousPersistence) {
            pendingFlush?.cancel(false)
            pendingFlush = null
            val json = serializeStateLocked()
            dirty = false
            writeSnapshot(file, json)
            return
        }
        pendingFlush?.cancel(false)
        pendingFlush = ioExecutor.schedule({
            val json = rwLock.read {
                if (!dirty) return@schedule
                dirty = false
                serializeStateLocked()
            }
            writeSnapshot(file, json)
        }, PERSIST_DEBOUNCE_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private fun writeSnapshot(file: File, json: String) {
        if (com.tapwing.keyboard.data.EncryptedFileStore.writeEncryptedAtomically(file, json, codec, tempPrefix = "dict-")) {
            lastLoadedModMs = file.lastModified()
        }
    }

    private fun serializeStateLocked(): String {
        val root = JSONObject()

        root.put("customWords", JSONObject().apply {
            customWords.forEach { (k, v) -> put(k, v) }
        })
        root.put("shortcuts", JSONObject().apply {
            shortcuts.forEach { (k, v) -> put(k, v) }
        })
        root.put("entryLocales", JSONObject().apply {
            entryLocales.forEach { (k, v) -> put(k, v) }
        })
        root.put("learnedUnigrams", JSONObject().apply {
            learnedUnigrams.forEach { (k, v) -> put(k, v) }
        })
        root.put("midSentenceCases", JSONObject().apply {
            midSentenceCaseCounts.forEach { (lower, sub) ->
                put(lower, JSONObject().apply { sub.forEach { (f, c) -> put(f, c) } })
            }
        })
        root.put("recencyClock", recencyClock)
        root.put("wordRecency", JSONObject().apply {
            wordRecency.forEach { (k, v) -> put(k, v) }
        })
        root.put("learnedBigrams", JSONObject().apply {
            learnedBigrams.forEach { (prev, sub) ->
                put(prev, JSONObject().apply { sub.forEach { (next, count) -> put(next, count) } })
            }
        })
        root.put("learnedTrigrams", JSONObject().apply {
            learnedTrigrams.forEach { (ctx, sub) ->
                put(ctx, JSONObject().apply { sub.forEach { (next, count) -> put(next, count) } })
            }
        })
        root.put("learnedEmojis", JSONObject().apply {
            learnedEmojis.forEach { (w, sub) ->
                put(w, JSONObject().apply { sub.forEach { (e, c) -> put(e, c) } })
            }
        })
        root.put("perAppUnigrams", JSONObject().apply {
            perAppUnigrams.forEach { (pkg, sub) ->
                put(pkg, JSONObject().apply { sub.forEach { (w, c) -> put(w, c) } })
            }
        })
        root.put("perAppBigrams", JSONObject().apply {
            perAppBigrams.forEach { (pkg, heads) ->
                put(pkg, JSONObject().apply {
                    heads.forEach { (prev, sub) ->
                        put(prev, JSONObject().apply { sub.forEach { (next, c) -> put(next, c) } })
                    }
                })
            }
        })
        root.put("sentenceStartWords", JSONObject().apply {
            sentenceStartWords.forEach { (w, c) -> put(w, c) }
        })
        root.put("perAppSentenceStarts", JSONObject().apply {
            perAppSentenceStarts.forEach { (pkg, sub) ->
                put(pkg, JSONObject().apply { sub.forEach { (w, c) -> put(w, c) } })
            }
        })
        root.put("learnedWordLocales", JSONObject().apply {
            learnedWordLocales.forEach { (w, sub) ->
                put(w, JSONObject().apply { sub.forEach { (lang, c) -> put(lang, c) } })
            }
        })
        root.put("learnedCorrections", JSONObject().apply {
            learnedCorrections.forEach { (k, v) -> put(k, v) }
        })
        root.put("learnedCorrectionVotes", JSONObject().apply {
            learnedCorrectionVotes.forEach { (k, sub) ->
                put(k, JSONObject().apply { sub.forEach { (chosen, c) -> put(chosen, c) } })
            }
        })
        root.put("voiceCorrections", JSONObject().apply {
            voiceCorrections.forEach { (k, v) -> put(k, v) }
        })
        root.put("recentEmojis", JSONArray().apply {
            recentEmojis.forEach { put(it) }
        })
        root.put("perAppTones", JSONObject().apply {
            perAppTones.forEach { (pkg, tone) -> put(pkg, tone) }
        })
        root.put("snippets", JSONArray().apply {
            snippets.forEach { s ->
                put(JSONObject().apply {
                    put("id", s.id)
                    put("trigger", s.trigger)
                    put("title", s.title)
                    put("body", s.body)
                })
            }
        })
        root.put("rejected", JSONArray().apply {
            rejectedCorrections.forEach { put(it) }
        })
        root.put("rejectedPairs", JSONArray().apply {
            rejectedCorrectionPairs.forEach { put(it) }
        })
        root.put("blockedWords", JSONArray().apply {
            blockedWords.forEach { put(it) }
        })
        root.put("learnedProfileFields", JSONObject().apply {
            learnedProfileFields.forEach { (typeName, sub) ->
                put(typeName, JSONObject().apply { sub.forEach { (v, c) -> put(v, c) } })
            }
        })
        root.put("perAppProfileChoices", JSONObject().apply {
            perAppProfileChoices.forEach { (pkg, sub) ->
                put(pkg, JSONObject().apply { sub.forEach { (t, v) -> put(t, v) } })
            }
        })
        return root.toString()
    }

    companion object {
        private const val PERSIST_DEBOUNCE_MS = 1_500L
        private const val MAX_UNIGRAMS = 8_000
        private const val MAX_BIGRAM_HEADS = 3_000
        private const val MAX_FOLLOWERS_PER_HEAD = 30
        private const val MAX_TRIGRAM_CONTEXTS = 2_000
        private const val MAX_TRIGRAM_FOLLOWERS = 15
        private const val MAX_SENTENCE_START_WORDS = 300
        private const val MAX_APP_PROFILES = 40
        private const val MAX_PER_APP_WORDS = 200
        private const val MAX_PER_APP_BIGRAMS = 250
        private const val MAX_LEARNED_CORRECTIONS = 300
        private const val MAX_VOICE_CORRECTIONS = 300
        private const val MAX_RECENT_EMOJIS = 28
        private const val MAX_PROFILE_VALUES_PER_TYPE = 6

        private val BATCH_SENTENCE_SPLIT_REGEX = Regex("""[.!?\n]+""")
        private val BATCH_WORD_REGEX = Regex("""[\p{L}][\p{L}'-]*""")
        private val TRAILING_INFLECTION_CHARS = setOf('a', 'e', 'i', 'l', 'n', 'r', 's')
        private val PROTECTED_DISTINCT_WORDS = setOf(
            // Confusable proper names & everyday German nouns/adjectives (Issue #108)
            "manuel", "mandel", "manuell", "manuelle", "manuellen", "manueller", "manuelles",
            "manuela", "emanuel", "daniel", "daniela", "martin", "martina", "stefan", "stefanie",
            "michael", "michaela", "christian", "christiane", "thomas", "lukas", "julia", "julius",
            "tobias", "florian", "andreas", "sebastian", "alexander", "alexandra", "katharina",
            "wieder", "wider", "seite", "saite", "mahlen", "malen", "wagen", "waagen",
            "stadt", "staat", "leere", "lehre", "weise", "waise", "mine", "miene",
            "style", "stile"
        )

        private val ioExecutor = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "tapwing-dict-io").apply { isDaemon = true }
        }
        private val stores = mutableMapOf<String, AdaptiveDictionaryStore>()

        private const val DICT_FILE_NAME = "tapwing_dictionary_state.json"

        @Synchronized
        fun createForContext(context: Context): AdaptiveDictionaryStore {
            val appCtx = context.applicationContext
            // Learned words, bigrams, and profile values contain sensitive user text and MUST live
            // in Credential-Encrypted storage (unavailable before device unlock / Direct Boot).
            if (!com.tapwing.keyboard.data.TapwingPreferencesRepository.isUserUnlocked(appCtx)) {
                return AdaptiveDictionaryStore(storageFile = null, synchronousPersistence = false)
            }
            val ceFile = File(appCtx.filesDir, DICT_FILE_NAME)
            runCatching {
                val deCtx = ContextCompat.createDeviceProtectedStorageContext(appCtx)
                if (deCtx != null && deCtx.filesDir != appCtx.filesDir) {
                    val legacyDeFile = File(deCtx.filesDir, DICT_FILE_NAME)
                    if (legacyDeFile.isFile) {
                        com.tapwing.keyboard.data.StorageMigration.migrateDeFileToCe(legacyDeFile, ceFile)
                    }
                }
            }
            return stores.getOrPut(ceFile.absolutePath) {
                AdaptiveDictionaryStore(
                    storageFile = ceFile,
                    synchronousPersistence = false,
                    codec = com.tapwing.keyboard.data.AndroidKeyStoreFileCodec("tapwing_dictionary_v1")
                )
            }
        }
    }
}
