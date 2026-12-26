// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.ui.keyboard.KeyboardPanelMode
import com.tapwing.keyboard.undo.UndoReason
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.LoadedDictionaryPack
import com.tapwing.keyboard.dictionary.SuggestionChip
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.ui.keyboard.KeyActionType
import com.tapwing.keyboard.ui.keyboard.KeySpec
import com.tapwing.keyboard.ui.keyboard.KeyboardLayoutPage
import com.tapwing.keyboard.ui.keyboard.ShiftState
import com.tapwing.keyboard.ui.keyboard.TextEditAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextInputCoordinatorTest {

    private class FakeTextInputHost(
        override var currentPrefs: TapwingPrefs = TapwingPrefs(autoCorrect = false, activeLocale = "en"),
        override var editorSnapshot: EditorSessionSnapshot = EditorSessionSnapshot(
            generation = 1L,
            packageName = "com.example.notes",
            inputType = InputType.TYPE_CLASS_TEXT,
            privateEditor = false,
            languageToolsAllowed = true,
            interactiveTypingAllowed = true
        ),
        private val dictStore: AdaptiveDictionaryStore? = null
    ) : TextInputHost {
        override val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        override val resolvedImeAction: ResolvedImeAction = ResolvedImeAction(
            label = editorSnapshot.imeActionLabel,
            insertNewlineDirectly = true
        )
        override var uiState: ImeUiState = ImeUiState()
        override fun updateUiState(transform: (ImeUiState) -> ImeUiState) {
            uiState = transform(uiState)
        }
        override fun dictionaryStoreOrNull(): AdaptiveDictionaryStore? = dictStore
        override fun offlinePack(locale: String): LoadedDictionaryPack? = null
        override fun statsStoreOrNull(): TypingStatsStore? = null
        override fun latestClipboardText(): String = ""
        override fun lastVoiceInsertedWords(): Set<String> = emptySet()
        override fun isUserUnlocked(): Boolean = false
        override fun onClearVoiceError() {}
        override fun onDismissRegularPasteChip() {}
        override fun onToggleLocale() {}
        override fun onResetWritingRequest() {}
        override fun defaultUndoLabel(): String = "Undo"
        fun close() = scope.cancel()
    }

    @Test
    fun doubleSpacePeriodInsertsPeriodAndSmartBackspaceRevertsToSingleSpace() {
        val target = FakeTextTarget("Hallo")
        val coord = TextInputCoordinator()

        assertTrue(coord.handleSpace(target, nowUptimeMs = 1_000L, doubleSpacePeriodEnabled = true, languageToolsAllowed = true))
        assertEquals("Hallo ", target.text)

        assertTrue(coord.handleSpace(target, nowUptimeMs = 1_250L, doubleSpacePeriodEnabled = true, languageToolsAllowed = true))
        assertEquals("Hallo. ", target.text)

        // 1-tap smart Backspace reverts ". " back to " "
        assertTrue(coord.handleBackspace(target, smartBackspaceUndo = true))
        assertEquals("Hallo ", target.text)
    }

    @Test
    fun deletingSelectedTextRecordsUndoAndSupportsFullUndoRedoCycle() {
        val target = FakeTextTarget("Hallo Welt")
        target.setSelection(6, 10) // select "Welt"
        val coord = TextInputCoordinator()

        assertTrue(coord.handleBackspace(target, smartBackspaceUndo = true))
        assertEquals("Hallo ", target.text)
        assertTrue(coord.undoManager.canUndo())

        assertTrue(coord.performUndo(target))
        assertEquals("Hallo Welt", target.text)
        assertTrue(coord.undoManager.canRedo())

        assertTrue(coord.performRedo(target))
        assertEquals("Hallo ", target.text)
    }

    @Test
    fun multiWordSwipeDeleteCombinesChunksIntoSingleUndoRestore() {
        val target = FakeTextTarget("eins zwei drei")
        val coord = TextInputCoordinator()

        assertEquals(" drei", coord.deletePreviousWordStep(target))
        assertEquals(" zwei", coord.deletePreviousWordStep(target))
        assertEquals("eins", target.text)

        val banner = coord.finishWordDeleteUndo(target, isGerman = true)
        assertNotNull(banner)
        assertEquals("2 Wörter wiederherstellen", banner?.label)

        assertTrue(coord.performUndo(target))
        assertEquals("eins zwei drei", target.text)
    }

    @Test
    fun clipboardSessionControllerEnforcesTtlAndKeepsOtpChipsOnTyping() {
        val clip = ClipboardSessionController(normalChipLifetimeMs = 20_000L, verificationCodeLifetimeMs = 90_000L)

        // Regular copy dismisses on key press
        val regular = clip.onClipboardText("Hello", timestampMs = 1_000L, nowMs = 2_000L, isVerificationCode = false)
        assertNotNull(regular)
        clip.onKeyPressedDismissRegular()
        assertNull(clip.activeChip)

        // 2FA OTP survives regular key press and expires only after 90s
        val otp = clip.onClipboardText("482910", timestampMs = 5_000L, nowMs = 6_000L, isVerificationCode = true)
        assertNotNull(otp)
        clip.onKeyPressedDismissRegular()
        assertNotNull(clip.activeChip)
        assertFalse(clip.expireIfNeeded(nowMs = 50_000L))
        assertTrue(clip.expireIfNeeded(nowMs = 100_000L))
        assertNull(clip.activeChip)
    }

    @Test
    fun composingEngineUsesComposingSpanAndFinishesOnSpace() {
        var now = 1_000L
        val host = FakeTextInputHost()
        val coord = TextInputCoordinator(uptimeMsProvider = { now })
        val target = FakeTextTarget()

        try {
            coord.handleKeyPress(host, target, KeySpec("h"), "h")
            coord.handleKeyPress(host, target, KeySpec("e"), "e")
            coord.handleKeyPress(host, target, KeySpec("l"), "l")
            assertEquals("hel", target.text)
            assertEquals("hel", target.composingText)
            assertEquals(0, target.composingStart)
            assertEquals(3, target.composingEnd)

            // Backspace trims composing word cleanly
            coord.handleKeyPress(host, target, KeySpec("⌫", type = KeyActionType.BACKSPACE), "")
            assertEquals("he", target.text)
            assertEquals("he", target.composingText)

            coord.handleKeyPress(host, target, KeySpec("y"), "y")
            assertEquals("hey", target.composingText)

            // Space commits composing text and inserts space
            now = 2_000L
            coord.handleKeyPress(host, target, KeySpec(" ", type = KeyActionType.SPACE), " ")
            assertEquals("hey ", target.text)
            assertEquals(-1, target.composingStart)
            assertEquals("", target.composingText)
        } finally {
            host.close()
        }
    }

    @Test
    fun passwordFieldCommitsDirectlyWithoutComposingSpan() {
        val controller = EditorSessionController()
        controller.updateFromRaw(
            packageName = "com.example.auth",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            imeOptions = 0
        )
        val host = FakeTextInputHost(editorSnapshot = controller.snapshot)
        val coord = TextInputCoordinator()
        val target = FakeTextTarget()

        try {
            coord.handleKeyPress(host, target, KeySpec("p"), "p")
            coord.handleKeyPress(host, target, KeySpec("w"), "w")
            assertEquals("pw", target.text)
            assertEquals(-1, target.composingStart)
            assertEquals("", target.composingText)
        } finally {
            host.close()
        }
    }

    @Test
    fun midWordCursorDoesNotCreateComposingRegionButSuggestionStillReplacesWholeWord() {
        val host = FakeTextInputHost()
        val coord = TextInputCoordinator()
        val target = FakeTextTarget("computar", initialCursor = 8)

        try {
            // User taps between 't' and 'a' -> "comput|ar". No composing region
            // may be created here (Issue #139): on real editors
            // finishComposingText() moves the cursor to the end of the region,
            // so the next Backspace / typed char would act at the word end.
            target.setSelection(6, 6)
            coord.onSelectionChanged(host, target, oldSelStart = 8, oldSelEnd = 8, newSelStart = 6, newSelEnd = 6)
            assertEquals(-1, target.composingStart)
            assertEquals(-1, target.composingEnd)
            assertEquals("", target.composingText)

            val chip = SuggestionChip(text = "computer", replaceCharCount = 6, appendSpace = true, isCorrection = true)
            host.updateUiState { it.copy(suggestions = listOf(chip)) }
            coord.applySuggestionChip(host, target, chip)

            assertEquals("computer ", target.text)
            assertEquals(-1, target.composingStart)
        } finally {
            host.close()
        }
    }

    @Test
    fun midWordBackspaceDeletesCharBeforeCursorAndShowsUndoChip() {
        val host = FakeTextInputHost()
        val coord = TextInputCoordinator()
        // "Hallo Manuel", cursor tapped after "Manu" -> "Hallo Manu|el"
        val target = FakeTextTarget("Hallo Manuel", initialCursor = 11)

        try {
            target.setSelection(10, 10)
            coord.onSelectionChanged(host, target, oldSelStart = 11, oldSelEnd = 11, newSelStart = 10, newSelEnd = 10)
            assertEquals(-1, target.composingStart)

            coord.handleKeyPress(host, target, KeySpec("⌫", type = KeyActionType.BACKSPACE), "")
            // Must delete the 'u' before the cursor, not the final 'l'.
            assertEquals("Hallo Manel", target.text)
            assertEquals(9, target.getSelectionStart())

            // "Rückgängig machen" chip must be offered for the deleted char.
            assertTrue(coord.undoManager.canUndo())
            assertNotNull(host.uiState.proactiveUndo)

            assertTrue(coord.performUndoWithSideEffects(host, target))
            assertEquals("Hallo Manuel", target.text)
        } finally {
            host.close()
        }
    }

    @Test
    fun midWordTypingInsertsAtCursorInsteadOfWordEnd() {
        val host = FakeTextInputHost()
        val coord = TextInputCoordinator()
        val target = FakeTextTarget("Hallo Manuel", initialCursor = 11)

        try {
            target.setSelection(10, 10)
            coord.onSelectionChanged(host, target, oldSelStart = 11, oldSelEnd = 11, newSelStart = 10, newSelEnd = 10)

            coord.handleKeyPress(host, target, KeySpec("x"), "x")
            assertEquals("Hallo Manuxel", target.text)
            // Cursor sits after the inserted 'x' (position 10 -> 11).
            assertEquals(11, target.getSelectionStart())
        } finally {
            host.close()
        }
    }

    @Test
    fun textEditRedoActionRestoresUndoneDeletion() {
        val host = FakeTextInputHost()
        val coord = TextInputCoordinator()
        val target = FakeTextTarget("Hallo Welt")
        target.setSelection(6, 10)

        try {
            coord.handleKeyPress(host, target, KeySpec("⌫", type = KeyActionType.BACKSPACE), "")
            assertEquals("Hallo ", target.text)

            assertTrue(coord.performUndoWithSideEffects(host, target))
            assertEquals("Hallo Welt", target.text)

            coord.performTextEditAction(host, target, TextEditAction.REDO)
            assertEquals("Hallo ", target.text)
        } finally {
            host.close()
        }
    }

    @Test
    fun undoHistoryRemainsEmptyInSensitiveAndIncognitoEditors() {
        val sensitiveConfigs = listOf(
            // Password
            Triple(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, 0, null to null),
            // OTP
            Triple(InputType.TYPE_CLASS_NUMBER, 0, arrayOf("otp") to null),
            // Credit Card
            Triple(InputType.TYPE_CLASS_NUMBER, 0, arrayOf("creditCardNumber") to null),
            // IBAN
            Triple(InputType.TYPE_CLASS_TEXT, 0, null to "iban"),
            // IME_FLAG_NO_PERSONALIZED_LEARNING
            Triple(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING, null to null)
        )

        for ((inputType, imeOptions, hintsAndName) in sensitiveConfigs) {
            val controller = EditorSessionController()
            controller.updateFromRaw(
                packageName = "com.example.sensitive",
                inputType = inputType,
                imeOptions = imeOptions,
                fieldName = hintsAndName.second.orEmpty(),
                autofillHints = hintsAndName.first
            )
            assertTrue("Expected sensitive editor for $inputType/$imeOptions/${hintsAndName.second}", controller.snapshot.privateEditor)

            val host = FakeTextInputHost(editorSnapshot = controller.snapshot)
            val coord = TextInputCoordinator()
            val target = FakeTextTarget("secret one two")
            try {
                // 1. Direct recordEditorUndo
                coord.recordEditorUndo(host, target, "secret", "edited", UndoReason.AI_REWRITE, "Undo")
                assertFalse(coord.undoManager.canUndo())
                assertNull(coord.undoManager.activeBanner())

                // 2. Selection backspace delete
                target.setSelection(10, 14)
                coord.handleBackspaceKey(host, target)
                assertFalse(coord.undoManager.canUndo())

                // 3. Swipe word delete
                coord.deletePreviousWordStep(target)
                coord.finishBackspaceSwipe(host, target)
                assertFalse(coord.undoManager.canUndo())
                assertNull(host.uiState.proactiveUndo)

                // 4. Double-space period helper
                assertTrue(coord.handleSpace(target, 1_000L, doubleSpacePeriodEnabled = true, languageToolsAllowed = false, privateEditor = true))
                assertTrue(coord.handleSpace(target, 1_200L, doubleSpacePeriodEnabled = true, languageToolsAllowed = false, privateEditor = true))
                assertFalse(coord.undoManager.canUndo())
            } finally {
                host.close()
            }
        }

        // Also verify Incognito Mode on an ordinary editor
        val host = FakeTextInputHost(
            currentPrefs = TapwingPrefs(incognitoMode = true, autoCorrect = false, activeLocale = "en")
        )
        val coord = TextInputCoordinator()
        val target = FakeTextTarget("hello world")
        try {
            coord.recordEditorUndo(host, target, "hello", "HELLO", UndoReason.AI_REWRITE, "Undo")
            coord.deletePreviousWordStep(target)
            coord.finishBackspaceSwipe(host, target)
            assertFalse(coord.undoManager.canUndo())
            assertNull(coord.undoManager.activeBanner())
        } finally {
            host.close()
        }
    }

    @Test
    fun undoHistoryIsClearedOnNewEditorAndKeyboardHide() {
        val host = FakeTextInputHost()
        val coord = TextInputCoordinator()
        val target = FakeTextTarget("Hallo Welt")
        target.setSelection(6, 10)
        try {
            coord.handleKeyPress(host, target, KeySpec("⌫", type = KeyActionType.BACKSPACE), "")
            assertTrue(coord.undoManager.canUndo())
            assertNotNull(coord.undoManager.activeBanner())

            coord.resetForNewEditor()
            assertFalse(coord.undoManager.canUndo())
            assertFalse(coord.undoManager.canRedo())
            assertNull(coord.undoManager.activeBanner())

            val target2 = FakeTextTarget("Test Wort")
            target2.setSelection(5, 9)
            coord.handleKeyPress(host, target2, KeySpec("⌫", type = KeyActionType.BACKSPACE), "")
            assertTrue(coord.undoManager.canUndo())

            coord.clearUndoHistory()
            assertFalse(coord.undoManager.canUndo())
            assertFalse(coord.undoManager.canRedo())
            assertNull(coord.undoManager.activeBanner())
        } finally {
            host.close()
        }
    }

    @Test
    fun backspaceRecoversCleanlyWhenEditorDropsComposingSpan() {
        val host = FakeTextInputHost()
        val coord = TextInputCoordinator()
        val target = FakeTextTarget()

        try {
            coord.handleKeyPress(host, target, KeySpec("h"), "h")
            coord.handleKeyPress(host, target, KeySpec("a"), "a")
            coord.handleKeyPress(host, target, KeySpec("l"), "l")
            assertEquals("hal", target.text)

            // Simulate external editor rewriting buffer and dropping composing state
            target.replaceText(3, 0, "hal", "hx")
            coord.handleKeyPress(host, target, KeySpec("⌫", type = KeyActionType.BACKSPACE), "")

            // Must delete 'x' -> "h" instead of resurrecting stale composingWord "ha"
            assertEquals("h", target.text)
            assertEquals(-1, target.composingStart)
        } finally {
            host.close()
        }
    }

    @Test
    fun charInputCommitsDirectlyWithoutDuplicatingWhenComposingRegionUnavailable() {
        val host = FakeTextInputHost()
        val coord = TextInputCoordinator()
        val base = FakeTextTarget("alt")
        val target = object : TextTarget by base {
            override fun getSelectionStart(): Int? = null
            override fun setComposingRegion(start: Int, end: Int): Boolean = false
        }

        try {
            coord.handleKeyPress(host, target, KeySpec("e"), "e")
            assertEquals("alte", base.text)
            assertEquals(-1, base.composingStart)
        } finally {
            host.close()
        }
    }

    @Test
    fun backspaceBetweenSpacesPreventsAccidentalDoubleSpacePeriod() {
        var now = 1_000L
        val host = FakeTextInputHost(currentPrefs = TapwingPrefs(autoCorrect = false, doubleSpacePeriod = true, activeLocale = "de"))
        val coord = TextInputCoordinator(uptimeMsProvider = { now })
        val target = FakeTextTarget("Hallo")

        try {
            coord.handleKeyPress(host, target, KeySpec(" ", type = KeyActionType.SPACE), " ")
            assertEquals("Hallo ", target.text)

            now = 1_100L
            coord.handleKeyPress(host, target, KeySpec("⌫", type = KeyActionType.BACKSPACE), "")
            assertEquals("Hallo", target.text)

            now = 1_200L
            coord.handleKeyPress(host, target, KeySpec(" ", type = KeyActionType.SPACE), " ")
            assertEquals("Hallo ", target.text)

            // Fast sequence Space -> Char -> Backspace -> Space must not turn into ". " either
            now = 1_250L
            coord.handleKeyPress(host, target, KeySpec("x"), "x")
            now = 1_300L
            coord.handleKeyPress(host, target, KeySpec("⌫", type = KeyActionType.BACKSPACE), "")
            now = 1_350L
            coord.handleKeyPress(host, target, KeySpec(" ", type = KeyActionType.SPACE), " ")
            assertEquals("Hallo  ", target.text)
        } finally {
            host.close()
        }
    }

    @Test
    fun endOfWordSelectionUpdateDoesNotCreateOrphanComposingRegion() {
        val host = FakeTextInputHost()
        val coord = TextInputCoordinator()
        val target = FakeTextTarget("Hallo")

        try {
            // Selection update right at the end of an existing word (afterWord is empty)
            coord.onSelectionChanged(
                host = host,
                target = target,
                oldSelStart = 0,
                oldSelEnd = 0,
                newSelStart = 5,
                newSelEnd = 5
            )
            assertEquals(-1, target.composingStart)
            assertEquals(-1, target.composingEnd)
        } finally {
            host.close()
        }
    }

    @Test
    fun typingOverActiveSelectionReplacesSelectionCleanlyWithoutCorruptingComposingRegion() {
        val host = FakeTextInputHost()
        val coord = TextInputCoordinator()
        val target = FakeTextTarget("Hallo Welt")
        target.setSelection(6, 10) // select "Welt"

        try {
            coord.handleKeyPress(host, target, KeySpec("T"), "T")
            assertEquals("Hallo T", target.text)
            assertEquals(7, target.getSelectionStart())

            // Mid-word selection replacement: "Hallo Ma[nu]el" -> type "x" -> "Hallo Maxel"
            val midTarget = FakeTextTarget("Hallo Manuel")
            midTarget.setSelection(8, 10)
            coord.handleKeyPress(host, midTarget, KeySpec("x"), "x")
            assertEquals("Hallo Maxel", midTarget.text)
            assertEquals(9, midTarget.getSelectionStart())
        } finally {
            host.close()
        }
    }

    @Test
    fun midWordSpaceAndPunctuationSplitCleanlyWithoutDoubleSpacePeriodOrAutocorrect() {
        var now = 1_000L
        val host = FakeTextInputHost(
            currentPrefs = TapwingPrefs(autoCorrect = true, doubleSpacePeriod = true, activeLocale = "de")
        )
        val coord = TextInputCoordinator(uptimeMsProvider = { now })
        val target = FakeTextTarget("hallo", initialCursor = 3) // "hal|lo"

        try {
            coord.handleKeyPress(host, target, KeySpec(" ", type = KeyActionType.SPACE), " ")
            assertEquals("hal lo", target.text)
            assertEquals(4, target.getSelectionStart())

            // Rapid second space right before "lo" must NOT turn into ". " mid-word
            now = 1_150L
            coord.handleKeyPress(host, target, KeySpec(" ", type = KeyActionType.SPACE), " ")
            assertEquals("hal  lo", target.text)

            // Mid-word punctuation inserts cleanly at cursor without corrupting prefix
            val punctTarget = FakeTextTarget("hallo", initialCursor = 3)
            coord.handleKeyPress(host, punctTarget, KeySpec(","), ",")
            assertEquals("hal,lo", punctTarget.text)
            assertEquals(4, punctTarget.getSelectionStart())
        } finally {
            host.close()
        }
    }

    @Test
    fun resetForInputViewStartClearsStaleManualShiftState() {
        val host = FakeTextInputHost()
        val coord = TextInputCoordinator()
        val target = FakeTextTarget("hello ")

        try {
            host.updateUiState { it.copy(shiftState = ShiftState.OFF) }
            coord.handleKeyPress(host, target, KeySpec("⇧", type = KeyActionType.SHIFT), "")
            assertEquals(ShiftState.ONCE, host.uiState.shiftState)

            coord.resetForInputViewStart()
            // After input view restart, refreshContextAndSuggestions on mid-sentence text should leave shift off
            coord.refreshContextAndSuggestions(host, target, force = true)
            assertEquals(ShiftState.OFF, host.uiState.shiftState)
        } finally {
            host.close()
        }
    }

    @Test
    fun numpadToggleSwitchesBetweenSymbolsAndNumpadPages() {
        val host = FakeTextInputHost()
        val coord = TextInputCoordinator()
        val target = FakeTextTarget()

        try {
            host.updateUiState { it.copy(layoutPage = KeyboardLayoutPage.SYMBOLS) }
            coord.handleKeyPress(host, target, KeySpec("12\n34", type = KeyActionType.NUMPAD_TOGGLE), "")
            assertEquals(KeyboardLayoutPage.NUMPAD, host.uiState.layoutPage)

            coord.handleKeyPress(host, target, KeySpec("12\n34", type = KeyActionType.NUMPAD_TOGGLE), "")
            assertEquals(KeyboardLayoutPage.SYMBOLS, host.uiState.layoutPage)
        } finally {
            host.close()
        }
    }

    @Test
    fun moveCursor2DUsesDirectSelectionWhenAvailableAndFallsBackToHorizontalDpad() {
        val coord = TextInputCoordinator()
        val target = FakeTextTarget("erste zeile\nzweite zeile", initialCursor = 10)

        // Pure vertical steps must neither move cursor nor emit key events
        coord.moveCursor2D(target, dx = 0, dy = 5)
        coord.moveCursor2D(target, dx = 0, dy = -5)
        assertEquals(10, target.selStart)
        assertEquals(0, target.sentKeyEvents.size)

        // With selection offset available, horizontal movement uses direct setSelection (0 DPAD events)
        coord.moveCursor2D(target, dx = 2, dy = 3)
        assertEquals(12, target.selStart)
        assertEquals(0, target.sentKeyEvents.size)

        coord.moveCursor2D(target, dx = -3, dy = -4)
        assertEquals(9, target.selStart)
        assertEquals(0, target.sentKeyEvents.size)

        // When editor does not report selectionStart (e.g. WebView), falls back to horizontal DPAD events only
        val fallbackDelegate = FakeTextTarget("erste zeile\nzweite zeile")
        val noSelectionTarget = object : TextTarget by fallbackDelegate {
            override fun getSelectionStart(): Int? = null
        }
        coord.moveCursor2D(noSelectionTarget, dx = 2, dy = 3)
        assertEquals(4, fallbackDelegate.sentKeyEvents.size)
        coord.moveCursor2D(noSelectionTarget, dx = -1, dy = -4)
        assertEquals(6, fallbackDelegate.sentKeyEvents.size)
    }

    @Test
    fun wordDeleteSliceStopsCleanlyAtNewlineBoundary() {
        val coord = TextInputCoordinator()
        assertEquals("word", coord.findWordDeleteSlice("line1\nword"))
        assertEquals("\n", coord.findWordDeleteSlice("line1\n"))
        assertEquals("line1", coord.findWordDeleteSlice("line1"))
    }

    @Test
    fun liveSelectionBackspaceSwipeExtendsShrinksAndCommitsSingleUndo() {
        val host = FakeTextInputHost()
        val coord = TextInputCoordinator()
        val target = FakeTextTarget("eins zwei drei")

        try {
            // Swipe left 2 words -> highlights " drei" then " zwei drei" without deleting yet
            coord.adjustBackspaceSwipeSelection(target, deltaWords = -1)
            assertEquals(" drei", target.getSelectedText())
            coord.adjustBackspaceSwipeSelection(target, deltaWords = -1)
            assertEquals(" zwei drei", target.getSelectedText())

            // Slide back right 1 word -> shrinks selection back to " drei"
            coord.adjustBackspaceSwipeSelection(target, deltaWords = 1)
            assertEquals(" drei", target.getSelectedText())

            // Release commits deletion cleanly without dangling space and creates a single undo restore step
            coord.commitBackspaceSwipeSelection(host, target)
            assertEquals("eins zwei", target.text)
            assertTrue(coord.undoManager.canUndo())
            assertTrue(coord.performUndo(target))
            assertEquals("eins zwei drei", target.text)
        } finally {
            host.close()
        }
    }

    @Test
    fun backspaceSwipeSelectionSurvivesAsyncOnSelectionUpdatedAndCancelsOnExternalMove() {
        val host = FakeTextInputHost()
        val coord = TextInputCoordinator()
        val target = FakeTextTarget("Hello te")

        try {
            // Simulate Android's async onUpdateSelection firing right after each setSelection call.
            coord.adjustBackspaceSwipeSelection(target, deltaWords = -1)
            assertEquals(" te", target.getSelectedText())
            coord.onSelectionChanged(host, target, 8, 8, 5, 8, -1, -1)

            // Releasing after self-initiated onUpdateSelection must still delete the highlighted word.
            coord.commitBackspaceSwipeSelection(host, target)
            assertEquals("Hello", target.text)

            // External cursor move outside the active swipe selection must still clear it safely.
            val target2 = FakeTextTarget("one two three")
            coord.adjustBackspaceSwipeSelection(target2, deltaWords = -1)
            assertEquals(" three", target2.getSelectedText())
            coord.onSelectionChanged(host, target2, 7, 13, 1, 1, -1, -1)
            coord.commitBackspaceSwipeSelection(host, target2)
            assertEquals("one two three", target2.text)
        } finally {
            host.close()
        }
    }

    @Test
    fun textEditSelectionWrapsNavigationKeyWithShiftKeyEvents() {
        val host = FakeTextInputHost()
        host.updateUiState { it.copy(textEditSelectionActive = true) }
        val coord = TextInputCoordinator()
        val target = FakeTextTarget("abcdef")

        try {
            coord.performTextEditAction(host, target, TextEditAction.RIGHT)
            assertEquals(4, target.sentKeyEvents.size)

            host.updateUiState { it.copy(textEditSelectionActive = false) }
            target.sentKeyEvents.clear()
            coord.performTextEditAction(host, target, TextEditAction.RIGHT)
            assertEquals(2, target.sentKeyEvents.size)
        } finally {
            host.close()
        }
    }

    @Test
    fun coalescedHoldBackspaceCombinesIntoSingleUndoStep() {
        val host = FakeTextInputHost()
        val coord = TextInputCoordinator()
        val target = FakeTextTarget("Hallo Welt")

        try {
            repeat(4) { coord.handleHoldBackspaceChar(host, target) }
            assertEquals("Hallo ", target.text)
            coord.finishBackspaceSwipe(host, target)
            assertTrue(coord.undoManager.canUndo())
            assertTrue(coord.performUndo(target))
            assertEquals("Hallo Welt", target.text)
        } finally {
            host.close()
        }
    }

    @Test
    fun doubleSpacePeriodWorksAfterClosingParenthesisAndQuote() {
        val coord = TextInputCoordinator()

        val parenTarget = FakeTextTarget("Hallo (Test)")
        assertTrue(coord.handleSpace(parenTarget, nowUptimeMs = 1_000L, doubleSpacePeriodEnabled = true, languageToolsAllowed = true))
        assertTrue(coord.handleSpace(parenTarget, nowUptimeMs = 1_200L, doubleSpacePeriodEnabled = true, languageToolsAllowed = true))
        assertEquals("Hallo (Test). ", parenTarget.text)

        val quoteTarget = FakeTextTarget("Er sagte \"Hi\"")
        assertTrue(coord.handleSpace(quoteTarget, nowUptimeMs = 2_000L, doubleSpacePeriodEnabled = true, languageToolsAllowed = true))
        assertTrue(coord.handleSpace(quoteTarget, nowUptimeMs = 2_200L, doubleSpacePeriodEnabled = true, languageToolsAllowed = true))
        assertEquals("Er sagte \"Hi\". ", quoteTarget.text)
    }

    @Test
    fun selfSelectionUpdatePreservesSmartBackspaceUndoAndDoubleSpacePeriod() {
        var now = 1_000L
        val coord = TextInputCoordinator(uptimeMsProvider = { now })
        val host = FakeTextInputHost(currentPrefs = TapwingPrefs(activeLocale = "de", autoCorrect = true, doubleSpacePeriod = true))
        try {
            val target = FakeTextTarget("nciht")
            coord.handleSpaceKey(host, target)
            assertEquals("nicht ", target.text)
            // Simulate Android's async onUpdateSelection right after Tapwing's own commit
            coord.onSelectionChanged(host, target, oldSelStart = 5, oldSelEnd = 5, newSelStart = 6, newSelEnd = 6)
            // Smart Backspace undo must still restore exact typed "nciht"
            coord.handleBackspaceKey(host, target)
            assertEquals("nciht", target.text)
            // Rejected correction must NOT be re-forced on next Space (even in same session!)
            now += 1_000L
            coord.handleSpaceKey(host, target)
            assertEquals("nciht ", target.text)

            // Double-space period across async self onUpdateSelection
            val dTarget = FakeTextTarget("Hallo")
            now = 5_000L
            coord.handleSpaceKey(host, dTarget)
            coord.onSelectionChanged(host, dTarget, oldSelStart = 5, oldSelEnd = 5, newSelStart = 6, newSelEnd = 6)
            now = 5_180L
            coord.handleSpaceKey(host, dTarget)
            assertEquals("Hallo. ", dTarget.text)
        } finally {
            host.close()
        }
    }

    @Test
    fun moveCursor2DStepsByFullGraphemeClustersAndBackspaceAtStartSendsNoKeyEvent() {
        val coord = TextInputCoordinator()
        val host = FakeTextInputHost(currentPrefs = TapwingPrefs(activeLocale = "de"))
        try {
            val family = "👨\u200D👩\u200D👧\u200D👦"
            val flag = "🇩🇪"
            val skin = "👍🏽"
            val combining = "e\u0301"
            val text = "a${combining}${skin}${flag}${family}b"
            val target = FakeTextTarget(text)

            // Move left one grapheme at a time and verify cursor lands strictly on grapheme boundaries
            coord.moveCursor2D(target, dx = -1, dy = 0)
            assertEquals(text.length - 1, target.selStart)
            coord.moveCursor2D(target, dx = -1, dy = 0)
            assertEquals(text.length - 1 - family.length, target.selStart)
            coord.moveCursor2D(target, dx = -1, dy = 0)
            assertEquals(text.length - 1 - family.length - flag.length, target.selStart)
            coord.moveCursor2D(target, dx = -1, dy = 0)
            assertEquals(text.length - 1 - family.length - flag.length - skin.length, target.selStart)
            coord.moveCursor2D(target, dx = -1, dy = 0)
            assertEquals(1, target.selStart)

            // Move right back across combining mark
            coord.moveCursor2D(target, dx = +1, dy = 0)
            assertEquals(1 + combining.length, target.selStart)

            // Backspace at offset 0 must not send blind KEYCODE_DEL
            val startTarget = FakeTextTarget("abc").apply { setSelection(0, 0) }
            coord.handleBackspaceKey(host, startTarget)
            assertEquals("abc", startTarget.text)
            assertTrue("Expected zero KEYCODE_DEL events at start of buffer", startTarget.sentKeyEvents.isEmpty())
        } finally {
            host.close()
        }
    }

    @Test
    fun holdBackspaceDeletesSelectionFirstLabelsCharsAndStopsAtStart() {
        val selCoord = TextInputCoordinator()
        val charCoord = TextInputCoordinator()
        val host = FakeTextInputHost(currentPrefs = TapwingPrefs(activeLocale = "de"))
        try {
            val selTarget = FakeTextTarget("Hallo Welt").apply { setSelection(6, 10) }
            assertTrue(selCoord.handleHoldBackspaceChar(host, selTarget))
            assertEquals("Hallo ", selTarget.text)

            val charTarget = FakeTextTarget("abc")
            assertTrue(charCoord.handleHoldBackspaceChar(host, charTarget))
            assertTrue(charCoord.handleHoldBackspaceChar(host, charTarget))
            assertTrue(charCoord.handleHoldBackspaceChar(host, charTarget))
            assertTrue("Hold repeat must return false at start of buffer", !charCoord.handleHoldBackspaceChar(host, charTarget))
            assertEquals("", charTarget.text)
            charCoord.finishBackspaceSwipe(host, charTarget)
            assertEquals("3 Zeichen wiederherstellen", host.uiState.proactiveUndo?.label)
        } finally {
            host.close()
        }
    }

    @Test
    fun cancelBackspaceSwipeSelectionRestoresCursorWithoutDeletingText() {
        val coord = TextInputCoordinator()
        val host = FakeTextInputHost(currentPrefs = TapwingPrefs(activeLocale = "de"))
        try {
            val target = FakeTextTarget("Hallo liebe Welt")
            coord.adjustBackspaceSwipeSelection(target, -1)
            assertEquals(" Welt", target.getSelectedText())
            coord.cancelBackspaceSwipeSelection(host, target)
            assertEquals("Hallo liebe Welt", target.text)
            assertEquals("", target.getSelectedText())
            assertEquals(target.text.length, target.selStart)
        } finally {
            host.close()
        }
    }

    @Test
    fun urlsEmailsAndTechnicalTokensAreNotAutocorrectedOrLearnedDuringTyping() {
        val store = com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore(storageFile = null)
        val coord = TextInputCoordinator()
        val host = FakeTextInputHost(
            currentPrefs = TapwingPrefs(activeLocale = "de", autoCorrect = true, learningEnabled = true),
            dictStore = store
        )
        try {
            val urlTarget = FakeTextTarget("https://example.com/zeit")
            coord.handleSpaceKey(host, urlTarget)
            assertEquals("https://example.com/zeit ", urlTarget.text)

            val snakeTarget = FakeTextTarget("get_zeit")
            coord.handleSpaceKey(host, snakeTarget)
            assertEquals("get_zeit ", snakeTarget.text)

            val emailTarget = FakeTextTarget("info@schoen")
            coord.handleSpaceKey(host, emailTarget)
            assertEquals("info@schoen ", emailTarget.text)

            assertTrue(store.listTopLearnedWords().none { it.first.equals("zeit", ignoreCase = true) || it.first.equals("schoen", ignoreCase = true) })
        } finally {
            host.close()
        }
    }

    @Test
    fun performRedoRejectsAfterCursorMovedAndInPrivateEditor() {
        val coord = TextInputCoordinator()
        val host = FakeTextInputHost(currentPrefs = TapwingPrefs(activeLocale = "de"))
        try {
            val target = FakeTextTarget("Hallo Welt")
            assertTrue(coord.commitTextWithUndo(host, target, "!", addSpace = false))
            assertEquals("Hallo Welt!", target.text)
            assertTrue(coord.performUndo(target))
            assertEquals("Hallo Welt", target.text)

            // Private editor must refuse redo
            assertTrue(!coord.performRedo(target, privateEditor = true))
            // Moving cursor elsewhere must refuse stale redo
            target.setSelection(0, 0)
            assertTrue(!coord.performRedo(target, privateEditor = false))
            assertEquals("Hallo Welt", target.text)
        } finally {
            host.close()
        }
    }

    @Test
    fun sessionRejectedCorrectionDoesNotReforceWhenLearningDisabledOrIncognito() {
        val coord = TextInputCoordinator()
        val host = FakeTextInputHost(currentPrefs = TapwingPrefs(activeLocale = "de", autoCorrect = true, learningEnabled = false, incognitoMode = true))
        try {
            val target = FakeTextTarget("nciht")
            coord.handleSpaceKey(host, target)
            assertEquals("nicht ", target.text)
            assertTrue(coord.performUndoWithSideEffects(host, target, smartBackspace = true))
            assertEquals("nciht", target.text)
            coord.handleSpaceKey(host, target)
            assertEquals("nciht ", target.text)
        } finally {
            host.close()
        }
    }

    @Test
    fun pastedTextSkipsAutocorrectAndLearningAndProtectedPasteSkipsUndo() {
        val store = com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore(storageFile = null)
        val coord = TextInputCoordinator()
        val host = FakeTextInputHost(
            currentPrefs = TapwingPrefs(activeLocale = "de", autoCorrect = true, learningEnabled = true),
            dictStore = store
        )
        try {
            val target = FakeTextTarget("")
            assertTrue(coord.commitTextWithUndo(host, target, "nciht", addSpace = false, recordUndo = false, suppressLearning = true))
            assertTrue("Protected paste must not record Undo", !coord.undoManager.canUndo())
            coord.handleSpaceKey(host, target)
            assertEquals("Pasted text must not be autocorrected on next Space", "nciht ", target.text)
            assertTrue("Pasted text must not be learned", store.listTopLearnedWords().isEmpty())
        } finally {
            host.close()
        }
    }

    @Test
    fun applyInlineTranslationFinishesComposingHandlesEmojiAndSupportsUndo() {
        val host = FakeTextInputHost(currentPrefs = TapwingPrefs(activeLocale = "de"))
        val coord = TextInputCoordinator()
        val original = "Hallo 👨\u200D👩\u200D👧\u200D👦 🌍"
        val translated = "Hello 👨\u200D👩\u200D👧\u200D👦 🌍"
        val target = FakeTextTarget("Erste Zeile\n$original")
        // Simulate an externally tracked composing span covering the trailing word
        val composingStart = target.text.length - 2
        assertTrue(target.setComposingRegion(composingStart, target.text.length))

        try {
            val applied = coord.applyInlineTranslation(
                host = host,
                target = target,
                translatedText = translated,
                undoLabel = "Übersetzung rückgängig"
            )
            assertTrue(applied)
            assertEquals(-1, target.composingStart)
            assertEquals(-1, target.composingEnd)
            assertEquals("Erste Zeile\n$translated", target.text)
            assertTrue(coord.undoManager.canUndo())
            assertEquals(UndoReason.AI_REWRITE, coord.undoManager.activeBanner()?.reason)
            assertEquals("Übersetzung rückgängig", host.uiState.proactiveUndo?.label)

            assertTrue(coord.performUndoWithSideEffects(host, target))
            assertEquals("Erste Zeile\n$original", target.text)
        } finally {
            host.close()
        }
    }

    @Test
    fun applyInlineTranslationCommitsOnEmptyLineAndRejectsBlankOrNullTarget() {
        val host = FakeTextInputHost(currentPrefs = TapwingPrefs(activeLocale = "en"))
        val coord = TextInputCoordinator()
        val target = FakeTextTarget("Line 1\n")

        try {
            assertFalse(coord.applyInlineTranslation(host, null, "Hello", "Undo translation"))
            assertFalse(coord.applyInlineTranslation(host, target, "   ", "Undo translation"))

            assertTrue(coord.applyInlineTranslation(host, target, "Hello", "Undo translation"))
            assertEquals("Line 1\nHello", target.text)
            assertEquals(UndoReason.AI_REWRITE, coord.undoManager.activeBanner()?.reason)
            assertTrue(coord.performUndoWithSideEffects(host, target))
            assertEquals("Line 1\n", target.text)
        } finally {
            host.close()
        }
    }

    @Test
    fun shouldAutoRunInlineTranslateBlocksCloudAndDeduplicatesHashesAndAppliedText() {
        val consentedCloudPrefs = TapwingPrefs(
            aiProvider = AiProviderType.GEMINI_API,
            consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name)
        )
        val consentedGroqPrefs = TapwingPrefs(
            aiProvider = AiProviderType.GROQ_API,
            consentedCloudProviders = setOf(AiProviderType.GROQ_API.name)
        )
        val localPrefs = TapwingPrefs(aiProvider = AiProviderType.LOCAL_RULES)
        val localLlmPrefs = TapwingPrefs(aiProvider = AiProviderType.LOCAL_LLM)
        val unconsentedCloudPrefs = TapwingPrefs(
            aiProvider = AiProviderType.GEMINI_API,
            consentedCloudProviders = emptySet()
        )

        // Cloud providers must NEVER auto-fire
        assertFalse(isLocalInlineTranslateProvider(consentedCloudPrefs, isSensitiveOrIncognito = false))
        assertFalse(
            shouldAutoRunInlineTranslate(
                inlineTranslateEnabled = true,
                panelMode = KeyboardPanelMode.KEYS,
                isSensitiveOrIncognito = false,
                languageToolsAllowed = true,
                prefs = consentedCloudPrefs,
                trailingLine = "Hallo Welt",
                lastTranslatedHash = null,
                lastAppliedTranslation = null
            )
        )
        assertFalse(isLocalInlineTranslateProvider(consentedGroqPrefs, isSensitiveOrIncognito = false))

        // Unconsented cloud is sanitized to LOCAL_RULES (no cloud call possible)
        assertTrue(isLocalInlineTranslateProvider(unconsentedCloudPrefs, isSensitiveOrIncognito = false))

        // Local providers auto-run only on new non-blank text >= 2 chars
        assertTrue(isLocalInlineTranslateProvider(localPrefs, isSensitiveOrIncognito = false))
        assertTrue(isLocalInlineTranslateProvider(localLlmPrefs, isSensitiveOrIncognito = false))
        assertTrue(
            shouldAutoRunInlineTranslate(
                inlineTranslateEnabled = true,
                panelMode = KeyboardPanelMode.KEYS,
                isSensitiveOrIncognito = false,
                languageToolsAllowed = true,
                prefs = localPrefs,
                trailingLine = "Hallo Welt",
                lastTranslatedHash = null,
                lastAppliedTranslation = null
            )
        )

        // Blank, too short, disabled, wrong panel, sensitive, or disallowed must not run
        assertFalse(
            shouldAutoRunInlineTranslate(
                inlineTranslateEnabled = true,
                panelMode = KeyboardPanelMode.KEYS,
                isSensitiveOrIncognito = false,
                languageToolsAllowed = true,
                prefs = localPrefs,
                trailingLine = "   ",
                lastTranslatedHash = null,
                lastAppliedTranslation = null
            )
        )
        assertFalse(
            shouldAutoRunInlineTranslate(
                inlineTranslateEnabled = true,
                panelMode = KeyboardPanelMode.KEYS,
                isSensitiveOrIncognito = false,
                languageToolsAllowed = true,
                prefs = localPrefs,
                trailingLine = "a",
                lastTranslatedHash = null,
                lastAppliedTranslation = null
            )
        )
        assertFalse(
            shouldAutoRunInlineTranslate(
                inlineTranslateEnabled = true,
                panelMode = KeyboardPanelMode.EMOJI,
                isSensitiveOrIncognito = false,
                languageToolsAllowed = true,
                prefs = localPrefs,
                trailingLine = "Hallo Welt",
                lastTranslatedHash = null,
                lastAppliedTranslation = null
            )
        )
        assertFalse(
            shouldAutoRunInlineTranslate(
                inlineTranslateEnabled = true,
                panelMode = KeyboardPanelMode.KEYS,
                isSensitiveOrIncognito = true,
                languageToolsAllowed = true,
                prefs = localPrefs,
                trailingLine = "Hallo Welt",
                lastTranslatedHash = null,
                lastAppliedTranslation = null
            )
        )

        // Deduplicates already-translated hash and already-applied translation text
        assertFalse(
            shouldAutoRunInlineTranslate(
                inlineTranslateEnabled = true,
                panelMode = KeyboardPanelMode.KEYS,
                isSensitiveOrIncognito = false,
                languageToolsAllowed = true,
                prefs = localPrefs,
                trailingLine = "Hallo Welt",
                lastTranslatedHash = "Hallo Welt".hashCode(),
                lastAppliedTranslation = null
            )
        )
        assertFalse(
            shouldAutoRunInlineTranslate(
                inlineTranslateEnabled = true,
                panelMode = KeyboardPanelMode.KEYS,
                isSensitiveOrIncognito = false,
                languageToolsAllowed = true,
                prefs = localPrefs,
                trailingLine = "Hello world",
                lastTranslatedHash = null,
                lastAppliedTranslation = "Hello world"
            )
        )
    }
}
