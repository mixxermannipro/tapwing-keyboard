// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.undo.UndoReason
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.LoadedDictionaryPack
import com.tapwing.keyboard.dictionary.SuggestionChip
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.ui.keyboard.KeyActionType
import com.tapwing.keyboard.ui.keyboard.KeySpec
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
        )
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
        override fun dictionaryStoreOrNull(): AdaptiveDictionaryStore? = null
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
        override fun ocrUndoLabel(): String = "Undo OCR"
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
}
