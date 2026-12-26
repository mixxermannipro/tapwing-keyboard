// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Wave10ProductionWiringTest {

    private fun locateFile(vararg candidates: String): File =
        candidates.map(::File).firstOrNull { it.exists() }
            ?: error("Could not locate any of: ${candidates.joinToString()}")

    @Test
    fun detachedDictationDeliversPartialsAndConsumesFinalExactlyOnce() {
        val session = DetachedDictationSession()
        val transcripts = mutableListOf<String>()
        val errors = mutableListOf<String?>()

        session.start(
            editorGeneration = 42L,
            onTranscript = { transcripts += it },
            onError = { errors += it }
        )
        assertTrue(session.isActive)

        assertTrue(
            session.deliverPartial(
                partial = "  Hallo Welt ",
                currentEditorGeneration = 42L,
                privateEditor = false,
                interactiveTypingAllowed = true
            )
        )
        assertTrue(
            session.consumeFinal(
                raw = "Hallo Welt.",
                currentEditorGeneration = 42L,
                privateEditor = false,
                interactiveTypingAllowed = true
            )
        )
        assertFalse(session.isActive)
        // Subsequent final delivery must not leak or duplicate.
        assertFalse(
            session.consumeFinal(
                raw = "Duplicate",
                currentEditorGeneration = 42L,
                privateEditor = false,
                interactiveTypingAllowed = true
            )
        )
        assertEquals(listOf("Hallo Welt", "Hallo Welt."), transcripts)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun detachedDictationDropsTranscriptsOnEditorSwitchOrPrivacyLock() {
        val session = DetachedDictationSession()
        val transcripts = mutableListOf<String>()

        session.start(
            editorGeneration = 7L,
            onTranscript = { transcripts += it },
            onError = {}
        )
        // Stale editor generation must drop without invoking callback, yet consume the event.
        assertTrue(
            session.consumeFinal(
                raw = "Secret leaked text",
                currentEditorGeneration = 8L,
                privateEditor = false,
                interactiveTypingAllowed = true
            )
        )
        assertFalse(session.isActive)
        assertTrue(transcripts.isEmpty())

        session.start(
            editorGeneration = 8L,
            onTranscript = { transcripts += it },
            onError = {}
        )
        assertFalse(
            session.deliverPartial(
                partial = "Password",
                currentEditorGeneration = 8L,
                privateEditor = true,
                interactiveTypingAllowed = true
            )
        )
        assertFalse(session.isActive)
        assertTrue(transcripts.isEmpty())
    }

    @Test
    fun detachedDictationForwardsErrorOnceAndClearsSession() {
        val session = DetachedDictationSession()
        var receivedError: String? = "unset"

        session.start(
            editorGeneration = 3L,
            onTranscript = {},
            onError = { receivedError = it }
        )
        assertTrue(session.consumeError("Mic unavailable"))
        assertFalse(session.isActive)
        assertEquals("Mic unavailable", receivedError)
        assertFalse(session.consumeError("Second error"))

        session.start(
            editorGeneration = 3L,
            onTranscript = {},
            onError = { receivedError = it }
        )
        assertTrue(session.consumeError("   "))
        assertNull(receivedError)
    }

    @Test
    fun imeServiceWiresStaticNgramStoreAndDetachedTranscriptRouting() {
        val imeSrc = locateFile(
            "app/src/main/java/com/tapwing/keyboard/ime/TapwingInputMethodService.kt",
            "src/main/java/com/tapwing/keyboard/ime/TapwingInputMethodService.kt"
        ).readText()

        assertTrue(
            "TapwingInputMethodService must instantiate StaticNgramStore",
            "staticNgramStore = StaticNgramStore(this)" in imeSrc
        )
        assertTrue(
            "TextInputCoordinator must receive staticNgramTableProvider backed by staticNgramStore",
            "staticNgramTableProvider = { locale ->" in imeSrc &&
                "staticNgramStore.getIfLoaded(locale).takeUnless { it.isEmpty }" in imeSrc
        )
        assertTrue(
            "TapwingInputMethodService must preload static n-grams asynchronously",
            "preloadStaticNgramsAsync(" in imeSrc &&
                "staticNgramStore.load(baseLang)" in imeSrc
        )
        assertTrue(
            "TapwingInputMethodService must route detached transcripts before host handleTranscript",
            "if (!voiceCoordinator.dispatchDetachedTranscript(raw))" in imeSrc
        )
        assertTrue(
            "onDestroy and onTrimMemory must clear staticNgramStore",
            imeSrc.indexOf("staticNgramStore.clear()") > 0
        )
    }

    @Test
    fun keyboardViewHostWiresLiveTranslateVoiceDictationAndRootKDocIsAccurate() {
        val hostSrc = locateFile(
            "app/src/main/java/com/tapwing/keyboard/ime/KeyboardViewHost.kt",
            "src/main/java/com/tapwing/keyboard/ime/KeyboardViewHost.kt"
        ).readText()
        val rootSrc = locateFile(
            "app/src/main/java/com/tapwing/keyboard/ui/keyboard/TapwingKeyboardRoot.kt",
            "src/main/java/com/tapwing/keyboard/ui/keyboard/TapwingKeyboardRoot.kt"
        ).readText()

        assertTrue(
            "KeyboardViewHost must wire startDetachedDictation and stopDetachedDictation",
            "bridge.voiceCoordinator.startDetachedDictation(" in hostSrc &&
                "bridge.voiceCoordinator.stopDetachedDictation()" in hostSrc &&
                "bridge.voiceCoordinator.cancelDetachedDictation()" in hostSrc
        )
        assertFalse(
            "onStartVoiceDictation must no longer be stubbed as null",
            "onStartVoiceDictation = null" in hostSrc
        )
        assertTrue(
            "TapwingKeyboardRoot KDoc must accurately state InlineAutofillStripState is unannotated",
            "`InlineAutofillStripState` is intentionally unannotated." in rootSrc
        )
    }
}
