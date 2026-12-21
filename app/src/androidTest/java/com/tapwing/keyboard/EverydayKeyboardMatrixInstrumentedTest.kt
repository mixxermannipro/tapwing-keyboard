// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tapwing.keyboard.clipboard.ClipboardStore
import com.tapwing.keyboard.data.AndroidKeyStoreFileCodec
import com.tapwing.keyboard.data.ClipboardRetention
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.SuggestionEngine
import com.tapwing.keyboard.ime.InlineAutofillCoordinator
import com.tapwing.keyboard.ime.firstGraphemeClusterLength
import com.tapwing.keyboard.ime.lastGraphemeClusterLength
import com.tapwing.keyboard.ime.safeDeleteLastGrapheme
import com.tapwing.keyboard.ime.safeGetSurroundingSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Isolated on-device/emulator verification for Issue #212.
 * Never touches production `com.tapwing.keyboard`, the system clipboard, or private vaults.
 */
@RunWith(AndroidJUnit4::class)
class EverydayKeyboardMatrixInstrumentedTest {

    private fun appContext(): Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun realEditTextInputConnectionHandlesGraphemeClustersAndBackwardsSelection() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = appContext()
        val family = "👨\u200D👩\u200D👧\u200D👦"
        val flag = "🇩🇪"
        val skin = "👍🏽"
        val combining = "e\u0301"

        inst.runOnMainSync {
            val edit = EditText(ctx)
            edit.setText("a${combining}${skin}${flag}${family}")
            edit.setSelection(edit.text.length)
            val ic = edit.onCreateInputConnection(EditorInfo())
            assertNotNull("Expected non-null InputConnection from EditText", ic)
            val conn = requireNotNull(ic)

            assertTrue(conn.safeDeleteLastGrapheme())
            assertEquals("a${combining}${skin}${flag}", edit.text.toString())

            assertTrue(conn.safeDeleteLastGrapheme())
            assertEquals("a${combining}${skin}", edit.text.toString())

            assertTrue(conn.safeDeleteLastGrapheme())
            assertEquals("a${combining}", edit.text.toString())

            assertTrue(conn.safeDeleteLastGrapheme())
            assertEquals("a", edit.text.toString())

            // Backwards selection normalization (end < start)
            edit.setText("Hallo Welt")
            edit.setSelection(10, 6)
            val snap = conn.safeGetSurroundingSnapshot(32, 32)
            assertEquals("Welt", snap.selected)
            assertEquals("Hallo ", snap.before)

            // Forward / backward grapheme helpers agree
            assertEquals(family.length, firstGraphemeClusterLength(family))
            assertEquals(flag.length, firstGraphemeClusterLength(flag))
            assertEquals(skin.length, lastGraphemeClusterLength(skin))
        }
    }

    @Test
    fun encryptedClipboardStorePersistsUnicodeRejectsOtpAndPreventsResurrection() {
        val ctx = appContext()
        val tmpFile = File(ctx.cacheDir, "issue212_clip_test_${System.nanoTime()}.json")
        try {
            val codec = AndroidKeyStoreFileCodec("tapwing_issue212_clip_test")
            val store = ClipboardStore(storageFile = tmpFile, synchronousPersistence = true, codec = codec)
            store.addClip("Mehrzeilig\nZeile 2 😀🇩🇪", ClipboardRetention.DAYS_7, 50)
            store.addClip("482910", ClipboardRetention.DAYS_7, 50)
            store.addClip("Dein Code ist 918273", ClipboardRetention.DAYS_7, 50)
            assertEquals(1, store.items.value.size)

            val reloaded = ClipboardStore(storageFile = tmpFile, synchronousPersistence = true, codec = codec)
            assertEquals(1, reloaded.items.value.size)
            assertEquals("Mehrzeilig\nZeile 2 😀🇩🇪", reloaded.items.value.first().text)

            reloaded.clearAll()
            val afterClear = ClipboardStore(storageFile = tmpFile, synchronousPersistence = true, codec = codec)
            assertTrue(afterClear.items.value.isEmpty())
        } finally {
            tmpFile.delete()
        }
    }

    @Test
    fun encryptedAdaptiveDictionaryPersistsLearningWithoutOneTimeTypoPollution() {
        val ctx = appContext()
        val tmpFile = File(ctx.cacheDir, "issue212_dict_test_${System.nanoTime()}.json")
        try {
            val store = AdaptiveDictionaryStore(storageFile = tmpFile, synchronousPersistence = true)
            repeat(3) {
                store.recordTypedWord("Abnahmebericht", previousWord = "unser", learningEnabled = true, incognito = false, locale = "de")
            }
            store.recordTypedWord("Tippfehlerxz", previousWord = "unser", learningEnabled = true, incognito = false, locale = "de")
            val reloaded = AdaptiveDictionaryStore(storageFile = tmpFile, synchronousPersistence = true)

            val chips = SuggestionEngine.suggestionsFor("Abnah", "de", includeEmoji = false, dictionaryStore = reloaded)
            assertTrue("Expected Abnahmebericht after restart: $chips", chips.any { it.text == "Abnahmebericht" })
            val typoChips = SuggestionEngine.suggestionsFor("Tippf", "de", includeEmoji = false, dictionaryStore = reloaded)
            assertTrue("1-time typo must not pollute after restart: $typoChips", typoChips.none { it.text == "Tippfehlerxz" })

            reloaded.clearLearnedData()
            val cleared = AdaptiveDictionaryStore(storageFile = tmpFile, synchronousPersistence = true)
            assertTrue(SuggestionEngine.suggestionsFor("Abnah", "de", includeEmoji = false, dictionaryStore = cleared).none { it.text == "Abnahmebericht" })
        } finally {
            tmpFile.delete()
        }
    }

    @Test
    fun inlineAutofillCoordinatorCreatesValidRequestAndRejectsStaleResponses() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val ctx = appContext()
        val coord = InlineAutofillCoordinator()
        val req = coord.createRequest(
            context = ctx,
            enabled = true,
            isDark = false,
            uiExtras = Bundle(),
            activeLocale = "de",
            editorKey = "com.tapwing.keyboard.debug:1:login:129:6:0"
        )
        assertNotNull("Expected valid InlineSuggestionsRequest on API 30+", req)
        assertTrue((req?.maxSuggestionCount ?: 0) >= 5)
        assertFalse(
            InlineAutofillCoordinator.shouldAcceptResponse(
                isEditorActive = true,
                hasActiveRequest = true,
                activeRequestEditorKey = "com.tapwing.keyboard.debug:2:other:1:6:0",
                responseEditorKey = "com.tapwing.keyboard.debug:1:login:129:6:0"
            )
        )
    }

    @Test
    fun devicePredictionLatencyStaysFastForGermanAndEnglish() {
        val store = AdaptiveDictionaryStore(storageFile = null)
        // Warm-up
        repeat(6) {
            SuggestionEngine.suggestionsFor("morg", "de", includeEmoji = false, dictionaryStore = store)
            SuggestionEngine.suggestionsFor("tomo", "en", includeEmoji = false, dictionaryStore = store)
        }
        val samples = mutableListOf<Long>()
        val queries = listOf(
            "mor" to "de", "viele" to "de", "Ich bin " to "de", "https://example.com/zeit" to "de",
            "tom" to "en", "meet" to "en", "See you " to "en", "user_id" to "en"
        )
        repeat(10) {
            for ((q, loc) in queries) {
                val t0 = System.nanoTime()
                SuggestionEngine.suggestionsFor(q, loc, includeEmoji = false, dictionaryStore = store)
                samples += (System.nanoTime() - t0)
            }
        }
        val sortedMs = samples.map { it / 1_000_000.0 }.sorted()
        val p50 = sortedMs[((sortedMs.size - 1) * 0.50).toInt()]
        val p95 = sortedMs[((sortedMs.size - 1) * 0.95).toInt()]
        android.util.Log.i("ISSUE212_BENCH", "device_suggestions p50Ms=${"%.3f".format(p50)} p95Ms=${"%.3f".format(p95)} n=${sortedMs.size}")
        assertTrue("Expected device suggestion p95 < 25ms, got $p95", p95 < 25.0)
    }
}
