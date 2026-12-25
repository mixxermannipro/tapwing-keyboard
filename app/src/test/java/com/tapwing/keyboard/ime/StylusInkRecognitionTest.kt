// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StylusInkRecognitionTest {

    private class FakeTextCommitter : StylusTextCommitter {
        val committed = mutableListOf<String>()
        override fun commitText(text: String): Boolean {
            committed.add(text)
            return true
        }
    }

    private class FakeInkRecognizer(
        private val availability: StylusInkAvailability = StylusInkAvailability.AVAILABLE,
        private val resultProvider: (List<StylusStroke>, String) -> StylusInkRecognitionResult = { _, _ ->
            StylusInkRecognitionResult.Recognized("hello", listOf("hello", "hallo"))
        }
    ) : StylusInkRecognizer {
        var lastLanguageTag: String? = null
        var lastStrokes: List<StylusStroke> = emptyList()
        var closeCount: Int = 0

        override suspend fun checkAvailability(languageTag: String): StylusInkAvailability {
            lastLanguageTag = languageTag
            return availability
        }

        override suspend fun recognize(
            strokes: List<StylusStroke>,
            languageTag: String
        ): StylusInkRecognitionResult {
            lastStrokes = strokes
            lastLanguageTag = languageTag
            return resultProvider(strokes, languageTag)
        }

        override fun close() {
            closeCount++
        }
    }

    @Test
    fun noOpRecognizerIsGracefulUnsupportedWithoutCrash() = runTest {
        val committer = FakeTextCommitter()
        val controller = StylusHandwritingController(inkRecognizer = NoOpStylusInkRecognizer)

        assertEquals(StylusInkAvailability.UNSUPPORTED, controller.checkInkAvailability("de-DE"))

        controller.startSession()
        recordNonGestureStroke(controller)
        assertEquals(1, controller.pendingInkStrokes().size)

        val result = controller.recognizePendingInk(languageTag = "de-DE", committer = committer)
        assertEquals(StylusInkRecognitionResult.Unsupported, result)
        assertEquals(StylusInkRecognitionResult.Unsupported, controller.lastInkRecognitionResult)
        assertTrue("No-op path must not commit text", committer.committed.isEmpty())
        assertTrue("Pending strokes are cleared after recognition attempt", controller.pendingInkStrokes().isEmpty())
    }

    @Test
    fun fakeRecognizerCommitsRecognizedTextAndClearsPendingStrokes() = runTest {
        val committer = FakeTextCommitter()
        val recognizer = FakeInkRecognizer()
        val controller = StylusHandwritingController(
            inkRecognizer = recognizer,
            defaultLanguageTag = "de-DE"
        )

        assertEquals(StylusInkAvailability.AVAILABLE, controller.checkInkAvailability())
        assertEquals("de-DE", recognizer.lastLanguageTag)

        controller.startSession()
        recordNonGestureStroke(controller)
        val result = controller.recognizePendingInk(committer = committer)

        assertEquals(StylusInkRecognitionResult.Recognized("hello", listOf("hello", "hallo")), result)
        assertEquals(listOf("hello"), committer.committed)
        assertEquals(1, recognizer.lastStrokes.size)
        assertEquals("de-DE", recognizer.lastLanguageTag)
        assertTrue(controller.pendingInkStrokes().isEmpty())

        // Subsequent call with no strokes returns Empty without committing again.
        assertEquals(StylusInkRecognitionResult.Empty, controller.recognizePendingInk(committer = committer))
        assertEquals(listOf("hello"), committer.committed)
    }

    @Test
    fun gestureStrokesAreNotBufferedForInkRecognition() = runTest {
        val committer = FakeTextCommitter()
        val recognizer = FakeInkRecognizer()
        val controller = StylusHandwritingController(inkRecognizer = recognizer)

        controller.startSession()
        // Horizontal strike-through -> Delete gesture, not ink text.
        controller.onPointerEvent(StylusMotionAction.DOWN, StylusPoint(20f, 100f, 0L))
        controller.onPointerEvent(StylusMotionAction.MOVE, StylusPoint(120f, 100f, 10L))
        val gesture = controller.onPointerEvent(StylusMotionAction.UP, StylusPoint(220f, 100f, 20L))

        assertTrue(gesture is StylusGesture.Delete)
        assertTrue(controller.pendingInkStrokes().isEmpty())
        assertEquals(StylusInkRecognitionResult.Empty, controller.recognizePendingInk(committer = committer))
        assertTrue(committer.committed.isEmpty())
    }

    @Test
    fun recognizerExceptionIsConvertedToErrorWithoutCrash() = runTest {
        val committer = FakeTextCommitter()
        val failingRecognizer = FakeInkRecognizer(
            resultProvider = { _, _ -> throw IllegalStateException("model unavailable") }
        )
        val controller = StylusHandwritingController(inkRecognizer = failingRecognizer)

        controller.startSession()
        recordNonGestureStroke(controller)
        val result = controller.recognizePendingInk(committer = committer)

        assertTrue("Expected Error result, got $result", result is StylusInkRecognitionResult.Error)
        assertEquals("model unavailable", (result as StylusInkRecognitionResult.Error).message)
        assertTrue(committer.committed.isEmpty())
    }

    @Test
    fun finishSessionClearsStrokesWithoutClosingRecognizerWhileCloseReleasesIt() = runTest {
        val recognizer = FakeInkRecognizer()
        val controller = StylusHandwritingController(inkRecognizer = recognizer)

        controller.startSession()
        recordNonGestureStroke(controller)
        controller.finishSession()

        assertFalse(controller.isSessionActive)
        assertTrue(controller.pendingInkStrokes().isEmpty())
        assertEquals(0, recognizer.closeCount)

        controller.close()
        assertEquals(1, recognizer.closeCount)
    }

    @Test
    fun defaultFlavorFactoryIsSafeToConstructAndRespectsClose() = runTest {
        val recognizer = MlKitDigitalInkRecognizer.create()
        recognizer.close()
        assertEquals(StylusInkAvailability.UNSUPPORTED, recognizer.checkAvailability("en-US"))
        assertEquals(
            StylusInkRecognitionResult.Unsupported,
            recognizer.recognize(
                listOf(StylusStroke(listOf(StylusPoint(0f, 0f, 0L), StylusPoint(0f, 40f, 10L)))),
                "en-US"
            )
        )
    }

    private fun recordNonGestureStroke(controller: StylusHandwritingController) {
        // Vertical stroke is never classified as Delete, Select, or Insert.
        controller.onPointerEvent(StylusMotionAction.DOWN, StylusPoint(100f, 60f, 0L))
        controller.onPointerEvent(StylusMotionAction.MOVE, StylusPoint(100f, 100f, 10L))
        controller.onPointerEvent(StylusMotionAction.UP, StylusPoint(100f, 140f, 20L))
    }
}
