// SPDX-License-Identifier: MIT

package com.tapwing.keyboard.ime

import android.view.inputmethod.EditorInfo
import com.tapwing.keyboard.data.AutoCorrectStrength
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.CandidateRanker
import com.tapwing.keyboard.dictionary.KeyCenter
import com.tapwing.keyboard.dictionary.LanguageVocabularies
import com.tapwing.keyboard.dictionary.LoadedDictionaryPack
import com.tapwing.keyboard.dictionary.SpaceRepair
import com.tapwing.keyboard.dictionary.SuggestionEngine
import kotlin.math.abs

internal fun TextInputCoordinator.learnCompletedTrailingWordImpl(
    host: TextInputHost,
    target: TextTarget,
    preFetchedBefore: String? = null
) {
    val editor = host.editorSnapshot
    val prefs = host.currentPrefs
    if (editor.privateEditor || !editor.languageToolsAllowed) {
        clearDeletedWordTracking()
        return
    }
    if (!prefs.learningEnabled || prefs.incognitoMode) {
        clearDeletedWordTracking()
        return
    }
    val before = preFetchedBefore ?: target.getTextBeforeCursor(140)
    if (CandidateRanker.shouldSkipTrailingToken(before)) {
        clearDeletedWordTracking()
        return
    }
    val trailing = SuggestionEngine.extractTrailingWord(before)
    if (trailing.isEmpty()) {
        clearDeletedWordTracking()
        return
    }

    val prefixBeforeTrailing = before.dropLast(trailing.length)
    val atSentenceStart = SuggestionEngine.isAtSentenceStart(prefixBeforeTrailing, "")
    val (prev1, prev2) = SuggestionEngine.extractPreviousTwoWords(prefixBeforeTrailing)
    val dict = host.dictionaryStoreOrNull()
    val detectedLocale = SuggestionEngine.detectSentenceLocale(
        primaryLocale = prefs.activeLocale,
        secondaryLocales = secondaryLocales(prefs),
        prevWord = prev1,
        prevTwoWord = prev2,
        currentWord = trailing,
        dictionaryStore = dict
    )
    host.statsStoreOrNull()?.recordWordCompleted(editor.privateEditor || prefs.incognitoMode)
    dict?.recordTypedWord(
        word = trailing,
        previousWord = prev1.takeIf { it.isNotEmpty() },
        learningEnabled = prefs.learningEnabled,
        incognito = prefs.incognitoMode,
        previousTwoWord = prev2.takeIf { it.isNotEmpty() },
        wasSentenceStart = atSentenceStart,
        locale = detectedLocale,
        appPackage = if (prefs.perAppLearningEnabled) editor.packageName else null
    )

    // Check if the user just backspaced/deleted a word and retyped a near-spelling replacement
    maybeLearnFromManualWordReplacement(
        host = host,
        dict = dict,
        prefixBeforeReplacement = prefixBeforeTrailing,
        replacementWord = trailing,
        detectedLocale = detectedLocale
    )
}


internal fun TextInputCoordinator.maybeLearnFromManualWordReplacementImpl(
    host: TextInputHost,
    dict: AdaptiveDictionaryStore?,
    prefixBeforeReplacement: String,
    replacementWord: String,
    detectedLocale: String
) {
    val deleted = pendingDeletedWord
    val wasVoice = pendingDeletedWordWasVoice
    val expectedContext = pendingDeletedContextBefore
    clearDeletedWordTracking()
    if (dict == null || deleted == null) return
    if (expectedContext.isNotEmpty() && !prefixBeforeReplacement.endsWith(expectedContext)) return
    val prefs = host.currentPrefs
    if (!prefs.learningEnabled || prefs.incognitoMode || host.editorSnapshot.privateEditor) return
    if (!isPlausibleSpellingReplacement(deleted, replacementWord)) return

    if (wasVoice) {
        dict.recordVoiceCorrection(
            heardWord = deleted,
            correctedWord = replacementWord,
            learningEnabled = prefs.learningEnabled,
            incognito = prefs.incognitoMode
        )
    } else {
        // Only learn manual typing typo -> replacement if the deleted word is not already a standard dictionary word
        val isStandardDeleted = LanguageVocabularies.containsStandardWord(deleted, detectedLocale) ||
            host.offlinePack(detectedLocale)?.contains(deleted) == true ||
            (KeyboardLocales.baseLang(detectedLocale) == "de" &&
                SuggestionEngine.isLikelyValidGermanCompoundOrInflection(
                    deleted.lowercase(),
                    LanguageVocabularies.indexFor(detectedLocale),
                    host.offlinePack(detectedLocale),
                    dict
                ))
        if (!isStandardDeleted) {
            dict.recordChosenCorrection(
                mistypedWord = deleted,
                chosenWord = replacementWord,
                learningEnabled = prefs.learningEnabled,
                incognito = prefs.incognitoMode
            )
        }
    }
}


internal fun TextInputCoordinator.isPlausibleSpellingReplacementImpl(deleted: String, replacement: String): Boolean {
    val a = deleted.trim()
    val b = replacement.trim()
    if (a.length < 3 || b.length < 3) return false
    if (a == b) return false
    if (a.any { !it.isLetter() && it !in "'’-" } || b.any { !it.isLetter() && it !in "'’-" }) return false
    val al = a.lowercase()
    val bl = b.lowercase()
    // Pure case correction (e.g. "maier" -> "Maier" or "tapwing" -> "Tapwing") is valid!
    if (al == bl) return true
    if (abs(al.length - bl.length) > 2) return false
    val dist = SuggestionEngine.damerauLevenshtein(al, bl)
    val maxDist = if (minOf(al.length, bl.length) >= 5) 2 else 1
    if (dist !in 1..maxDist) return false
    // Guard against completely unrelated short words (require matching first letter or edit dist == 1)
    if (dist > 1 && al[0] != bl[0]) return false
    return true
}


internal fun TextInputCoordinator.noteDeletedWordCandidateImpl(
    host: TextInputHost,
    word: String,
    contextBeforeWord: String
) {
    val editor = host.editorSnapshot
    val prefs = host.currentPrefs
    if (editor.privateEditor || !editor.languageToolsAllowed || !prefs.learningEnabled || prefs.incognitoMode) {
        clearDeletedWordTracking()
        return
    }
    val clean = word.trim()
    if (clean.length < 3 || clean.any { !it.isLetter() && it !in "'’-" }) return
    pendingDeletedWord = clean
    pendingDeletedWordWasVoice = clean.lowercase() in host.lastVoiceInsertedWords()
    pendingDeletedContextBefore = contextBeforeWord.takeLast(24)
}


internal fun TextInputCoordinator.maybeAutoCorrectTrailingWordImpl(
    host: TextInputHost,
    target: TextTarget,
    preFetchedBefore: String? = null
): Pair<String, String>? {
    val editor = host.editorSnapshot
    val prefs = host.currentPrefs
    if (editor.privateEditor ||
        editor.isPasswordField ||
        editor.isEmailField ||
        !editor.interactiveTypingAllowed ||
        !prefs.autoCorrect ||
        prefs.autoCorrectStrength == AutoCorrectStrength.OFF
    ) {
        return null
    }
    val before = preFetchedBefore ?: target.getTextBeforeCursor(96)
    if (editor.isUrlField || editor.isEmailField) return null
    if (CandidateRanker.shouldSkipTrailingToken(before)) return null
    val trailing = SuggestionEngine.extractTrailingWord(before)
    if (trailing.isBlank()) return null

    val prefixBeforeTrailing = before.dropLast(trailing.length)
    val atStart = SuggestionEngine.isAtSentenceStart(before, trailing)
    val (prev1, prev2) = SuggestionEngine.extractPreviousTwoWords(prefixBeforeTrailing)
    val secondary = secondaryLocales(prefs)
    val secondaryPacks = buildMap<String, LoadedDictionaryPack> {
        for (sec in secondary) {
            host.offlinePack(sec)?.let { pack ->
                put(KeyboardLocales.baseLang(sec), pack)
            }
        }
    }
    val staticNgramTableSnapshot = staticNgramTableProvider?.invoke(prefs.activeLocale)
    val allowPersonalizedOffsets = !editor.privateEditor &&
        !editor.isPasswordField &&
        !prefs.incognitoMode &&
        (editor.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) == 0
    val tapSnapshot = if (currentWordTaps.size == trailing.length && lastLiveKeyCenters.isNotEmpty()) {
        ArrayList(currentWordTaps)
    } else {
        emptyList()
    }
    val offsetsSnapshot = if (allowPersonalizedOffsets && tapSnapshot.isNotEmpty()) {
        touchOffsetStoreProvider?.invoke()?.offsetsSnapshot(prefs.oneHandedMode).orEmpty()
    } else {
        emptyMap()
    }
    val correction = SuggestionEngine.autoCorrectionFor(
        word = trailing,
        locale = prefs.activeLocale,
        dictionaryStore = host.dictionaryStoreOrNull()?.takeUnless { prefs.incognitoMode },
        atSentenceStart = atStart,
        secondaryLocales = secondary,
        offlinePack = host.offlinePack(prefs.activeLocale),
        previousWord = prev1.takeIf { it.isNotEmpty() },
        previousTwoWord = prev2.takeIf { it.isNotEmpty() },
        appPackage = if (prefs.perAppLearningEnabled) editor.packageName else null,
        secondaryOfflinePacks = secondaryPacks,
        blockOffensiveWords = prefs.blockOffensiveWords,
        liveKeyCenters = lastLiveKeyCenters,
        bavarianEnabled = prefs.bavarianTypingEnabled,
        staticNgramTable = staticNgramTableSnapshot,
        tapSamples = tapSnapshot,
        personalTouchOffsets = offsetsSnapshot,
        autoCorrectStrength = prefs.autoCorrectStrength
    )
    if (correction != null && correction != trailing &&
        com.tapwing.keyboard.dictionary.AutoCorrectConfidencePolicy.shouldAllowSilentAutoCorrect(
            typed = trailing,
            candidate = correction,
            atSentenceStart = atStart,
            rejectedPairs = sessionRejectedCorrections
        ) &&
        target.getSelectedText().isEmpty() &&
        target.replaceTextWithSuggestionSpan(trailing.length, 0, trailing, correction, prefs.activeLocale)
    ) {
        host.statsStoreOrNull()?.recordAutocorrect(prefs.incognitoMode)
        lastAutoLearnedCorrection = AutoLearnedRecord(
            targetWord = correction,
            previousWord = prev1.takeIf { it.isNotEmpty() },
            previousTwoWord = prev2.takeIf { it.isNotEmpty() },
            appPackage = if (prefs.perAppLearningEnabled) editor.packageName else null
        )
        return trailing to correction
    }
    if (correction == null && prev1.isNotEmpty() && before.endsWith("$prev1 $trailing")) {
        val mergeFix = SpaceRepair.findAccidentalSpaceMerge(
            previousWord = prev1,
            currentWord = trailing,
            locale = prefs.activeLocale,
            offlinePack = host.offlinePack(prefs.activeLocale),
            dictionaryStore = host.dictionaryStoreOrNull()?.takeUnless { prefs.incognitoMode },
            staticNgramTable = staticNgramTableSnapshot
        )
        val originalSpan = "$prev1 $trailing"
        if (mergeFix != null &&
            (originalSpan.lowercase() to mergeFix.replacement.lowercase()) !in sessionRejectedCorrections &&
            target.getSelectedText().isEmpty() &&
            target.replaceTextWithSuggestionSpan(
                mergeFix.replaceCharCount, 0, originalSpan, mergeFix.replacement, prefs.activeLocale
            )
        ) {
            host.statsStoreOrNull()?.recordAutocorrect(prefs.incognitoMode)
            lastAutoLearnedCorrection = AutoLearnedRecord(
                targetWord = mergeFix.replacement,
                previousWord = prev2.takeIf { it.isNotEmpty() },
                previousTwoWord = null,
                appPackage = if (prefs.perAppLearningEnabled) editor.packageName else null
            )
            return originalSpan to mergeFix.replacement
        }
    }
    return null
}

