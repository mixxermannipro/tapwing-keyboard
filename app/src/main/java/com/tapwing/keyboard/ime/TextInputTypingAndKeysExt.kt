// SPDX-License-Identifier: MIT

package com.tapwing.keyboard.ime

import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import com.tapwing.keyboard.data.AutoCorrectStrength
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.dictionary.KeyCenter
import com.tapwing.keyboard.dictionary.TapSample
import com.tapwing.keyboard.dictionary.TrigramModel
import com.tapwing.keyboard.dictionary.SuggestionEngine
import com.tapwing.keyboard.ui.keyboard.KeyActionType
import com.tapwing.keyboard.ui.keyboard.KeySpec
import com.tapwing.keyboard.ui.keyboard.KeyboardLayoutPage
import com.tapwing.keyboard.ui.keyboard.KeyboardPanelMode
import com.tapwing.keyboard.ui.keyboard.ShiftState
import com.tapwing.keyboard.ui.keyboard.resolveShiftTap
import com.tapwing.keyboard.undo.UndoAnchor
import com.tapwing.keyboard.undo.UndoReason

internal fun TextInputCoordinator.handleKeyPressImpl(
    host: TextInputHost,
    target: TextTarget,
    key: KeySpec,
    output: String,
    tapX: Float = Float.NaN,
    tapY: Float = Float.NaN,
    liveKeyCenters: List<KeyCenter> = emptyList()
) {
    if (liveKeyCenters.isNotEmpty()) {
        lastLiveKeyCenters = liveKeyCenters
    }
    if (key.type == KeyActionType.CHAR && output.length == 1 && output[0].isLetter()) {
        val ch = output[0]
        if (tapX.isFinite() && tapY.isFinite()) {
            currentWordTaps += TapSample(tapX, tapY, ch)
            if (currentWordTaps.size > 48) {
                currentWordTaps.removeAt(0)
            }
            val editor = host.editorSnapshot
            val prefs = host.currentPrefs
            val noPersonalized =
                (editor.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0
            val allowOffsetLearning = !editor.privateEditor &&
                !editor.isPasswordField &&
                !prefs.incognitoMode &&
                !noPersonalized &&
                prefs.learningEnabled
            if (allowOffsetLearning) {
                var kc: KeyCenter? = null
                for (i in lastLiveKeyCenters.indices) {
                    val candidate = lastLiveKeyCenters[i]
                    if (candidate.char.equals(ch, ignoreCase = true)) {
                        kc = candidate
                        break
                    }
                }
                if (kc != null) {
                    touchOffsetStoreProvider?.invoke()?.recordTapOffset(
                        key = ch,
                        dx = tapX - kc.x,
                        dy = tapY - kc.y,
                        allowed = true,
                        handMode = prefs.oneHandedMode
                    )
                }
            }
        } else {
            currentWordTaps.clear()
        }
    } else if (key.type == KeyActionType.BACKSPACE) {
        if (currentWordTaps.isNotEmpty()) {
            currentWordTaps.removeAt(currentWordTaps.lastIndex)
        }
    } else if (key.type != KeyActionType.SHIFT) {
        currentWordTaps.clear()
    }
    host.onClearVoiceError()
    if (key.type in PASTE_DISMISS_KEYS) {
        host.onDismissRegularPasteChip()
    }
    if (key.type != KeyActionType.SPACE) {
        lastSpaceTapUptimeMs = 0L
    }
    if (key.type != KeyActionType.BACKSPACE) {
        pendingSwipeWordUndo = null
    }
    val prefs = host.currentPrefs
    when (key.type) {
        KeyActionType.SHIFT -> {
            if (tryCycleSelectedTextCase(host, target)) return
            val res = resolveShiftTap(
                currentState = host.uiState.shiftState,
                activatedByAutoCap = shiftActivatedByAutoCap,
                lastManualTapUptimeMs = lastManualShiftTapUptimeMs,
                nowUptimeMs = uptimeMsProvider(),
                lastAutoCapDismissUptimeMs = lastAutoCapDismissUptimeMs
            )
            shiftActivatedByAutoCap = res.activatedByAutoCap
            lastManualShiftTapUptimeMs = res.lastManualTapUptimeMs
            lastAutoCapDismissUptimeMs = res.lastAutoCapDismissUptimeMs
            manualShiftActive = res.nextState == ShiftState.ONCE
            host.updateUiState { it.copy(shiftState = res.nextState) }
        }
        KeyActionType.BACKSPACE -> handleBackspaceKey(host, target)
        KeyActionType.SYMBOLS_TOGGLE -> {
            finishComposing(target)
            pendingSmartUndoPair = null
            pendingSuggestionSpace = null
            val nextPage = if (host.uiState.layoutPage == KeyboardLayoutPage.LETTERS) {
                KeyboardLayoutPage.SYMBOLS
            } else {
                KeyboardLayoutPage.LETTERS
            }
            host.updateUiState {
                it.copy(
                    layoutPage = nextPage,
                    suggestions = if (nextPage == KeyboardLayoutPage.LETTERS) it.suggestions else emptyList()
                )
            }
            if (nextPage == KeyboardLayoutPage.LETTERS) {
                refreshContextAndSuggestions(host, target, force = true)
            }
        }
        KeyActionType.SYMBOLS_EXT_TOGGLE -> {
            finishComposing(target)
            pendingSmartUndoPair = null
            pendingSuggestionSpace = null
            val nextPage = if (host.uiState.layoutPage == KeyboardLayoutPage.SYMBOLS_EXT) {
                KeyboardLayoutPage.SYMBOLS
            } else {
                KeyboardLayoutPage.SYMBOLS_EXT
            }
            host.updateUiState { it.copy(layoutPage = nextPage, suggestions = emptyList()) }
        }
        KeyActionType.NUMPAD_TOGGLE -> {
            finishComposing(target)
            pendingSmartUndoPair = null
            pendingSuggestionSpace = null
            val nextPage = if (host.uiState.layoutPage == KeyboardLayoutPage.NUMPAD) {
                KeyboardLayoutPage.SYMBOLS
            } else {
                KeyboardLayoutPage.NUMPAD
            }
            host.updateUiState { it.copy(layoutPage = nextPage) }
        }
        KeyActionType.EMOJI_PANEL -> {
            finishComposing(target)
            val before = target.getTextBeforeCursor(40)
            lastWordBeforeEmoji = SuggestionEngine.extractPreviousWord(before)
            host.updateUiState { it.copy(panelMode = KeyboardPanelMode.EMOJI) }
        }
        KeyActionType.LANGUAGE_SWITCH -> {
            finishComposing(target)
            host.onToggleLocale()
        }
        KeyActionType.ENTER -> {
            finishComposing(target)
            pendingSmartUndoPair = null
            pendingSuggestionSpace = null
            maybeEmitVoiceCommitDiff(host, target, VoiceCommitDiffReason.EDIT_BOUNDARY)
            commitPendingProfileSnapshot(host)
            learnCompletedTrailingWord(host, target)
            performEditorEnterAction(host, target)
            refreshContextAndSuggestions(host, target)
        }
        KeyActionType.SPACE -> handleSpaceKey(host, target)
        KeyActionType.COMMA, KeyActionType.PERIOD, KeyActionType.CHAR -> {
            pendingSmartUndoPair = null
            var correction: Pair<String, String>? = null
            var committed = false
            val hasSelection = target.getSelectedText().isNotEmpty()
            val hasTrailingWord = target.getTextAfterCursor(1).firstOrNull()?.let(::isWordChar) == true
            if (output in PUNCTUATION_OUTPUTS) {
                finishComposing(target)
                val spaceAnchor = pendingSuggestionSpace
                val keepFrenchSpace = KeyboardLocales.baseLang(prefs.activeLocale) == "fr" &&
                    output in FRENCH_SPACE_PUNCTUATION
                val shouldDeletePendingSpace = !hasSelection && !keepFrenchSpace &&
                    spaceAnchor != null && spaceAnchor == target.readUndoAnchor() && spaceAnchor.before.endsWith(" ")
                pendingSuggestionSpace = null
                val skipFromPaste = pastedSkipAnchor != null && target.readUndoAnchor() == pastedSkipAnchor
                pastedSkipAnchor = null
                target.batchEdit {
                    if (shouldDeletePendingSpace) {
                        target.deleteSurroundingTextInCodePoints(1, 0)
                    }
                    if (!hasSelection && !hasTrailingWord && !skipFromPaste) {
                        val before = target.getTextBeforeCursor(140)
                        val activeCorrection = maybeAutoCorrectTrailingWord(host, target, before)
                        correction = activeCorrection
                        val learningBefore = if (activeCorrection != null) {
                            before.dropLast(activeCorrection.first.length) + activeCorrection.second
                        } else before
                        learnCompletedTrailingWord(host, target, learningBefore)
                    }
                    committed = target.commitText(output, 1)
                }
            } else {
                pendingSuggestionSpace = null
                val useComposing = shouldUseComposing(host.editorSnapshot) && isComposingInputChar(output)
                if (useComposing && !hasTrailingWord && !hasSelection) {
                    if (composingActive && composingWord.isNotEmpty() &&
                        target.getTextBeforeCursor(composingWord.length) != composingWord.toString()
                    ) {
                        composingWord.clear()
                        composingActive = false
                    }
                    if (!composingActive) {
                        val beforeWord = target.getTextBeforeCursor(64).takeLastWhile(::isWordChar)
                        if (beforeWord.isEmpty()) {
                            composingWord.clear()
                            composingActive = true
                        } else {
                            val start = target.getSelectionStart()
                            if (start != null && start >= beforeWord.length &&
                                target.setComposingRegion(start - beforeWord.length, start)
                            ) {
                                composingWord.clear()
                                composingWord.append(beforeWord)
                                composingActive = true
                            } else {
                                finishComposing(target)
                                composingWord.clear()
                                composingActive = false
                                committed = target.commitText(output, 1)
                            }
                        }
                    }
                    if (composingActive) {
                        composingWord.append(output)
                        committed = target.setComposingText(composingWord.toString(), 1)
                        if (!committed) {
                            composingWord.clear()
                            composingActive = false
                            committed = target.commitText(output, 1)
                        }
                    }
                } else {
                    target.finishComposingText()
                    composingWord.clear()
                    composingActive = false
                    committed = target.commitText(output, 1)
                }
            }
            val finalCorrection = correction
            if (finalCorrection != null) {
                recordAutocorrection(host, target, finalCorrection, if (committed) output else "")
            } else {
                undoManager.dismissBanner()
            }
            if (committed) {
                if (output in PUNCTUATION_OUTPUTS) {
                    maybeEmitVoiceCommitDiff(host, target, VoiceCommitDiffReason.EDIT_BOUNDARY)
                } else {
                    observeVoiceCommitText(host, target)
                }
            }
            host.statsStoreOrNull()?.recordKeystroke(
                output.length,
                host.editorSnapshot.privateEditor || prefs.incognitoMode
            )
            val nextShift = if (host.uiState.shiftState == ShiftState.ONCE) {
                manualShiftActive = false
                ShiftState.OFF
            } else {
                host.uiState.shiftState
            }
            host.updateUiState {
                it.copy(
                    proactiveUndo = undoManager.activeBanner(),
                    shiftState = nextShift
                )
            }
            refreshContextAndSuggestions(host, target)
        }
    }
}


internal fun TextInputCoordinator.performEditorEnterActionImpl(host: TextInputHost, target: TextTarget) {
    val resolved = host.resolvedImeAction
    if (resolved.insertNewlineDirectly) {
        target.commitText("\n", 1)
        return
    }
    val performed = (resolved.editorActionId != EditorInfo.IME_ACTION_UNSPECIFIED &&
        target.performEditorAction(resolved.editorActionId)) ||
        target.sendDefaultEditorAction(true)
    if (!performed) {
        if (resolved.sendEnterKeyFallback) {
            target.sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        } else if (resolved.editorActionId == EditorInfo.IME_ACTION_UNSPECIFIED || resolved.editorActionId == EditorInfo.IME_ACTION_NONE) {
            target.commitText("\n", 1)
        }
    }
}


internal fun TextInputCoordinator.tryCycleSelectedTextCaseImpl(host: TextInputHost, target: TextTarget): Boolean {
    val selected = target.getSelectedText()
    if (selected.isEmpty() || selected.none(Char::isLetter)) return false
    val cycled = SelectedTextCaseCycler.cycle(selected, host.currentPrefs.activeLocale)
    if (cycled == selected) return false
    val selectionStart = target.getSelectionStart()
    var applied = false
    target.batchEdit {
        if (target.commitText(cycled, 1)) {
            applied = true
            if (selectionStart != null) {
                target.setSelection(selectionStart, selectionStart + cycled.length)
            }
        }
    }
    return applied
}


internal fun TextInputCoordinator.handleSpaceKeyImpl(host: TextInputHost, target: TextTarget) {
    val prefs = host.currentPrefs
    val editor = host.editorSnapshot
    val now = uptimeMsProvider()
    finishComposing(target)
    val before = target.getTextBeforeCursor(140)
    val hasSelection = target.getSelectedText().isNotEmpty()
    val hasTrailingWord = target.getTextAfterCursor(1).firstOrNull()?.let(::isWordChar) == true
    pendingSuggestionSpace = null

    if (editor.languageToolsAllowed && prefs.doubleSpacePeriod && !hasSelection && !hasTrailingWord &&
        lastSpaceTapUptimeMs > 0L && (now - lastSpaceTapUptimeMs) <= doubleSpaceWindowMs &&
        before.endsWith(" ") && before.length >= 2 &&
        (before[before.length - 2].isLetterOrDigit() || before[before.length - 2] in DOUBLE_SPACE_CLOSERS) &&
        target.replaceText(1, 0, " ", ". ")
    ) {
        lastSpaceTapUptimeMs = 0L
        pendingSmartUndoPair = " " to ". "
        markSelfSelectionEdit(target)
        recordEditorUndo(host, target, "  ", ". ", UndoReason.AUTOCORRECT, host.defaultUndoLabel())
        refreshContextAndSuggestions(host, target)
        return
    }

    lastSpaceTapUptimeMs = now
    val skipFromPaste = pastedSkipAnchor != null && target.readUndoAnchor() == pastedSkipAnchor
    pastedSkipAnchor = null
    var correctedPair: Pair<String, String>? = null
    var committed = false
    target.batchEdit {
        if (!hasSelection && !hasTrailingWord && !skipFromPaste) {
            val activeCorrection = maybeAutoCorrectTrailingWord(host, target, before)
            correctedPair = activeCorrection
            val learningBefore = if (activeCorrection != null) {
                before.dropLast(activeCorrection.first.length) + activeCorrection.second
            } else before
            learnCompletedTrailingWord(host, target, learningBefore)
        }
        committed = target.commitText(" ", 1)
    }
    if (committed) {
        markSelfSelectionEdit(target)
        maybeEmitVoiceCommitDiff(host, target, VoiceCommitDiffReason.EDIT_BOUNDARY)
    }
    if (committed && SmartLayoutBehavior.shouldAutoReturnToLettersAfterSpace(host.uiState.layoutPage, before)) {
        host.updateUiState { it.copy(layoutPage = KeyboardLayoutPage.LETTERS) }
    }
    val finalCorrected = correctedPair
    if (finalCorrected != null) {
        recordAutocorrection(host, target, finalCorrected, if (committed) " " else "")
        pendingSmartUndoPair = finalCorrected.takeIf { committed }
    } else {
        val retroCorrection = if (committed && !hasSelection && !hasTrailingWord && !skipFromPaste) {
            maybeRetroactiveCorrectPreviousWord(host, target, before)
        } else {
            null
        }
        if (retroCorrection != null) {
            recordAutocorrection(host, target, retroCorrection, " ")
            pendingSmartUndoPair = retroCorrection
        } else {
            pendingSmartUndoPair = null
            undoManager.notifyUnrelatedTyping()
            host.updateUiState { it.copy(proactiveUndo = undoManager.activeBanner()) }
        }
    }
    refreshContextAndSuggestions(host, target)
}


internal fun TextInputCoordinator.maybeRetroactiveCorrectPreviousWordImpl(
    host: TextInputHost,
    target: TextTarget,
    beforeSpace: String
): Pair<String, String>? {
    val prefs = host.currentPrefs
    val editor = host.editorSnapshot
    if (editor.privateEditor ||
        editor.isPasswordField ||
        editor.isEmailField ||
        editor.isUrlField ||
        !editor.interactiveTypingAllowed ||
        !prefs.autoCorrect ||
        prefs.autoCorrectStrength != AutoCorrectStrength.NORMAL
    ) {
        return null
    }
    val committedWord = SuggestionEngine.extractTrailingWord(beforeSpace)
    if (committedWord.isBlank()) return null
    val prefixBeforeCommitted = beforeSpace.dropLast(committedWord.length)
    val (prev1, prev2) = SuggestionEngine.extractPreviousTwoWords(prefixBeforeCommitted)
    if (prev1.isBlank()) return null
    val expectedSpan = "$prev1 $committedWord"
    if (!beforeSpace.endsWith(expectedSpan)) return null
    val trigramForRetro = trigramTableIfLoadedProvider?.let { it(prefs.activeLocale) }
        ?: if (trigramTableIfLoadedProvider == null) trigramTableProvider?.invoke(prefs.activeLocale) else null
    val replacement = TrigramModel.retroactivePreviousWordCorrection(
        prevTwoWord = prev2,
        previousWord = prev1,
        committedWord = committedWord,
        locale = prefs.activeLocale,
        trigramTable = trigramForRetro,
        bigramTable = staticNgramTableProvider?.invoke(prefs.activeLocale)
    ) ?: return null
    if ((prev1.lowercase() to replacement.lowercase()) in sessionRejectedCorrections) return null
    val fullOriginal = "$expectedSpan "
    val fullReplacement = "$replacement $committedWord "
    if (target.getSelectedText().isNotEmpty()) return null
    return if (target.replaceTextWithSuggestionSpan(
            beforeLength = fullOriginal.length,
            afterLength = 0,
            original = fullOriginal,
            replacement = fullReplacement,
            localeTag = prefs.activeLocale
        )
    ) {
        host.statsStoreOrNull()?.recordAutocorrect(prefs.incognitoMode)
        expectedSpan to "$replacement $committedWord"
    } else {
        null
    }
}


internal fun TextInputCoordinator.recordAutocorrectionImpl(
    host: TextInputHost,
    target: TextTarget,
    correction: Pair<String, String>,
    delimiter: String
) {
    val (original, corrected) = correction
    recordEditorUndo(
        host = host,
        target = target,
        beforeText = original + delimiter,
        afterText = corrected + delimiter,
        reason = UndoReason.AUTOCORRECT,
        label = UndoLabels.format(host.currentPrefs.activeLocale, UndoLabelKind.UNDO_AUTOCORRECT, detail = original),
        originalCorrectionWord = original
    )
}

