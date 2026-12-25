// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.DeleteGesture
import android.view.inputmethod.HandwritingGesture
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InsertGesture
import android.view.inputmethod.SelectGesture
import androidx.annotation.RequiresApi
import com.tapwing.keyboard.util.runCatchingCancellable
import java.io.Closeable
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Pure JVM coordinate sample captured during a stylus handwriting stroke.
 */
data class StylusPoint(
    val x: Float,
    val y: Float,
    val eventTimeMs: Long = 0L,
    val pressure: Float = 1f
)

/**
 * Pure JVM axis-aligned bounding rectangle for stroke geometry and gesture areas.
 */
data class StylusRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    fun expandedVerticallyToMinHeight(minHeight: Float): StylusRect {
        if (height >= minHeight) return this
        val half = minHeight * 0.5f
        return copy(top = centerY - half, bottom = centerY + half)
    }
}

/**
 * Immutable sequence of stylus samples for a single pen-down to pen-up stroke.
 */
data class StylusStroke(val points: List<StylusPoint>) {
    val isEmpty: Boolean get() = points.isEmpty()

    fun startPoint(): StylusPoint? = points.firstOrNull()

    fun endPoint(): StylusPoint? = points.lastOrNull()

    fun durationMs(): Long {
        val first = points.firstOrNull() ?: return 0L
        val last = points.lastOrNull() ?: return 0L
        return (last.eventTimeMs - first.eventTimeMs).coerceAtLeast(0L)
    }

    fun bounds(): StylusRect? {
        if (points.isEmpty()) return null
        var minX = points[0].x
        var maxX = points[0].x
        var minY = points[0].y
        var maxY = points[0].y
        for (i in 1 until points.size) {
            val p = points[i]
            if (p.x < minX) minX = p.x
            if (p.x > maxX) maxX = p.x
            if (p.y < minY) minY = p.y
            if (p.y > maxY) maxY = p.y
        }
        return StylusRect(left = minX, top = minY, right = maxX, bottom = maxY)
    }

    fun pathLength(): Float = segmentPathLength(points, 0, points.lastIndex)
}

/**
 * Recognized stylus editing gesture from stroke geometry.
 */
sealed interface StylusGesture {
    data class Delete(val area: StylusRect) : StylusGesture
    data class Select(val area: StylusRect) : StylusGesture
    data class Insert(val insertionPoint: StylusPoint) : StylusGesture
    data object None : StylusGesture
}

/**
 * Normalized stylus pointer actions decoupled from Android [MotionEvent].
 */
enum class StylusMotionAction {
    DOWN,
    MOVE,
    UP,
    CANCEL
}

/**
 * Outcome of dispatching a classified [StylusGesture] to an editor connection.
 */
enum class StylusGestureResult {
    DISPATCHED,
    NO_GESTURE,
    UNSUPPORTED_API,
    NO_CONNECTION,
    REJECTED
}

/**
 * Density-configurable geometric thresholds for stylus gesture classification.
 * Defaults are expressed in logical dp (1f == 1px at mdpi).
 */
data class StylusGestureConfig(
    val minStrikeWidthPx: Float = 48f,
    val maxStrikeHeightPx: Float = 44f,
    val maxStrikeAspectRatio: Float = 0.25f,
    val minStrikeNetDxRatio: Float = 0.80f,
    val maxStrikeTortuosity: Float = 1.25f,
    val maxStrikePerpDeviationRatio: Float = 0.16f,
    val minDeleteAreaHeightPx: Float = 24f,
    val minPointsForStrike: Int = 2,
    val minCircleDiameterPx: Float = 36f,
    val minCircleAspectRatio: Float = 0.25f,
    val maxCircleClosureRatio: Float = 0.42f,
    val minCirclePerimeterRatio: Float = 1.25f,
    val minCircleWindingRadians: Float = (1.55 * Math.PI).toFloat(),
    val minCircleWindingConsistency: Float = 0.72f,
    val minPointsForCircle: Int = 8,
    val minCaretWidthPx: Float = 16f,
    val maxCaretWidthPx: Float = 140f,
    val minCaretHeightPx: Float = 18f,
    val maxCaretHeightPx: Float = 140f,
    val minCaretAspectRatio: Float = 0.35f,
    val maxCaretAspectRatio: Float = 2.2f,
    val minCaretLegHeightRatio: Float = 0.55f,
    val minCaretLegBalance: Float = 0.45f,
    val maxCaretEndpointYOffsetRatio: Float = 0.40f,
    val maxCaretLegTortuosity: Float = 1.15f,
    val maxCaretLegDeviationRatio: Float = 0.14f,
    val minCaretApexAngleDeg: Float = 25f,
    val maxCaretApexAngleDeg: Float = 115f,
    val minPointsForCaret: Int = 3
) {
    companion object {
        fun fromDensity(density: Float): StylusGestureConfig {
            val scale = density.coerceAtLeast(1f)
            return StylusGestureConfig(
                minStrikeWidthPx = 48f * scale,
                maxStrikeHeightPx = 44f * scale,
                minDeleteAreaHeightPx = 24f * scale,
                minCircleDiameterPx = 36f * scale,
                minCaretWidthPx = 16f * scale,
                maxCaretWidthPx = 140f * scale,
                minCaretHeightPx = 18f * scale,
                maxCaretHeightPx = 140f * scale
            )
        }
    }
}

/**
 * Availability state of a local on-device stylus ink recognition model.
 */
enum class StylusInkAvailability {
    AVAILABLE,
    DOWNLOADABLE,
    UNSUPPORTED,
    FAILED
}

/**
 * Pure JVM outcome of recognizing one or more captured stylus ink strokes locally.
 */
sealed interface StylusInkRecognitionResult {
    data class Recognized(
        val text: String,
        val candidates: List<String> = if (text.isNotEmpty()) listOf(text) else emptyList()
    ) : StylusInkRecognitionResult
    data object Empty : StylusInkRecognitionResult
    data object Unavailable : StylusInkRecognitionResult
    data object Unsupported : StylusInkRecognitionResult
    data class Error(val message: String) : StylusInkRecognitionResult
}

/**
 * Flavor-safe contract for on-device stylus ink recognition.
 *
 * Implementations must:
 * - Run recognition strictly on-device with zero network/telemetry during typing.
 * - Never auto-download models without explicit user action.
 * - Avoid initializing heavy runtimes or native models during construction.
 */
interface StylusInkRecognizer : Closeable {
    suspend fun checkAvailability(languageTag: String): StylusInkAvailability
    suspend fun recognize(strokes: List<StylusStroke>, languageTag: String): StylusInkRecognitionResult
    override fun close() {}
}

/**
 * Graceful no-op recognizer used on the `foss` flavor and when ink recognition is disabled.
 */
object NoOpStylusInkRecognizer : StylusInkRecognizer {
    override suspend fun checkAvailability(languageTag: String): StylusInkAvailability =
        StylusInkAvailability.UNSUPPORTED

    override suspend fun recognize(
        strokes: List<StylusStroke>,
        languageTag: String
    ): StylusInkRecognitionResult = StylusInkRecognitionResult.Unsupported
}

/**
 * Pure abstraction for committing recognized handwriting text into the active editor.
 */
interface StylusTextCommitter {
    fun commitText(text: String): Boolean
}

/**
 * Pure abstraction over Android's `InputConnection.performHandwritingGesture` API.
 */
interface HandwritingGestureDispatcher {
    fun performDelete(area: StylusRect): Boolean
    fun performSelect(area: StylusRect): Boolean
    fun performInsert(point: StylusPoint): Boolean
}

/**
 * Pure, JVM-testable geometry classifier for stylus editing gestures:
 * strike-through delete, circle/lasso select, and caret insert.
 */
object StylusGestureRecognizer {

    fun classify(
        stroke: StylusStroke,
        config: StylusGestureConfig = StylusGestureConfig()
    ): StylusGesture {
        val bounds = stroke.bounds() ?: return StylusGesture.None
        val pathLength = stroke.pathLength()

        classifySelect(stroke, bounds, pathLength, config)?.let { return it }
        classifyDelete(stroke, bounds, pathLength, config)?.let { return it }
        classifyInsert(stroke, bounds, config)?.let { return it }
        return StylusGesture.None
    }

    private fun classifySelect(
        stroke: StylusStroke,
        bounds: StylusRect,
        pathLength: Float,
        config: StylusGestureConfig
    ): StylusGesture.Select? {
        val pts = stroke.points
        if (pts.size < config.minPointsForCircle) return null
        val width = bounds.width
        val height = bounds.height
        if (width < config.minCircleDiameterPx || height < config.minCircleDiameterPx) return null

        val maxDim = max(width, height)
        val minDim = min(width, height)
        if (minDim / maxDim < config.minCircleAspectRatio) return null

        val start = pts.first()
        val end = pts.last()
        val closureDist = pointDistance(start, end)
        if (closureDist > config.maxCircleClosureRatio * maxDim) return null

        if (pathLength < config.minCirclePerimeterRatio * (width + height)) return null

        var sumX = 0f
        var sumY = 0f
        for (p in pts) {
            sumX += p.x
            sumY += p.y
        }
        val cx = sumX / pts.size
        val cy = sumY / pts.size

        val (signedWinding, absWinding) = computeWinding(pts, cx, cy)
        if (absWinding <= 0f) return null
        if (abs(signedWinding) < config.minCircleWindingRadians) return null
        if (abs(signedWinding) / absWinding < config.minCircleWindingConsistency) return null

        return StylusGesture.Select(area = bounds)
    }

    private fun classifyDelete(
        stroke: StylusStroke,
        bounds: StylusRect,
        pathLength: Float,
        config: StylusGestureConfig
    ): StylusGesture.Delete? {
        val pts = stroke.points
        if (pts.size < config.minPointsForStrike) return null
        val width = bounds.width
        val height = bounds.height
        if (width < config.minStrikeWidthPx || height > config.maxStrikeHeightPx) return null
        if (height / width > config.maxStrikeAspectRatio) return null

        val start = pts.first()
        val end = pts.last()
        val netDx = abs(end.x - start.x)
        if (netDx / width < config.minStrikeNetDxRatio) return null

        val chord = pointDistance(start, end)
        if (chord <= 0f) return null
        if (pathLength / chord > config.maxStrikeTortuosity) return null

        val maxAllowedDeviation = config.maxStrikePerpDeviationRatio * width
        for (i in 1 until pts.lastIndex) {
            val dev = perpendicularDistanceToSegment(pts[i], start, end)
            if (dev > maxAllowedDeviation) return null
        }

        val expandedArea = bounds.expandedVerticallyToMinHeight(config.minDeleteAreaHeightPx)
        return StylusGesture.Delete(area = expandedArea)
    }

    private fun classifyInsert(
        stroke: StylusStroke,
        bounds: StylusRect,
        config: StylusGestureConfig
    ): StylusGesture.Insert? {
        val pts = stroke.points
        if (pts.size < config.minPointsForCaret) return null
        val width = bounds.width
        val height = bounds.height
        if (width < config.minCaretWidthPx || width > config.maxCaretWidthPx) return null
        if (height < config.minCaretHeightPx || height > config.maxCaretHeightPx) return null

        val aspect = width / height
        if (aspect < config.minCaretAspectRatio || aspect > config.maxCaretAspectRatio) return null

        val minYIdx = pts.indices.minBy { pts[it].y }
        val maxYIdx = pts.indices.maxBy { pts[it].y }

        return evaluateCaretCandidate(pts, minYIdx, height, config)
            ?: evaluateCaretCandidate(pts, maxYIdx, height, config)
    }

    private fun evaluateCaretCandidate(
        pts: List<StylusPoint>,
        apexIdx: Int,
        height: Float,
        config: StylusGestureConfig
    ): StylusGesture.Insert? {
        if (apexIdx <= 0 || apexIdx >= pts.lastIndex) return null
        val start = pts.first()
        val apex = pts[apexIdx]
        val end = pts.last()

        // Start and end must lie on opposite horizontal sides of the apex.
        if ((apex.x - start.x) * (end.x - apex.x) <= 0f) return null

        // Endpoints should sit at roughly the same vertical baseline.
        if (abs(start.y - end.y) > config.maxCaretEndpointYOffsetRatio * height) return null

        val leg1Height = abs(apex.y - start.y)
        val leg2Height = abs(apex.y - end.y)
        val minLegHeight = config.minCaretLegHeightRatio * height
        if (leg1Height < minLegHeight || leg2Height < minLegHeight) return null

        val leg1Chord = pointDistance(start, apex)
        val leg2Chord = pointDistance(apex, end)
        val maxLeg = max(leg1Chord, leg2Chord)
        if (maxLeg <= 0f) return null
        if (min(leg1Chord, leg2Chord) / maxLeg < config.minCaretLegBalance) return null

        val leg1Length = segmentPathLength(pts, 0, apexIdx)
        val leg2Length = segmentPathLength(pts, apexIdx, pts.lastIndex)
        if (leg1Length / leg1Chord > config.maxCaretLegTortuosity) return null
        if (leg2Length / leg2Chord > config.maxCaretLegTortuosity) return null

        val maxDev1 = config.maxCaretLegDeviationRatio * leg1Chord
        for (i in 1 until apexIdx) {
            if (perpendicularDistanceToSegment(pts[i], start, apex) > maxDev1) return null
        }
        val maxDev2 = config.maxCaretLegDeviationRatio * leg2Chord
        for (i in apexIdx + 1 until pts.lastIndex) {
            if (perpendicularDistanceToSegment(pts[i], apex, end) > maxDev2) return null
        }

        val angleDeg = angleBetweenDeg(
            ax = start.x - apex.x,
            ay = start.y - apex.y,
            bx = end.x - apex.x,
            by = end.y - apex.y
        )
        if (angleDeg < config.minCaretApexAngleDeg || angleDeg > config.maxCaretApexAngleDeg) return null

        return StylusGesture.Insert(insertionPoint = apex)
    }

    private fun computeWinding(pts: List<StylusPoint>, cx: Float, cy: Float): Pair<Float, Float> {
        var signedTotal = 0f
        var absTotal = 0f
        var prevAngle = atan2(pts[0].y - cy, pts[0].x - cx)
        for (i in 1 until pts.size) {
            val angle = atan2(pts[i].y - cy, pts[i].x - cx)
            var delta = angle - prevAngle
            while (delta > Math.PI.toFloat()) delta -= TWO_PI
            while (delta < -Math.PI.toFloat()) delta += TWO_PI
            signedTotal += delta
            absTotal += abs(delta)
            prevAngle = angle
        }
        return signedTotal to absTotal
    }

    private fun angleBetweenDeg(ax: Float, ay: Float, bx: Float, by: Float): Float {
        val normA = hypot(ax.toDouble(), ay.toDouble())
        val normB = hypot(bx.toDouble(), by.toDouble())
        if (normA == 0.0 || normB == 0.0) return 0f
        val cos = ((ax * bx + ay * by) / (normA * normB)).coerceIn(-1.0, 1.0)
        return Math.toDegrees(acos(cos)).toFloat()
    }

    private const val TWO_PI = (2.0 * Math.PI).toFloat()
}

private fun pointDistance(a: StylusPoint, b: StylusPoint): Float =
    hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()).toFloat()

private fun segmentPathLength(points: List<StylusPoint>, startIdx: Int, endIdx: Int): Float {
    if (endIdx <= startIdx) return 0f
    var total = 0f
    for (i in startIdx until endIdx) {
        total += pointDistance(points[i], points[i + 1])
    }
    return total
}

private fun perpendicularDistanceToSegment(
    p: StylusPoint,
    a: StylusPoint,
    b: StylusPoint
): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val lenSq = dx * dx + dy * dy
    if (lenSq <= 0f) return pointDistance(p, a)
    val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
    val projX = a.x + t * dx
    val projY = a.y + t * dy
    return hypot((p.x - projX).toDouble(), (p.y - projY).toDouble()).toFloat()
}

/**
 * Coordinates stylus handwriting ink capture, gesture recognition, and API 34+
 * `HandwritingGesture` dispatch. Geometry and state transitions are pure and
 * JVM-testable; Android overlay rendering and `InputConnection` dispatch are
 * isolated to thin adapters.
 */
class StylusHandwritingController(
    private val config: StylusGestureConfig = StylusGestureConfig(),
    private val inkRecognizer: StylusInkRecognizer = MlKitDigitalInkRecognizer.create(),
    private val defaultLanguageTag: String = DEFAULT_INK_LANGUAGE_TAG
) : Closeable {
    private val activePoints = ArrayList<StylusPoint>(INITIAL_STROKE_CAPACITY)
    private val sessionStrokes = ArrayList<StylusStroke>()
    private var inkOverlay: StylusInkOverlayView? = null

    var isSessionActive: Boolean = false
        private set

    var lastRecognizedGesture: StylusGesture = StylusGesture.None
        private set

    var lastDispatchResult: StylusGestureResult = StylusGestureResult.NO_GESTURE
        private set

    var lastInkRecognitionResult: StylusInkRecognitionResult = StylusInkRecognitionResult.Empty
        private set

    fun startSession() {
        isSessionActive = true
        activePoints.clear()
        sessionStrokes.clear()
        lastRecognizedGesture = StylusGesture.None
        lastDispatchResult = StylusGestureResult.NO_GESTURE
        lastInkRecognitionResult = StylusInkRecognitionResult.Empty
        inkOverlay?.clear()
    }

    fun finishSession() {
        isSessionActive = false
        activePoints.clear()
        sessionStrokes.clear()
        detachOverlay()
    }

    override fun close() {
        finishSession()
        inkRecognizer.close()
    }

    fun activeStrokePoints(): List<StylusPoint> = activePoints.toList()

    fun pendingInkStrokes(): List<StylusStroke> = sessionStrokes.toList()

    /**
     * Checks local ink-model availability without triggering any download or warmup.
     */
    suspend fun checkInkAvailability(
        languageTag: String = defaultLanguageTag
    ): StylusInkAvailability = runCatchingCancellable {
        inkRecognizer.checkAvailability(languageTag)
    }.getOrDefault(StylusInkAvailability.FAILED)

    /**
     * Recognizes the non-gesture strokes buffered in this session using the configured
     * local [inkRecognizer] and commits recognized text through [committer] when present.
     */
    suspend fun recognizePendingInk(
        languageTag: String = defaultLanguageTag,
        committer: StylusTextCommitter? = null
    ): StylusInkRecognitionResult {
        if (sessionStrokes.isEmpty()) {
            lastInkRecognitionResult = StylusInkRecognitionResult.Empty
            return StylusInkRecognitionResult.Empty
        }
        val snapshot = sessionStrokes.toList()
        sessionStrokes.clear()
        val result = runCatchingCancellable {
            inkRecognizer.recognize(snapshot, languageTag)
        }.getOrElse { error ->
            StylusInkRecognitionResult.Error(
                error.message?.takeIf { it.isNotBlank() } ?: error::class.simpleName.orEmpty()
            )
        }
        lastInkRecognitionResult = result
        if (result is StylusInkRecognitionResult.Recognized && result.text.isNotBlank()) {
            committer?.commitText(result.text)
        }
        return result
    }

    /**
     * Convenience overload that commits recognized handwriting text directly into an
     * Android [InputConnection] when available.
     */
    suspend fun recognizePendingInk(
        inputConnection: InputConnection?,
        languageTag: String = defaultLanguageTag
    ): StylusInkRecognitionResult = recognizePendingInk(
        languageTag = languageTag,
        committer = inputConnection?.let(::InputConnectionTextCommitter)
    )

    fun onPointerEvent(
        action: StylusMotionAction,
        point: StylusPoint,
        dispatcher: HandwritingGestureDispatcher? = null
    ): StylusGesture {
        if (!isSessionActive) return StylusGesture.None
        return when (action) {
            StylusMotionAction.DOWN -> {
                activePoints.clear()
                activePoints.add(point)
                StylusGesture.None
            }
            StylusMotionAction.MOVE -> {
                if (activePoints.size < MAX_STROKE_POINTS) {
                    activePoints.add(point)
                }
                StylusGesture.None
            }
            StylusMotionAction.UP -> {
                if (activePoints.size < MAX_STROKE_POINTS) {
                    activePoints.add(point)
                }
                val stroke = StylusStroke(activePoints.toList())
                val gesture = StylusGestureRecognizer.classify(stroke, config)
                lastRecognizedGesture = gesture
                lastDispatchResult = when {
                    gesture is StylusGesture.None -> {
                        if (!stroke.isEmpty && sessionStrokes.size < MAX_SESSION_STROKES) {
                            sessionStrokes.add(stroke)
                        }
                        StylusGestureResult.NO_GESTURE
                    }
                    dispatcher == null -> StylusGestureResult.NO_CONNECTION
                    else -> dispatchGesture(gesture, dispatcher)
                }
                activePoints.clear()
                gesture
            }
            StylusMotionAction.CANCEL -> {
                activePoints.clear()
                lastRecognizedGesture = StylusGesture.None
                lastDispatchResult = StylusGestureResult.NO_GESTURE
                StylusGesture.None
            }
        }
    }

    fun dispatchGesture(
        gesture: StylusGesture,
        dispatcher: HandwritingGestureDispatcher
    ): StylusGestureResult = when (gesture) {
        is StylusGesture.Delete -> {
            if (dispatcher.performDelete(gesture.area)) StylusGestureResult.DISPATCHED
            else StylusGestureResult.REJECTED
        }
        is StylusGesture.Select -> {
            if (dispatcher.performSelect(gesture.area)) StylusGestureResult.DISPATCHED
            else StylusGestureResult.REJECTED
        }
        is StylusGesture.Insert -> {
            if (dispatcher.performInsert(gesture.insertionPoint)) StylusGestureResult.DISPATCHED
            else StylusGestureResult.REJECTED
        }
        StylusGesture.None -> StylusGestureResult.NO_GESTURE
    }

    fun attachOverlay(context: Context, window: Window?) {
        if (window == null) return
        val existing = inkOverlay
        if (existing != null) {
            existing.clear()
            return
        }
        val view = StylusInkOverlayView(context)
        val params = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        val attached = runCatching {
            window.setContentView(view, params)
        }.isSuccess
        if (attached) {
            inkOverlay = view
        }
    }

    fun detachOverlay() {
        inkOverlay?.clear()
        inkOverlay = null
    }

    /**
     * Handles an Android stylus handwriting [MotionEvent].
     * Returns `true` when the stroke ended (`ACTION_UP` or `ACTION_CANCEL`) so
     * the hosting `InputMethodService` can finish the handwriting session.
     */
    fun onMotionEvent(event: MotionEvent, inputConnection: InputConnection?): Boolean {
        if (!isSessionActive) return false
        val offsetX = event.rawX - event.x
        val offsetY = event.rawY - event.y

        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                inkOverlay?.moveTo(event.x, event.y)
                onPointerEvent(
                    StylusMotionAction.DOWN,
                    StylusPoint(event.rawX, event.rawY, event.eventTime, event.pressure)
                )
                false
            }
            MotionEvent.ACTION_MOVE -> {
                val historySize = event.historySize
                for (i in 0 until historySize) {
                    val hx = event.getHistoricalX(i)
                    val hy = event.getHistoricalY(i)
                    inkOverlay?.lineTo(hx, hy)
                    onPointerEvent(
                        StylusMotionAction.MOVE,
                        StylusPoint(
                            x = hx + offsetX,
                            y = hy + offsetY,
                            eventTimeMs = event.getHistoricalEventTime(i),
                            pressure = event.getHistoricalPressure(i)
                        )
                    )
                }
                inkOverlay?.lineTo(event.x, event.y)
                onPointerEvent(
                    StylusMotionAction.MOVE,
                    StylusPoint(event.rawX, event.rawY, event.eventTime, event.pressure)
                )
                false
            }
            MotionEvent.ACTION_UP -> {
                inkOverlay?.lineTo(event.x, event.y)
                val dispatcher = createDispatcher(inputConnection)
                val gesture = onPointerEvent(
                    StylusMotionAction.UP,
                    StylusPoint(event.rawX, event.rawY, event.eventTime, event.pressure),
                    dispatcher = dispatcher
                )
                if (gesture !is StylusGesture.None && dispatcher == null && inputConnection != null) {
                    lastDispatchResult = StylusGestureResult.UNSUPPORTED_API
                }
                inkOverlay?.clear()
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                onPointerEvent(
                    StylusMotionAction.CANCEL,
                    StylusPoint(event.rawX, event.rawY, event.eventTime, event.pressure)
                )
                inkOverlay?.clear()
                true
            }
            else -> false
        }
    }

    private fun createDispatcher(inputConnection: InputConnection?): HandwritingGestureDispatcher? {
        if (inputConnection == null) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Api34HandwritingGestureDispatcher(inputConnection)
        } else {
            null
        }
    }

    companion object {
        const val DEFAULT_INK_LANGUAGE_TAG = "en-US"
        private const val INITIAL_STROKE_CAPACITY = 64
        private const val MAX_STROKE_POINTS = 4096
        private const val MAX_SESSION_STROKES = 64
    }
}

private class InputConnectionTextCommitter(
    private val inputConnection: InputConnection
) : StylusTextCommitter {
    override fun commitText(text: String): Boolean = runCatching {
        inputConnection.commitText(text, 1)
    }.getOrDefault(false)
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
internal class Api34HandwritingGestureDispatcher(
    private val inputConnection: InputConnection
) : HandwritingGestureDispatcher {

    override fun performDelete(area: StylusRect): Boolean = runCatching {
        val gesture = DeleteGesture.Builder()
            .setGranularity(HandwritingGesture.GRANULARITY_WORD)
            .setDeletionArea(RectF(area.left, area.top, area.right, area.bottom))
            .build()
        inputConnection.performHandwritingGesture(gesture, null, null)
    }.isSuccess

    override fun performSelect(area: StylusRect): Boolean = runCatching {
        val gesture = SelectGesture.Builder()
            .setGranularity(HandwritingGesture.GRANULARITY_WORD)
            .setSelectionArea(RectF(area.left, area.top, area.right, area.bottom))
            .build()
        inputConnection.performHandwritingGesture(gesture, null, null)
    }.isSuccess

    override fun performInsert(point: StylusPoint): Boolean = runCatching {
        val gesture = InsertGesture.Builder()
            .setInsertionPoint(PointF(point.x, point.y))
            .setTextToInsert(" ")
            .build()
        inputConnection.performHandwritingGesture(gesture, null, null)
    }.isSuccess
}

/**
 * Lightweight, low-latency ink overlay rendered inside `InputMethodService.getStylusHandwritingWindow()`.
 */
private class StylusInkOverlayView(context: Context) : View(context) {
    private val inkPath = Path()
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = INK_STROKE_WIDTH_DP * context.resources.displayMetrics.density.coerceAtLeast(1f)
        color = INK_COLOR
    }

    fun moveTo(x: Float, y: Float) {
        inkPath.reset()
        inkPath.moveTo(x, y)
        invalidate()
    }

    fun lineTo(x: Float, y: Float) {
        inkPath.lineTo(x, y)
        invalidate()
    }

    fun clear() {
        if (!inkPath.isEmpty) {
            inkPath.reset()
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!inkPath.isEmpty) {
            canvas.drawPath(inkPath, inkPaint)
        }
    }

    companion object {
        private const val INK_STROKE_WIDTH_DP = 2.5f
        private const val INK_COLOR = 0xCC3B82F6.toInt()
    }
}
