// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.swipe

import android.text.InputType
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.KeyCenter
import com.tapwing.keyboard.dictionary.LoadedDictionaryPack
import com.tapwing.keyboard.dictionary.SwipeGestureDecoder
import com.tapwing.keyboard.dictionary.SwipePoint
import com.tapwing.keyboard.ime.EditorSessionSnapshot
import com.tapwing.keyboard.ime.FakeTextTarget
import com.tapwing.keyboard.ime.ImeUiState
import com.tapwing.keyboard.ime.CachedSwipePreview
import com.tapwing.keyboard.ime.ResolvedImeAction
import com.tapwing.keyboard.ime.TextInputCoordinator
import com.tapwing.keyboard.ime.TextInputHost
import com.tapwing.keyboard.ime.swipePreviewCacheMatches
import com.tapwing.keyboard.ui.keyboard.KeyActionType
import com.tapwing.keyboard.ui.keyboard.KeySpec
import com.tapwing.keyboard.undo.UndoReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipePreviewBigramAndUndoTest {

    private class FakeHost(
        override var currentPrefs: TapwingPrefs = TapwingPrefs(
            activeLocale = "de",
            glideTypingEnabled = true,
            proactiveUndo = true,
            smartBackspaceUndo = true
        ),
        override var editorSnapshot: EditorSessionSnapshot = EditorSessionSnapshot(
            generation = 1L,
            packageName = "com.example.chat",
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

    private fun buildKeyCenters(qwertz: Boolean = true): List<KeyCenter> {
        val rows = if (qwertz) {
            listOf("qwertzuiopü", "asdfghjklöä", "yxcvbnm")
        } else {
            listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        }
        val centers = ArrayList<KeyCenter>(32)
        rows.forEachIndexed { rowIdx, chars ->
            val xOffset = when (rowIdx) {
                1 -> 20f
                2 -> 90f
                else -> 0f
            }
            val y = 60f + rowIdx * 120f
            chars.forEachIndexed { colIdx, ch ->
                centers += KeyCenter(char = ch, x = 50f + xOffset + colIdx * 90f, y = y)
            }
        }
        return centers
    }

    private fun glidePathFor(word: String, centers: List<KeyCenter>): List<SwipePoint> {
        val map = centers.associateBy { it.char }
        val pts = ArrayList<SwipePoint>(word.length * 4)
        var t = 100L
        for (i in 0 until word.lastIndex) {
            val a = map[word[i]] ?: continue
            val b = map[word[i + 1]] ?: continue
            for (step in 0..3) {
                val f = step / 4f
                pts += SwipePoint(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f, t)
                t += 18L
            }
        }
        val last = map[word.last()]
        if (last != null) pts += SwipePoint(last.x, last.y, t)
        return pts
    }

    @Test
    fun bigramContextRanksExpectedWordFirstAndCapitalizesGermanGreetingNoun() {
        val centers = buildKeyCenters(qwertz = true)
        val morgenPath = glidePathFor("morgen", centers)

        val candidatesAfterGuten = SwipeGestureDecoder.decodeSwipe(
            points = morgenPath,
            keyCenters = centers,
            locale = "de",
            previousWord = "guten"
        )
        assertTrue(candidatesAfterGuten.isNotEmpty())
        assertEquals("Morgen", candidatesAfterGuten.first())

        val enCenters = buildKeyCenters(qwertz = false)
        val youPath = glidePathFor("you", enCenters)
        val enAfterThank = SwipeGestureDecoder.decodeSwipe(
            points = youPath,
            keyCenters = enCenters,
            locale = "en",
            previousWord = "thank"
        )
        assertTrue(enAfterThank.isNotEmpty())
        assertEquals("you", enAfterThank.first())
    }

    @Test
    fun liveSwipePreviewUsesContextAndRespectsDisabledAndPrivateModes() {
        val centers = buildKeyCenters(qwertz = true)
        val morgenPath = glidePathFor("morgen", centers)
        val host = FakeHost()
        val target = FakeTextTarget("guten ")
        val coord = TextInputCoordinator()

        coord.handleSwipePreview(host, morgenPath, centers, target)
        Thread.sleep(60L)
        assertTrue(host.uiState.suggestions.isNotEmpty())
        assertEquals("Morgen", host.uiState.suggestions.first().text)
        assertTrue(host.uiState.suggestions.first().isCorrection)
        assertTrue(host.uiState.isTyping)

        // Disabled glide typing must ignore preview updates.
        val disabledHost = FakeHost(
            currentPrefs = host.currentPrefs.copy(glideTypingEnabled = false)
        )
        coord.handleSwipePreview(disabledHost, morgenPath, centers, target)
        Thread.sleep(40L)
        assertTrue(disabledHost.uiState.suggestions.isEmpty())

        // Private editor must ignore preview updates.
        val privateHost = FakeHost(
            editorSnapshot = host.editorSnapshot.copy(privateEditor = true)
        )
        coord.handleSwipePreview(privateHost, morgenPath, centers, target)
        Thread.sleep(40L)
        assertTrue(privateHost.uiState.suggestions.isEmpty())

        host.close()
        disabledHost.close()
        privateHost.close()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun oneTapBackspaceImmediatelyAfterSwipeDeletesWholeWordAndOffersUndoRestore() {
        val centers = buildKeyCenters(qwertz = true)
        val morgenPath = glidePathFor("morgen", centers)
        val host = FakeHost()
        val target = FakeTextTarget("guten ")
        val decodeDispatcher = StandardTestDispatcher()
        val coord = TextInputCoordinator(swipeDecodeDispatcher = decodeDispatcher)

        coord.handleSwipeWord(host, target, morgenPath, centers)
        // Wait for the whole commitSwipeWord coroutine (including pendingSwipeWordUndo)
        // deterministically instead of polling target.text mid-commit.
        decodeDispatcher.scheduler.advanceUntilIdle()
        assertEquals("guten Morgen ", target.text)

        // 1-tap Backspace deletes the entire swiped word ("Morgen ") and records BULK_DELETE undo.
        coord.handleBackspaceKey(host, target)
        assertEquals("guten ", target.text)
        assertNotNull(host.uiState.proactiveUndo)
        assertEquals(UndoReason.BULK_DELETE, host.uiState.proactiveUndo?.reason)

        // Tapping the undo chip restores the deleted swiped word.
        assertTrue(coord.performUndoWithSideEffects(host, target))
        assertEquals("guten Morgen ", target.text)

        // Typing a regular char afterwards clears pending swipe delete so Backspace deletes only 1 char.
        coord.handleSwipeWord(host, target, glidePathFor("gut", centers), centers)
        decodeDispatcher.scheduler.advanceUntilIdle()
        assertTrue(target.text.endsWith("gut "))
        val afterSecondSwipe = target.text
        coord.handleKeyPress(host, target, KeySpec(label = "a"), "a")
        assertEquals(afterSecondSwipe + "a", target.text)
        coord.handleBackspaceKey(host, target)
        assertEquals(afterSecondSwipe, target.text)

        host.close()
    }

    @Test
    fun fingerUpCacheHitCommitsSynchronouslyAfterPreview() {
        val centers = buildKeyCenters(qwertz = true)
        val morgenPath = glidePathFor("morgen", centers)
        val host = FakeHost()
        val target = FakeTextTarget("guten ")
        val coord = TextInputCoordinator()

        coord.handleSwipePreview(host, morgenPath, centers, target)
        awaitCondition { host.uiState.suggestions.isNotEmpty() }

        // Same gesture endpoint + unchanged context: the cached preview must
        // commit synchronously (0 ms decode) — no waiting needed here.
        coord.handleSwipeWord(host, target, morgenPath, centers)
        assertEquals("guten Morgen ", target.text)

        host.close()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun rapidConsecutiveSwipesNeverCommitOutOfOrder() {
        val centers = buildKeyCenters(qwertz = true)
        val host = FakeHost()
        val target = FakeTextTarget("guten ")
        val decodeDispatcher = StandardTestDispatcher()
        val coord = TextInputCoordinator(swipeDecodeDispatcher = decodeDispatcher)

        // Two finger-ups back to back while the first decode has not yet
        // completed: the second must win and the first must be cancelled /
        // dropped by the generation guard (Issue #235).
        coord.handleSwipeWord(host, target, glidePathFor("gut", centers), centers)
        coord.handleSwipeWord(host, target, glidePathFor("morgen", centers), centers)

        decodeDispatcher.scheduler.advanceUntilIdle()
        assertEquals("guten Morgen ", target.text)

        host.close()
    }

    @Test
    fun swipePreviewCacheMatcherRules() {
        val last = SwipePoint(x = 100f, y = 200f, timestampMs = 1_000L)
        val cache = CachedSwipePreview(
            candidates = listOf("Morgen"),
            lastPoint = last,
            beforeText = "guten ",
            locale = "de",
            timestampMs = 1_000L
        )
        val fingerUp = listOf(SwipePoint(x = 0f, y = 0f, timestampMs = 900L), SwipePoint(x = 110f, y = 205f, timestampMs = 1_100L))

        // Identical context, fresh, endpoint moved only ~11px: hit.
        assertTrue(
            swipePreviewCacheMatches(cache, fingerUp, beforeText = "guten ", locale = "de", nowUptimeMs = 1_150L)
        )
        // Endpoint drifted far: miss (async decode instead).
        assertTrue(
            !swipePreviewCacheMatches(
                cache,
                listOf(SwipePoint(x = 400f, y = 200f, timestampMs = 1_100L)),
                beforeText = "guten ",
                locale = "de",
                nowUptimeMs = 1_150L
            )
        )
        // Editor text changed while decoding: miss.
        assertTrue(
            !swipePreviewCacheMatches(cache, fingerUp, beforeText = "guten guten ", locale = "de", nowUptimeMs = 1_150L)
        )
        // Locale changed: miss.
        assertTrue(
            !swipePreviewCacheMatches(cache, fingerUp, beforeText = "guten ", locale = "en", nowUptimeMs = 1_150L)
        )
        // Stale cache: miss.
        assertTrue(
            !swipePreviewCacheMatches(cache, fingerUp, beforeText = "guten ", locale = "de", nowUptimeMs = 1_000L + 2_001L)
        )
        // Empty candidates / empty finger-up points: miss.
        assertTrue(
            !swipePreviewCacheMatches(
                cache.copy(candidates = emptyList()),
                fingerUp,
                beforeText = "guten ",
                locale = "de",
                nowUptimeMs = 1_150L
            )
        )
        assertTrue(
            !swipePreviewCacheMatches(cache, emptyList(), beforeText = "guten ", locale = "de", nowUptimeMs = 1_150L)
        )
    }

    private fun awaitCondition(timeoutMs: Long = 3_000L, condition: () -> Boolean) {
        val deadlineNanos = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadlineNanos) {
            if (condition()) return
            Thread.sleep(10L)
        }
        throw AssertionError("Condition not met within ${timeoutMs}ms")
    }

    private fun awaitText(target: FakeTextTarget, expected: String) {
        awaitCondition { target.text == expected }
    }
}
