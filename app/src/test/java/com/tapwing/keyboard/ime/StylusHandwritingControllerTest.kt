// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class StylusHandwritingControllerTest {

    private class FakeGestureDispatcher(
        private val deleteResult: Boolean = true,
        private val selectResult: Boolean = true,
        private val insertResult: Boolean = true
    ) : HandwritingGestureDispatcher {
        val deletes = mutableListOf<StylusRect>()
        val selects = mutableListOf<StylusRect>()
        val inserts = mutableListOf<StylusPoint>()

        override fun performDelete(area: StylusRect): Boolean {
            deletes.add(area)
            return deleteResult
        }

        override fun performSelect(area: StylusRect): Boolean {
            selects.add(area)
            return selectResult
        }

        override fun performInsert(point: StylusPoint): Boolean {
            inserts.add(point)
            return insertResult
        }
    }

    @Test
    fun horizontalStrikeThroughLeftToRightClassifiesAsDelete() {
        val stroke = horizontalLine(startX = 40f, endX = 240f, y = 100f, driftY = 6f, steps = 16)
        val gesture = StylusGestureRecognizer.classify(stroke)

        assertTrue("Expected Delete gesture, got $gesture", gesture is StylusGesture.Delete)
        val area = (gesture as StylusGesture.Delete).area
        assertEquals(40f, area.left, 0.5f)
        assertEquals(240f, area.right, 0.5f)
        assertTrue("Delete area must expand vertically for line hit-testing", area.height >= 24f)
        assertEquals(103f, area.centerY, 0.5f)
    }

    @Test
    fun horizontalStrikeThroughRightToLeftClassifiesAsDelete() {
        val stroke = horizontalLine(startX = 260f, endX = 80f, y = 120f, driftY = -4f, steps = 12)
        val gesture = StylusGestureRecognizer.classify(stroke)

        assertTrue("Expected Delete gesture, got $gesture", gesture is StylusGesture.Delete)
        val area = (gesture as StylusGesture.Delete).area
        assertEquals(80f, area.left, 0.5f)
        assertEquals(260f, area.right, 0.5f)
    }

    @Test
    fun closedCircleClassifiesAsSelect() {
        val stroke = ellipseStroke(cx = 150f, cy = 120f, rx = 45f, ry = 45f, sweepDeg = 350f, steps = 32)
        val gesture = StylusGestureRecognizer.classify(stroke)

        assertTrue("Expected Select gesture, got $gesture", gesture is StylusGesture.Select)
        val area = (gesture as StylusGesture.Select).area
        assertEquals(150f, area.centerX, 3f)
        assertEquals(120f, area.centerY, 3f)
        assertTrue(area.width >= 80f)
        assertTrue(area.height >= 80f)
    }

    @Test
    fun wideWordOvalLassoCounterClockwiseClassifiesAsSelect() {
        val stroke = ellipseStroke(cx = 220f, cy = 100f, rx = 100f, ry = 32f, sweepDeg = -335f, steps = 36)
        val gesture = StylusGestureRecognizer.classify(stroke)

        assertTrue("Expected Select gesture for oval lasso, got $gesture", gesture is StylusGesture.Select)
        val area = (gesture as StylusGesture.Select).area
        assertTrue(area.width >= 180f)
        assertTrue(area.height >= 55f)
    }

    @Test
    fun upwardCaretClassifiesAsInsertAtApex() {
        val stroke = StylusStroke(
            listOf(
                StylusPoint(90f, 120f, 0L),
                StylusPoint(105f, 100f, 10L),
                StylusPoint(120f, 80f, 20L),
                StylusPoint(135f, 100f, 30L),
                StylusPoint(150f, 120f, 40L)
            )
        )
        val gesture = StylusGestureRecognizer.classify(stroke)

        assertTrue("Expected Insert gesture, got $gesture", gesture is StylusGesture.Insert)
        val point = (gesture as StylusGesture.Insert).insertionPoint
        assertEquals(120f, point.x, 0.5f)
        assertEquals(80f, point.y, 0.5f)
    }

    @Test
    fun downwardCaretRightToLeftClassifiesAsInsertAtApex() {
        val stroke = StylusStroke(
            listOf(
                StylusPoint(160f, 80f, 0L),
                StylusPoint(145f, 102f, 10L),
                StylusPoint(130f, 124f, 20L),
                StylusPoint(115f, 102f, 30L),
                StylusPoint(100f, 80f, 40L)
            )
        )
        val gesture = StylusGestureRecognizer.classify(stroke)

        assertTrue("Expected Insert gesture for downward caret, got $gesture", gesture is StylusGesture.Insert)
        val point = (gesture as StylusGesture.Insert).insertionPoint
        assertEquals(130f, point.x, 0.5f)
        assertEquals(124f, point.y, 0.5f)
    }

    @Test
    fun normalWritingStrokesDoNotTriggerAnyGesture() {
        val shortDash = horizontalLine(startX = 100f, endX = 130f, y = 100f, driftY = 0f, steps = 6)
        assertEquals("Short dash / t-crossbar must not delete", StylusGesture.None, StylusGestureRecognizer.classify(shortDash))

        val verticalBar = StylusStroke((0..10).map { StylusPoint(100f, 60f + it * 8f, it * 5L) })
        assertEquals("Vertical letter stroke must be None", StylusGesture.None, StylusGestureRecognizer.classify(verticalBar))

        val diagonalSlash = StylusStroke((0..10).map { StylusPoint(60f + it * 10f, 60f + it * 10f, it * 5L) })
        assertEquals("Diagonal slash must be None", StylusGesture.None, StylusGestureRecognizer.classify(diagonalSlash))

        val openLetterC = ellipseStroke(cx = 120f, cy = 100f, rx = 35f, ry = 35f, startDeg = 45f, sweepDeg = 220f, steps = 20)
        assertEquals("Open C curve must not select", StylusGesture.None, StylusGestureRecognizer.classify(openLetterC))

        val smallLetterO = ellipseStroke(cx = 120f, cy = 100f, rx = 12f, ry = 12f, sweepDeg = 355f, steps = 20)
        assertEquals("Small handwritten o must not select", StylusGesture.None, StylusGestureRecognizer.classify(smallLetterO))

        val roundedArch = ellipseStroke(cx = 120f, cy = 120f, rx = 35f, ry = 35f, startDeg = 180f, sweepDeg = 180f, steps = 20)
        assertEquals("Rounded arch must not trigger caret insert", StylusGesture.None, StylusGestureRecognizer.classify(roundedArch))

        val zigzagWord = StylusStroke(
            (0..24).map { i ->
                val x = 50f + i * 8f
                val y = if (i % 2 == 0) 90f else 125f
                StylusPoint(x, y, i * 8L)
            }
        )
        assertEquals("Zigzag writing stroke must be None", StylusGesture.None, StylusGestureRecognizer.classify(zigzagWord))

        val wavyHorizontalLine = StylusStroke(
            (0..24).map { i ->
                val x = 40f + i * 10f
                val y = 100f + sin(i * 1.1f) * 18f
                StylusPoint(x, y, i * 8L)
            }
        )
        assertEquals("Wavy horizontal scribble must not delete", StylusGesture.None, StylusGestureRecognizer.classify(wavyHorizontalLine))

        val figureEight = StylusStroke(
            (0..40).map { i ->
                val t = i * (2.0 * Math.PI / 40.0)
                val x = 150f + (50.0 * sin(t)).toFloat()
                val y = 120f + (45.0 * sin(2.0 * t)).toFloat()
                StylusPoint(x, y, i * 10L)
            }
        )
        assertEquals("Figure-8 stroke must not select", StylusGesture.None, StylusGestureRecognizer.classify(figureEight))
    }

    @Test
    fun controllerDispatchesDeleteSelectAndInsertAndResetsStateOnFinishOrCancel() {
        val controller = StylusHandwritingController()
        val dispatcher = FakeGestureDispatcher()

        // Strike-through -> Delete
        controller.startSession()
        assertTrue(controller.isSessionActive)
        controller.onPointerEvent(StylusMotionAction.DOWN, StylusPoint(40f, 100f, 0L), dispatcher)
        controller.onPointerEvent(StylusMotionAction.MOVE, StylusPoint(140f, 101f, 10L), dispatcher)
        val deleteGesture = controller.onPointerEvent(StylusMotionAction.UP, StylusPoint(240f, 102f, 20L), dispatcher)
        assertTrue(deleteGesture is StylusGesture.Delete)
        assertEquals(StylusGestureResult.DISPATCHED, controller.lastDispatchResult)
        assertEquals(1, dispatcher.deletes.size)
        assertTrue(controller.activeStrokePoints().isEmpty())

        // Circle -> Select
        val circle = ellipseStroke(cx = 160f, cy = 100f, rx = 50f, ry = 40f, sweepDeg = 350f, steps = 28).points
        controller.onPointerEvent(StylusMotionAction.DOWN, circle.first(), dispatcher)
        for (i in 1 until circle.lastIndex) {
            controller.onPointerEvent(StylusMotionAction.MOVE, circle[i], dispatcher)
        }
        val selectGesture = controller.onPointerEvent(StylusMotionAction.UP, circle.last(), dispatcher)
        assertTrue(selectGesture is StylusGesture.Select)
        assertEquals(StylusGestureResult.DISPATCHED, controller.lastDispatchResult)
        assertEquals(1, dispatcher.selects.size)

        // Caret -> Insert
        controller.onPointerEvent(StylusMotionAction.DOWN, StylusPoint(90f, 120f, 0L), dispatcher)
        controller.onPointerEvent(StylusMotionAction.MOVE, StylusPoint(120f, 80f, 10L), dispatcher)
        val insertGesture = controller.onPointerEvent(StylusMotionAction.UP, StylusPoint(150f, 120f, 20L), dispatcher)
        assertTrue(insertGesture is StylusGesture.Insert)
        assertEquals(StylusGestureResult.DISPATCHED, controller.lastDispatchResult)
        assertEquals(1, dispatcher.inserts.size)

        // Cancel clears pending stroke without dispatching
        controller.onPointerEvent(StylusMotionAction.DOWN, StylusPoint(50f, 50f, 0L), dispatcher)
        controller.onPointerEvent(StylusMotionAction.CANCEL, StylusPoint(200f, 50f, 10L), dispatcher)
        assertEquals(StylusGesture.None, controller.lastRecognizedGesture)
        assertEquals(StylusGestureResult.NO_GESTURE, controller.lastDispatchResult)
        assertEquals(1, dispatcher.deletes.size)

        controller.finishSession()
        assertFalse(controller.isSessionActive)
    }

    @Test
    fun controllerReportsNoConnectionAndRejectedProperly() {
        val controller = StylusHandwritingController()
        controller.startSession()

        controller.onPointerEvent(StylusMotionAction.DOWN, StylusPoint(20f, 80f, 0L))
        controller.onPointerEvent(StylusMotionAction.UP, StylusPoint(180f, 80f, 20L), dispatcher = null)
        assertEquals(StylusGestureResult.NO_CONNECTION, controller.lastDispatchResult)

        val rejectingDispatcher = FakeGestureDispatcher(deleteResult = false)
        controller.onPointerEvent(StylusMotionAction.DOWN, StylusPoint(20f, 80f, 0L), rejectingDispatcher)
        controller.onPointerEvent(StylusMotionAction.UP, StylusPoint(180f, 80f, 20L), rejectingDispatcher)
        assertEquals(StylusGestureResult.REJECTED, controller.lastDispatchResult)
    }

    @Test
    fun densityScalingAdaptsMinimumThresholds() {
        val xxhdpiConfig = StylusGestureConfig.fromDensity(3f)
        // 100px horizontal line is wide enough at 1x (48dp) but too short at 3x (144px).
        val stroke = horizontalLine(startX = 0f, endX = 100f, y = 50f, driftY = 0f, steps = 10)
        assertTrue(StylusGestureRecognizer.classify(stroke) is StylusGesture.Delete)
        assertEquals(StylusGesture.None, StylusGestureRecognizer.classify(stroke, xxhdpiConfig))
    }

    private fun horizontalLine(
        startX: Float,
        endX: Float,
        y: Float,
        driftY: Float,
        steps: Int
    ): StylusStroke = StylusStroke(
        (0..steps).map { i ->
            val t = i.toFloat() / steps.toFloat()
            StylusPoint(
                x = startX + (endX - startX) * t,
                y = y + driftY * t,
                eventTimeMs = i * 8L
            )
        }
    )

    private fun ellipseStroke(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        startDeg: Float = 0f,
        sweepDeg: Float = 350f,
        steps: Int = 32
    ): StylusStroke = StylusStroke(
        (0..steps).map { i ->
            val t = i.toFloat() / steps.toFloat()
            val rad = Math.toRadians((startDeg + sweepDeg * t).toDouble())
            StylusPoint(
                x = cx + (rx * cos(rad)).toFloat(),
                y = cy + (ry * sin(rad)).toFloat(),
                eventTimeMs = i * 10L
            )
        }
    )
}
