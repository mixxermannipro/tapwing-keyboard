// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.typing

import android.text.InputType
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.LoadedDictionaryPack
import com.tapwing.keyboard.dictionary.SuggestionChip
import com.tapwing.keyboard.dictionary.SuggestionEngine
import com.tapwing.keyboard.ime.EditorSessionSnapshot
import com.tapwing.keyboard.ime.FakeTextTarget
import com.tapwing.keyboard.ime.ImeUiState
import com.tapwing.keyboard.ime.ResolvedImeAction
import com.tapwing.keyboard.ime.TextInputCoordinator
import com.tapwing.keyboard.ime.TextInputHost
import com.tapwing.keyboard.ui.keyboard.BoardTouchCoordinator
import com.tapwing.keyboard.ui.keyboard.KeyActionType
import com.tapwing.keyboard.ui.keyboard.KeyHitbox
import com.tapwing.keyboard.ui.keyboard.KeySpec
import com.tapwing.keyboard.ui.keyboard.KeyboardFieldContext
import com.tapwing.keyboard.ui.keyboard.computeNextCharWeights
import com.tapwing.keyboard.ui.keyboard.isHitboxBiasAllowed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicHitboxAndContextAutocorrectTest {

    private class FakeHost(
        override var currentPrefs: TapwingPrefs = TapwingPrefs(
            autoCorrect = true,
            activeLocale = "de",
            smartBackspaceUndo = true
        ),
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
        override fun defaultUndoLabel(): String = "Rückgängig"
        fun close() = scope.cancel()
    }

    @Test
    fun dynamicHitboxBiasRescuesProbableNextLetterRimTyposAndPreservesCenterTaps() {
        val board = BoardTouchCoordinator()
        // Row of adjacent keys: 'g' [0..100], 'h' [100..200], 'j' [200..300], 'k' [300..400], 'l' [400..500]
        listOf('g', 'h', 'j', 'k', 'l').forEachIndexed { idx, ch ->
            val left = idx * 100f
            board.registerHitbox(
                KeyHitbox(
                    keyId = "row_$ch",
                    key = KeySpec(type = KeyActionType.CHAR, label = ch.toString()),
                    left = left,
                    top = 0f,
                    right = left + 100f,
                    bottom = 120f
                )
            )
        }

        // After typing "hal", suggestion is "hallo" -> 'l' is the strongly predicted next character.
        val weights = computeNextCharWeights(
            suggestions = listOf(SuggestionChip(text = "hallo", replaceCharCount = 3)),
            isPasswordField = false,
            fieldContext = KeyboardFieldContext.DEFAULT,
            incognitoMode = false,
            locale = "de"
        )
        assertTrue((weights['l'] ?: 0f) >= 0.99f)

        // Thumb slightly undershoots 'l' (boundary rim at x = 395f, inside 'k' [300..400]).
        // Unbiased hitTest hits 'k', whereas hitTestBiased resolves to probable 'l'.
        assertEquals("k", board.hitTest(395f, 60f)?.key?.label)
        assertEquals("l", board.hitTestBiased(395f, 60f, weights)?.key?.label)

        // Center tap on 'k' (x = 350f) must always stay 'k' and never be stolen.
        assertEquals("k", board.hitTestBiased(350f, 60f, weights)?.key?.label)

        // Also test next-word bigram prediction right after space (replaceCharCount = 0).
        val postSpaceWeights = computeNextCharWeights(
            suggestions = listOf(SuggestionChip(text = "komme", isNextWord = true, replaceCharCount = 0)),
            isPasswordField = false,
            fieldContext = KeyboardFieldContext.DEFAULT,
            incognitoMode = false,
            locale = "de"
        )
        assertTrue((postSpaceWeights['k'] ?: 0f) >= 0.80f)
        // Rim tap just inside 'j' (x = 294f) next to 'k' [300..400] resolves to 'k'.
        assertEquals("k", board.hitTestBiased(294f, 60f, postSpaceWeights)?.key?.label)
    }

    @Test
    fun dynamicHitboxAndAutocorrectAreStrictlyDisabledInSensitiveAndIncognitoContexts() {
        val sampleChips = listOf(SuggestionChip(text = "hallo", replaceCharCount = 3))

        assertFalse(isHitboxBiasAllowed(isPasswordField = true, fieldContext = KeyboardFieldContext.DEFAULT, incognitoMode = false))
        assertFalse(isHitboxBiasAllowed(isPasswordField = false, fieldContext = KeyboardFieldContext.URL, incognitoMode = false))
        assertFalse(isHitboxBiasAllowed(isPasswordField = false, fieldContext = KeyboardFieldContext.EMAIL, incognitoMode = false))
        assertFalse(isHitboxBiasAllowed(isPasswordField = false, fieldContext = KeyboardFieldContext.DEFAULT, incognitoMode = true))

        assertTrue(computeNextCharWeights(sampleChips, isPasswordField = true).isEmpty())
        assertTrue(computeNextCharWeights(sampleChips, isPasswordField = false, fieldContext = KeyboardFieldContext.URL).isEmpty())
        assertTrue(computeNextCharWeights(sampleChips, isPasswordField = false, fieldContext = KeyboardFieldContext.EMAIL).isEmpty())
        assertTrue(computeNextCharWeights(sampleChips, isPasswordField = false, incognitoMode = true).isEmpty())

        val coord = TextInputCoordinator()
        val passwordHost = FakeHost(
            editorSnapshot = EditorSessionSnapshot(
                generation = 1L,
                packageName = "com.example.auth",
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                privateEditor = true,
                isPasswordField = true,
                languageToolsAllowed = false,
                interactiveTypingAllowed = false
            )
        )
        val pwTarget = FakeTextTarget("ichbin")
        coord.handleKeyPress(passwordHost, pwTarget, KeySpec(label = " ", type = KeyActionType.SPACE), " ")
        assertEquals("ichbin ", pwTarget.text)

        val emailHost = FakeHost(
            editorSnapshot = EditorSessionSnapshot(
                generation = 2L,
                packageName = "com.example.mail",
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                privateEditor = false,
                isEmailField = true,
                languageToolsAllowed = true,
                interactiveTypingAllowed = true
            )
        )
        val emailTarget = FakeTextTarget("ichbin")
        coord.handleKeyPress(emailHost, emailTarget, KeySpec(label = " ", type = KeyActionType.SPACE), " ")
        assertEquals("ichbin ", emailTarget.text)

        passwordHost.close()
        emailHost.close()
    }

    @Test
    fun missingSpaceWordSplitHandlesDeAndEnAndRestoresOriginalOnBackspace() {
        assertEquals("ich bin", SuggestionEngine.autoCorrectionFor("ichbin", locale = "de"))
        assertEquals("guten Morgen", SuggestionEngine.autoCorrectionFor("gutenmorgen", locale = "de"))
        assertEquals("guten Abend", SuggestionEngine.autoCorrectionFor("gutenabend", locale = "de"))
        assertEquals("thank you", SuggestionEngine.autoCorrectionFor("thankyou", locale = "en"))

        // Valid German compound words must never be split apart.
        assertNull(SuggestionEngine.findWordSplitCorrection("hausaufgabe", locale = "de"))
        assertNull(SuggestionEngine.findWordSplitCorrection("arbeitstag", locale = "de"))

        // Full editor flow: space splits "ichbin" -> "ich bin ", 1-tap Backspace reverts to "ichbin".
        val host = FakeHost()
        val target = FakeTextTarget("ichbin")
        val coord = TextInputCoordinator()

        coord.handleKeyPress(host, target, KeySpec(label = " ", type = KeyActionType.SPACE), " ")
        assertEquals("ich bin ", target.text)

        coord.handleBackspaceKey(host, target)
        assertEquals("ichbin", target.text)
        host.close()
    }

    @Test
    fun germanNounCapitalizationRespectsGreetingAndArticleContextWithoutOverCapitalizing() {
        assertEquals(
            "Morgen",
            SuggestionEngine.autoCorrectionFor("morgen", locale = "de", previousWord = "guten")
        )
        assertEquals(
            "Termin",
            SuggestionEngine.autoCorrectionFor("termin", locale = "de", previousWord = "der")
        )
        assertEquals(
            "Haus",
            SuggestionEngine.autoCorrectionFor("haus", locale = "de", previousWord = "ein")
        )
        // Non-nouns mid-sentence stay untouched.
        assertNull(SuggestionEngine.autoCorrectionFor("morgen", locale = "de", previousWord = "bis"))
        assertNull(SuggestionEngine.autoCorrectionFor("bin", locale = "de", previousWord = "ich"))
        assertNull(SuggestionEngine.autoCorrectionFor("gut", locale = "de", previousWord = "ist"))
    }
}
