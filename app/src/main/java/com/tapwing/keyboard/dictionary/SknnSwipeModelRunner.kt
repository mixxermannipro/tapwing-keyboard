// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.ai.DownloadIntegrityVerifier
import com.tapwing.keyboard.ai.LocalModelCatalog
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln1p
import kotlin.math.max
import kotlin.math.min

/**
 * Optional key rectangle geometry (in uniform pixel coordinates) for exact `SKNN` v1 input
 * construction when callers have key widths and heights in addition to centers.
 */
data class SknnKeyRect(
    val char: Char,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float
)

/**
 * Parsed `SKNN` v1 header metadata.
 */
data class SknnModelConfig(
    val version: Int,
    val dtype: Int,
    val steps: Int,
    val inFeatures: Int,
    val keyFeatures: Int,
    val convChannels: IntArray,
    val kernelSize: Int,
    val hiddenSize: Int,
    val gruLayers: Int,
    val pointerWidth: Int,
    val parameterCount: Int
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SknnModelConfig) return false
        return version == other.version &&
            dtype == other.dtype &&
            steps == other.steps &&
            inFeatures == other.inFeatures &&
            keyFeatures == other.keyFeatures &&
            convChannels.contentEquals(other.convChannels) &&
            kernelSize == other.kernelSize &&
            hiddenSize == other.hiddenSize &&
            gruLayers == other.gruLayers &&
            pointerWidth == other.pointerWidth &&
            parameterCount == other.parameterCount
    }

    override fun hashCode(): Int {
        var result = version
        result = 31 * result + dtype
        result = 31 * result + steps
        result = 31 * result + inFeatures
        result = 31 * result + keyFeatures
        result = 31 * result + convChannels.contentHashCode()
        result = 31 * result + kernelSize
        result = 31 * result + hiddenSize
        result = 31 * result + gruLayers
        result = 31 * result + pointerWidth
        result = 31 * result + parameterCount
        return result
    }
}

/**
 * Pure-Kotlin inference runner for the custom little-endian `SKNN` v1 swipe model format
 * (`youcoded/swipe-typing`, `swipe-model.bin`).
 *
 * Implements the exact architecture and input preprocessing verified against the MIT-licensed
 * reference implementation (`itsdestin/openswipe`, `engine/src/swipe_net.cpp` and
 * `scripts/swipe/swipelib.py`):
 * - Header: magic `SKNN`, 10 little-endian `uint32` fields, then `nConv` conv channel widths.
 * - Weights: float32 (`dtype = 0`) or IEEE-754 float16 (`dtype = 1`), exact byte-length validated,
 *   all values verified finite (`!isNaN && !isInfinite`).
 * - Preprocessing: arc-length resampling to `steps` frames with 8 features per frame
 *   `(x, y, dx, dy, ln1p(max(dt, 0)) / 4, progress, hypot(dx, dy) / 2, ln1p(L) / 3)` and
 *   key geometry scaled to key-pitch units.
 * - Forward pass: `nConv` Conv1D layers (same padding, ReLU) -> `gruLayers` bidirectional GRU
 *   layers (PyTorch `r, z, n` gate order where `r` scales the recurrent projection only) ->
 *   shared pointer scorer `w * tanh(A*h + B*[px-kx, py-ky, kw, kh])` + linear blank scorer.
 *
 * Guarantees:
 * - Zero Android dependencies, zero native `.so` libraries, zero network calls, zero telemetry.
 * - Zero persistent logging of gesture paths or keys.
 * - Thread-safe reusable per-thread float scratch buffers (no per-step GC thrashing).
 */
class SknnSwipeModelRunner private constructor(
    val config: SknnModelConfig,
    private val convs: Array<ConvLayer>,
    private val dirs: Array<GruDirection>,
    private val pointerA: FloatArray, // [2H][P]
    private val pointerAb: FloatArray, // [P]
    private val pointerB: FloatArray, // [4][P]
    private val pointerBb: FloatArray, // [P]
    private val pointerW: FloatArray, // [P]
    private val pointerWb: Float,
    private val blankW: FloatArray, // [2H]
    private val blankB: Float,
    override val modelName: String = DEFAULT_MODEL_NAME,
    override val supportedLocales: Set<String> = DEFAULT_SUPPORTED_LOCALES
) : NeuralSwipeModelRunner {

    override val modelFormat: String = MODEL_FORMAT

    override val isReady: Boolean = config.steps > 0

    private val scratch = object : ThreadLocal<Workspace>() {
        override fun initialValue(): Workspace = Workspace()
    }

    override fun infer(
        points: List<SwipePoint>,
        keyCenters: List<KeyCenter>,
        locale: String
    ): NeuralSwipeLogits? {
        if (!isReady || points.isEmpty() || keyCenters.size < 2) return null
        val rects = deriveKeyRectsFromCenters(keyCenters) ?: return null
        return inferWithRects(points, rects, locale)
    }

    /**
     * Runs inference using explicit key rectangles in uniform pixel coordinates.
     * Matches `itsdestin/openswipe` `LanguageEngine::Impl::toSwipePoints` + `SwipeNet::buildInput`.
     */
    fun inferWithRects(
        points: List<SwipePoint>,
        keyRects: List<SknnKeyRect>,
        locale: String
    ): NeuralSwipeLogits? {
        if (!isReady || points.isEmpty() || keyRects.size < 2) return null

        val uniqueRects = deduplicateKeyRects(keyRects) ?: return null
        if (uniqueRects.size < 2) return null

        var x0 = Float.POSITIVE_INFINITY
        var y0 = Float.POSITIVE_INFINITY
        var x1 = Float.NEGATIVE_INFINITY
        var y1 = Float.NEGATIVE_INFINITY
        for (rect in uniqueRects) {
            if (!rect.x.isFinite() || !rect.y.isFinite() || !rect.width.isFinite() || !rect.height.isFinite()) {
                return null
            }
            if (rect.width <= 0f || rect.height <= 0f) return null
            x0 = min(x0, rect.x)
            y0 = min(y0, rect.y)
            x1 = max(x1, rect.x + rect.width)
            y1 = max(y1, rect.y + rect.height)
        }
        val boxW = x1 - x0
        val boxH = y1 - y0
        if (!(boxW > 0f) || !(boxH > 0f) || !boxW.isFinite() || !boxH.isFinite()) return null
        val aspect = (boxH / boxW).toDouble()
        if (!aspect.isFinite() || aspect <= 0.0) return null

        val keyCount = uniqueRects.size
        val ws = scratch.get() ?: Workspace().also { scratch.set(it) }
        val steps = config.steps
        val maxConvWidth = config.convChannels.maxOrNull() ?: IN_FEATURES
        val hidden = config.hiddenSize
        val pointer = config.pointerWidth
        val maxFeatWidth = max(IN_FEATURES, max(maxConvWidth, 2 * hidden))
        ws.ensureCapacity(steps, keyCount, maxFeatWidth, hidden, pointer, points.size)

        val normCx = ws.normCx
        val normCy = ws.normCy
        val normHw = ws.normHw
        val normHh = ws.normHh
        val alphabet = CharArray(keyCount)
        for (k in 0 until keyCount) {
            val rect = uniqueRects[k]
            alphabet[k] = rect.char
            normCx[k] = ((rect.x + rect.width * 0.5f - x0) / boxW).toDouble()
            normCy[k] = ((rect.y + rect.height * 0.5f - y0) / boxH).toDouble()
            normHw[k] = (rect.width * 0.5f / boxW).toDouble()
            normHh[k] = (rect.height * 0.5f / boxH).toDouble()
        }

        // Unit = inverse median distance to nearest other key center in normalized [0, 1] space.
        val unit = computeKeyPitchUnit(normCx, normCy, keyCount, ws.nearestScratch)
        if (!unit.isFinite() || unit <= 0.0) return null

        // Prepare trace in key-width units and cumulative arc length.
        val n = points.size
        val traceX = ws.traceX
        val traceY = ws.traceY
        val traceT = ws.traceT
        val arcLen = ws.arcLen
        val t0 = points[0].timestampMs.toDouble()
        for (i in 0 until n) {
            val p = points[i]
            if (!p.x.isFinite() || !p.y.isFinite()) return null
            val nx = (p.x - x0) / boxW
            val ny = (p.y - y0) / boxH
            val tx = nx * unit
            val ty = ny * unit * aspect
            traceX[i] = tx
            traceY[i] = ty
            traceT[i] = p.timestampMs.toDouble() - t0
            arcLen[i] = if (i == 0) {
                0.0
            } else {
                arcLen[i - 1] + hypot(tx - traceX[i - 1], ty - traceY[i - 1])
            }
        }

        val totalLength = arcLen[n - 1]
        if (!totalLength.isFinite()) return null

        // Resample to `steps` evenly spaced arc-length samples.
        val px = ws.px
        val py = ws.py
        val pt = ws.pt
        val denomSteps = (steps - 1).toDouble()
        for (j in 0 until steps) {
            if (totalLength < 1e-6) {
                px[j] = traceX[0]
                py[j] = traceY[0]
                pt[j] = traceT[n - 1] * j / denomSteps
            } else {
                val target = totalLength * j / denomSteps
                val idx = lowerBound(arcLen, n, target)
                when {
                    idx <= 0 -> {
                        px[j] = traceX[0]
                        py[j] = traceY[0]
                        pt[j] = traceT[0]
                    }
                    else -> {
                        val hi = if (idx >= n) n - 1 else idx
                        val lo = hi - 1
                        val d = arcLen[hi] - arcLen[lo]
                        val f = if (d > 0.0) (target - arcLen[lo]) / d else 1.0
                        px[j] = traceX[lo] + f * (traceX[hi] - traceX[lo])
                        py[j] = traceY[lo] + f * (traceY[hi] - traceY[lo])
                        pt[j] = traceT[lo] + f * (traceT[hi] - traceT[lo])
                    }
                }
            }
        }

        // Build per-step input features (steps x 8) and pointer positions (steps x 2).
        val curInit = ws.bufA
        val posX = ws.posX
        val posY = ws.posY
        val globalLen = ln1p(totalLength) / 3.0
        val unitAspect = unit * aspect
        for (j in 0 until steps) {
            val dx = if (j > 0) px[j] - px[j - 1] else 0.0
            val dy = if (j > 0) py[j] - py[j - 1] else 0.0
            val dt = if (j > 0) pt[j] - pt[j - 1] else 0.0
            val base = j * IN_FEATURES
            curInit[base] = (px[j] / unit).toFloat()
            curInit[base + 1] = (py[j] / unitAspect).toFloat()
            curInit[base + 2] = dx.toFloat()
            curInit[base + 3] = dy.toFloat()
            curInit[base + 4] = (ln1p(max(dt, 0.0)) / 4.0).toFloat()
            curInit[base + 5] = if (totalLength >= 1e-6) (j / denomSteps).toFloat() else 0f
            curInit[base + 6] = (hypot(dx, dy) / 2.0).toFloat()
            curInit[base + 7] = globalLen.toFloat()
            posX[j] = px[j].toFloat()
            posY[j] = py[j].toFloat()
        }

        // Prepare key geometry in key-width units.
        val keyX = ws.keyX
        val keyY = ws.keyY
        val keyW = ws.keyW
        val keyH = ws.keyH
        for (k in 0 until keyCount) {
            keyX[k] = (normCx[k] * unit).toFloat()
            keyY[k] = (normCy[k] * unitAspect).toFloat()
            keyW[k] = (2.0 * normHw[k] * unit).toFloat()
            keyH[k] = (2.0 * normHh[k] * unitAspect).toFloat()
        }

        return forward(ws, alphabet, keyCount)
    }

    private fun forward(
        ws: Workspace,
        alphabet: CharArray,
        keyCount: Int
    ): NeuralSwipeLogits? {
        val steps = config.steps
        val kernel = config.kernelSize
        val pad = kernel / 2
        val hidden = config.hiddenSize
        val hidden2 = 2 * hidden
        val hidden3 = 3 * hidden
        val pointer = config.pointerWidth

        var cur = ws.bufA
        var nxt = ws.bufB
        var channels = IN_FEATURES

        // 1. Conv1D stack (same padding, ReLU), channels innermost.
        for (conv in convs) {
            val cin = conv.cin
            val cout = conv.cout
            for (t in 0 until steps) {
                val outOffset = t * cout
                System.arraycopy(conv.b, 0, nxt, outOffset, cout)
                for (k in 0 until kernel) {
                    val tt = t + k - pad
                    if (tt < 0 || tt >= steps) continue
                    gemvAccum(
                        out = nxt,
                        outOffset = outOffset,
                        nOut = cout,
                        x = cur,
                        xOffset = tt * cin,
                        nIn = cin,
                        w = conv.w,
                        wOffset = k * cin * cout
                    )
                }
                for (co in 0 until cout) {
                    val idx = outOffset + co
                    if (nxt[idx] < 0f) nxt[idx] = 0f
                }
            }
            val tmp = cur
            cur = nxt
            nxt = tmp
            channels = cout
        }

        // 2. Bidirectional GRU stack (PyTorch gate order r, z, n; r scales recurrent term only).
        val gi = ws.gi
        val gh = ws.gh
        val h = ws.h
        for (layer in 0 until config.gruLayers) {
            for (d in 0 until 2) {
                val dir = dirs[layer * 2 + d]
                val wih = dir.wih
                val whh = dir.whh
                val bih = dir.bih
                val bhh = dir.bhh

                for (t in 0 until steps) {
                    val gOffset = t * hidden3
                    System.arraycopy(bih, 0, gi, gOffset, hidden3)
                    gemvAccum(
                        out = gi,
                        outOffset = gOffset,
                        nOut = hidden3,
                        x = cur,
                        xOffset = t * channels,
                        nIn = channels,
                        w = wih,
                        wOffset = 0
                    )
                }

                h.fill(0f, 0, hidden)
                for (s in 0 until steps) {
                    val t = if (d == 0) s else steps - 1 - s
                    System.arraycopy(bhh, 0, gh, 0, hidden3)
                    gemvAccum(
                        out = gh,
                        outOffset = 0,
                        nOut = hidden3,
                        x = h,
                        xOffset = 0,
                        nIn = hidden,
                        w = whh,
                        wOffset = 0
                    )
                    val gOffset = t * hidden3
                    val dstOffset = t * hidden2 + d * hidden
                    for (j in 0 until hidden) {
                        val r = sigmoid(gi[gOffset + j] + gh[j])
                        val z = sigmoid(gi[gOffset + hidden + j] + gh[hidden + j])
                        val nn = fastTanh(gi[gOffset + hidden2 + j] + r * gh[hidden2 + j])
                        val nextH = (1f - z) * nn + z * h[j]
                        h[j] = nextH
                        nxt[dstOffset + j] = nextH
                    }
                }
            }
            val tmp = cur
            cur = nxt
            nxt = tmp
            channels = hidden2
        }

        // 3. Shared pointer head + linear blank scorer.
        val charLogits = Array(steps) { FloatArray(keyCount) }
        val blankLogits = FloatArray(steps)
        val a = ws.ptrA
        val ab = ws.ptrAb
        val b = pointerB
        val posX = ws.posX
        val posY = ws.posY
        val keyX = ws.keyX
        val keyY = ws.keyY
        val keyW = ws.keyW
        val keyH = ws.keyH
        val b0Offset = 0
        val b1Offset = pointer
        val b2Offset = 2 * pointer
        val b3Offset = 3 * pointer

        for (t in 0 until steps) {
            val zOffset = t * hidden2
            System.arraycopy(pointerAb, 0, a, 0, pointer)
            gemvAccum(
                out = a,
                outOffset = 0,
                nOut = pointer,
                x = cur,
                xOffset = zOffset,
                nIn = hidden2,
                w = pointerA,
                wOffset = 0
            )
            for (p in 0 until pointer) {
                ab[p] = a[p] + pointerBb[p]
            }

            var bl = blankB
            for (i in 0 until hidden2) {
                bl += cur[zOffset + i] * blankW[i]
            }
            if (!bl.isFinite()) return null
            blankLogits[t] = bl

            val pxT = posX[t]
            val pyT = posY[t]
            val row = charLogits[t]
            for (k in 0 until keyCount) {
                val f0 = pxT - keyX[k]
                val f1 = pyT - keyY[k]
                val f2 = keyW[k]
                val f3 = keyH[k]
                var acc = pointerWb
                for (p in 0 until pointer) {
                    val pre = ab[p] +
                        f0 * b[b0Offset + p] +
                        f1 * b[b1Offset + p] +
                        f2 * b[b2Offset + p] +
                        f3 * b[b3Offset + p]
                    acc += pointerW[p] * fastTanh(pre)
                }
                if (!acc.isFinite()) return null
                row[k] = acc
            }
        }

        return NeuralSwipeLogits(
            alphabet = alphabet,
            charLogits = charLogits,
            blankLogits = blankLogits
        )
    }

    private class ConvLayer(
        val cin: Int,
        val cout: Int,
        val w: FloatArray, // [kernel][cin][cout]
        val b: FloatArray // [cout]
    )

    private class GruDirection(
        val wih: FloatArray, // [in][3H]
        val whh: FloatArray, // [H][3H]
        val bih: FloatArray, // [3H]
        val bhh: FloatArray // [3H]
    )

    private class Workspace {
        var bufA = FloatArray(0)
        var bufB = FloatArray(0)
        var gi = FloatArray(0)
        var gh = FloatArray(0)
        var h = FloatArray(0)
        var ptrA = FloatArray(0)
        var ptrAb = FloatArray(0)
        var posX = FloatArray(0)
        var posY = FloatArray(0)
        var px = DoubleArray(0)
        var py = DoubleArray(0)
        var pt = DoubleArray(0)
        var keyX = FloatArray(0)
        var keyY = FloatArray(0)
        var keyW = FloatArray(0)
        var keyH = FloatArray(0)
        var normCx = DoubleArray(0)
        var normCy = DoubleArray(0)
        var normHw = DoubleArray(0)
        var normHh = DoubleArray(0)
        var nearestScratch = DoubleArray(0)
        var traceX = DoubleArray(0)
        var traceY = DoubleArray(0)
        var traceT = DoubleArray(0)
        var arcLen = DoubleArray(0)

        fun ensureCapacity(
            steps: Int,
            keyCount: Int,
            maxFeatWidth: Int,
            hidden: Int,
            pointer: Int,
            traceLen: Int
        ) {
            val featSize = steps * maxFeatWidth
            if (bufA.size < featSize) bufA = FloatArray(featSize)
            if (bufB.size < featSize) bufB = FloatArray(featSize)
            val giSize = steps * 3 * hidden
            if (gi.size < giSize) gi = FloatArray(giSize)
            if (gh.size < 3 * hidden) gh = FloatArray(3 * hidden)
            if (h.size < hidden) h = FloatArray(hidden)
            if (ptrA.size < pointer) ptrA = FloatArray(pointer)
            if (ptrAb.size < pointer) ptrAb = FloatArray(pointer)
            if (posX.size < steps) {
                posX = FloatArray(steps)
                posY = FloatArray(steps)
                px = DoubleArray(steps)
                py = DoubleArray(steps)
                pt = DoubleArray(steps)
            }
            if (keyX.size < keyCount) {
                keyX = FloatArray(keyCount)
                keyY = FloatArray(keyCount)
                keyW = FloatArray(keyCount)
                keyH = FloatArray(keyCount)
                normCx = DoubleArray(keyCount)
                normCy = DoubleArray(keyCount)
                normHw = DoubleArray(keyCount)
                normHh = DoubleArray(keyCount)
                nearestScratch = DoubleArray(keyCount)
            }
            if (traceX.size < traceLen) {
                traceX = DoubleArray(traceLen)
                traceY = DoubleArray(traceLen)
                traceT = DoubleArray(traceLen)
                arcLen = DoubleArray(traceLen)
            }
        }
    }

    private class BinaryReader(bytes: ByteArray) {
        private val buffer: ByteBuffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var position: Int
            get() = buffer.position()
            set(value) {
                buffer.position(value)
            }
        val remaining: Int
            get() = buffer.remaining()
        var isHalf: Boolean = false

        fun readAscii(length: Int): String? {
            if (remaining < length) return null
            val tmp = ByteArray(length)
            buffer.get(tmp)
            return String(tmp, Charsets.US_ASCII)
        }

        fun readU32(): Long? {
            if (remaining < 4) return null
            return buffer.int.toLong() and 0xFFFF_FFFFL
        }

        fun readFiniteTensor(count: Int): FloatArray? {
            if (count < 0) return null
            val bytesPerElem = if (isHalf) 2L else 4L
            val neededBytes = count.toLong() * bytesPerElem
            if (neededBytes > remaining.toLong()) return null
            val out = FloatArray(count)
            if (isHalf) {
                for (i in 0 until count) {
                    val bits = buffer.short.toInt() and 0xFFFF
                    val v = halfToFloat(bits)
                    if (!v.isFinite()) return null
                    out[i] = v
                }
            } else {
                for (i in 0 until count) {
                    val v = buffer.float
                    if (!v.isFinite()) return null
                    out[i] = v
                }
            }
            return out
        }
    }

    companion object {
        const val MAGIC = "SKNN"
        const val FORMAT_VERSION = 1
        const val DTYPE_FLOAT32 = 0
        const val DTYPE_FLOAT16 = 1
        const val IN_FEATURES = 8
        const val KEY_FEATURES = 4
        const val MIN_HEADER_BYTES = 44
        const val MODEL_FORMAT = "SKNN v1 (Conv1D + BiGRU + pointer/blank)"
        const val DEFAULT_MODEL_NAME = "youcoded-swipe-typing-sknn-v1"
        val DEFAULT_SUPPORTED_LOCALES: Set<String> = setOf("en", "es", "fr", "de")

        private const val MAX_STEPS = 512
        private const val MAX_CONV_LAYERS = 8
        private const val MAX_CONV_CHANNELS = 1024
        private const val MAX_KERNEL_SIZE = 15
        private const val MAX_HIDDEN_SIZE = 512
        private const val MAX_GRU_LAYERS = 4
        private const val MAX_POINTER_WIDTH = 256

        /**
         * Verifies exact byte size and SHA-256 checksum of [file] against [spec] via
         * [DownloadIntegrityVerifier].
         */
        fun verifyModelFile(
            file: File,
            spec: LocalModelCatalog.NeuralSwipeModelSpec
        ): Result<Unit> = DownloadIntegrityVerifier.verify(
            file = file,
            expectedSizeBytes = spec.exactSizeBytes,
            expectedSha256 = spec.sha256
        )

        /**
         * Loads and validates an `SKNN` v1 model file from disk. When [spec] is provided,
         * verifies exact byte size and SHA-256 via [verifyModelFile] before reading weights.
         */
        fun loadFromFile(
            file: File,
            spec: LocalModelCatalog.NeuralSwipeModelSpec? = null,
            modelName: String = spec?.id ?: DEFAULT_MODEL_NAME,
            supportedLocales: Set<String> = spec?.supportedLanguages ?: DEFAULT_SUPPORTED_LOCALES
        ): Result<SknnSwipeModelRunner> {
            if (spec != null) {
                verifyModelFile(file, spec).getOrElse { return Result.failure(it) }
            } else if (!file.isFile) {
                return Result.failure(IllegalArgumentException("SKNN model file is missing"))
            }
            val bytes = try {
                file.readBytes()
            } catch (e: Exception) {
                return Result.failure(e)
            }
            return loadFromBytes(
                bytes = bytes,
                modelName = modelName,
                supportedLocales = supportedLocales
            )
        }

        /**
         * Parses and strictly validates an `SKNN` v1 little-endian binary payload.
         * Rejects bad magic, unsupported versions/dtypes, out-of-range dimensions,
         * truncated or trailing bytes, and any `NaN`/`Infinity` weights.
         */
        fun loadFromBytes(
            bytes: ByteArray,
            modelName: String = DEFAULT_MODEL_NAME,
            supportedLocales: Set<String> = DEFAULT_SUPPORTED_LOCALES
        ): Result<SknnSwipeModelRunner> {
            if (bytes.size < MIN_HEADER_BYTES) {
                return Result.failure(IllegalArgumentException("SKNN payload too small: ${bytes.size} bytes"))
            }
            val reader = BinaryReader(bytes)
            val magic = reader.readAscii(4)
            if (magic != MAGIC) {
                return Result.failure(IllegalArgumentException("Invalid SKNN magic: expected '$MAGIC'"))
            }

            val version = reader.readU32() ?: return truncated()
            val dtype = reader.readU32() ?: return truncated()
            val steps = reader.readU32() ?: return truncated()
            val inFeatures = reader.readU32() ?: return truncated()
            val keyFeatures = reader.readU32() ?: return truncated()
            val nConv = reader.readU32() ?: return truncated()
            val kernel = reader.readU32() ?: return truncated()
            val hidden = reader.readU32() ?: return truncated()
            val layers = reader.readU32() ?: return truncated()
            val pointer = reader.readU32() ?: return truncated()

            if (version != FORMAT_VERSION.toLong()) {
                return Result.failure(IllegalArgumentException("Unsupported SKNN version: $version"))
            }
            if (dtype != DTYPE_FLOAT32.toLong() && dtype != DTYPE_FLOAT16.toLong()) {
                return Result.failure(IllegalArgumentException("Unsupported SKNN dtype: $dtype"))
            }
            if (inFeatures != IN_FEATURES.toLong() || keyFeatures != KEY_FEATURES.toLong()) {
                return Result.failure(
                    IllegalArgumentException("Unexpected SKNN feature dims: in=$inFeatures, key=$keyFeatures")
                )
            }
            if (steps !in 2L..MAX_STEPS.toLong()) {
                return Result.failure(IllegalArgumentException("Invalid SKNN steps: $steps"))
            }
            if (nConv > MAX_CONV_LAYERS.toLong()) {
                return Result.failure(IllegalArgumentException("Invalid SKNN conv layer count: $nConv"))
            }
            if (kernel !in 1L..MAX_KERNEL_SIZE.toLong() || (kernel % 2L) == 0L) {
                return Result.failure(IllegalArgumentException("Invalid SKNN kernel size: $kernel"))
            }
            if (hidden !in 1L..MAX_HIDDEN_SIZE.toLong()) {
                return Result.failure(IllegalArgumentException("Invalid SKNN hidden size: $hidden"))
            }
            if (layers !in 1L..MAX_GRU_LAYERS.toLong()) {
                return Result.failure(IllegalArgumentException("Invalid SKNN GRU layer count: $layers"))
            }
            if (pointer !in 1L..MAX_POINTER_WIDTH.toLong()) {
                return Result.failure(IllegalArgumentException("Invalid SKNN pointer width: $pointer"))
            }

            val nConvInt = nConv.toInt()
            val convChannels = IntArray(nConvInt)
            for (i in 0 until nConvInt) {
                val ch = reader.readU32() ?: return truncated()
                if (ch !in 1L..MAX_CONV_CHANNELS.toLong()) {
                    return Result.failure(IllegalArgumentException("Invalid SKNN conv channels[$i]: $ch"))
                }
                convChannels[i] = ch.toInt()
            }

            val stepsInt = steps.toInt()
            val kernelInt = kernel.toInt()
            val hiddenInt = hidden.toInt()
            val layersInt = layers.toInt()
            val pointerInt = pointer.toInt()
            val dtypeInt = dtype.toInt()
            val expectedParams = computeExpectedParameterCount(
                convChannels = convChannels,
                kernelSize = kernelInt,
                hiddenSize = hiddenInt,
                gruLayers = layersInt,
                pointerWidth = pointerInt
            )
            val bytesPerParam = if (dtypeInt == DTYPE_FLOAT16) 2L else 4L
            val expectedTotalBytes = reader.position.toLong() + expectedParams * bytesPerParam
            if (expectedTotalBytes != bytes.size.toLong()) {
                return Result.failure(
                    IllegalArgumentException(
                        "SKNN byte count mismatch: expected $expectedTotalBytes bytes, got ${bytes.size}"
                    )
                )
            }

            reader.isHalf = dtypeInt == DTYPE_FLOAT16

            // Conv layers: exported as [cout][cin][k], transposed to [k][cin][cout].
            var cin = IN_FEATURES
            val convLayers = Array(nConvInt) { i ->
                val cout = convChannels[i]
                val rawCount = cout * cin * kernelInt
                val rawW = reader.readFiniteTensor(rawCount) ?: return nonFiniteOrTruncated("conv[$i].w")
                val bias = reader.readFiniteTensor(cout) ?: return nonFiniteOrTruncated("conv[$i].b")
                val transposed = FloatArray(rawW.size)
                for (co in 0 until cout) {
                    for (ci in 0 until cin) {
                        for (k in 0 until kernelInt) {
                            transposed[(k * cin + ci) * cout + co] =
                                rawW[(co * cin + ci) * kernelInt + k]
                        }
                    }
                }
                val layer = ConvLayer(cin, cout, transposed, bias)
                cin = cout
                layer
            }

            // Bidirectional GRU layers: PyTorch gate order (r, z, n).
            val hidden2 = 2 * hiddenInt
            val hidden3 = 3 * hiddenInt
            var gruInDim = cin
            val gruDirs = ArrayList<GruDirection>(layersInt * 2)
            for (l in 0 until layersInt) {
                for (d in 0 until 2) {
                    val rawWih = reader.readFiniteTensor(hidden3 * gruInDim)
                        ?: return nonFiniteOrTruncated("gru[$l,$d].wih")
                    val rawWhh = reader.readFiniteTensor(hidden3 * hiddenInt)
                        ?: return nonFiniteOrTruncated("gru[$l,$d].whh")
                    val bih = reader.readFiniteTensor(hidden3)
                        ?: return nonFiniteOrTruncated("gru[$l,$d].bih")
                    val bhh = reader.readFiniteTensor(hidden3)
                        ?: return nonFiniteOrTruncated("gru[$l,$d].bhh")
                    gruDirs += GruDirection(
                        wih = transpose(rawWih, hidden3, gruInDim),
                        whh = transpose(rawWhh, hidden3, hiddenInt),
                        bih = bih,
                        bhh = bhh
                    )
                }
                gruInDim = hidden2
            }

            // Pointer and blank heads.
            val rawA = reader.readFiniteTensor(pointerInt * hidden2) ?: return nonFiniteOrTruncated("pointer.A")
            val ab = reader.readFiniteTensor(pointerInt) ?: return nonFiniteOrTruncated("pointer.Ab")
            val rawB = reader.readFiniteTensor(pointerInt * KEY_FEATURES) ?: return nonFiniteOrTruncated("pointer.B")
            val bb = reader.readFiniteTensor(pointerInt) ?: return nonFiniteOrTruncated("pointer.Bb")
            val w = reader.readFiniteTensor(pointerInt) ?: return nonFiniteOrTruncated("pointer.w")
            val wb = reader.readFiniteTensor(1) ?: return nonFiniteOrTruncated("pointer.wb")
            val blankW = reader.readFiniteTensor(hidden2) ?: return nonFiniteOrTruncated("blank.w")
            val blankB = reader.readFiniteTensor(1) ?: return nonFiniteOrTruncated("blank.b")

            if (reader.remaining != 0) {
                return Result.failure(IllegalArgumentException("SKNN payload has ${reader.remaining} unexpected trailing bytes"))
            }

            val config = SknnModelConfig(
                version = FORMAT_VERSION,
                dtype = dtypeInt,
                steps = stepsInt,
                inFeatures = IN_FEATURES,
                keyFeatures = KEY_FEATURES,
                convChannels = convChannels,
                kernelSize = kernelInt,
                hiddenSize = hiddenInt,
                gruLayers = layersInt,
                pointerWidth = pointerInt,
                parameterCount = expectedParams.toInt()
            )
            return Result.success(
                SknnSwipeModelRunner(
                    config = config,
                    convs = convLayers,
                    dirs = gruDirs.toTypedArray(),
                    pointerA = transpose(rawA, pointerInt, hidden2),
                    pointerAb = ab,
                    pointerB = transpose(rawB, pointerInt, KEY_FEATURES),
                    pointerBb = bb,
                    pointerW = w,
                    pointerWb = wb[0],
                    blankW = blankW,
                    blankB = blankB[0],
                    modelName = modelName,
                    supportedLocales = supportedLocales
                )
            )
        }

        private fun truncated(): Result<SknnSwipeModelRunner> =
            Result.failure(IllegalArgumentException("Truncated SKNN header"))

        private fun nonFiniteOrTruncated(tensorName: String): Result<SknnSwipeModelRunner> =
            Result.failure(IllegalArgumentException("Invalid (truncated or non-finite) SKNN tensor: $tensorName"))

        private fun computeExpectedParameterCount(
            convChannels: IntArray,
            kernelSize: Int,
            hiddenSize: Int,
            gruLayers: Int,
            pointerWidth: Int
        ): Long {
            var params = 0L
            var cin = IN_FEATURES.toLong()
            for (coutInt in convChannels) {
                val cout = coutInt.toLong()
                params += cout * cin * kernelSize.toLong() + cout
                cin = cout
            }
            val h = hiddenSize.toLong()
            val h2 = 2L * h
            val h3 = 3L * h
            var inDim = cin
            for (l in 0 until gruLayers) {
                params += 2L * (h3 * inDim + h3 * h + 2L * h3)
                inDim = h2
            }
            val p = pointerWidth.toLong()
            params += p * h2 + p
            params += p * KEY_FEATURES.toLong() + p
            params += p + 1L
            params += h2 + 1L
            return params
        }

        private fun transpose(matrix: FloatArray, rows: Int, cols: Int): FloatArray {
            val out = FloatArray(matrix.size)
            for (r in 0 until rows) {
                val rowBase = r * cols
                for (c in 0 until cols) {
                    out[c * rows + r] = matrix[rowBase + c]
                }
            }
            return out
        }

        private fun gemvAccum(
            out: FloatArray,
            outOffset: Int,
            nOut: Int,
            x: FloatArray,
            xOffset: Int,
            nIn: Int,
            w: FloatArray,
            wOffset: Int
        ) {
            var i = 0
            while (i + 4 <= nIn) {
                val x0 = x[xOffset + i]
                val x1 = x[xOffset + i + 1]
                val x2 = x[xOffset + i + 2]
                val x3 = x[xOffset + i + 3]
                val w0 = wOffset + i * nOut
                val w1 = w0 + nOut
                val w2 = w1 + nOut
                val w3 = w2 + nOut
                for (o in 0 until nOut) {
                    out[outOffset + o] +=
                        x0 * w[w0 + o] +
                        x1 * w[w1 + o] +
                        x2 * w[w2 + o] +
                        x3 * w[w3 + o]
                }
                i += 4
            }
            while (i < nIn) {
                val xv = x[xOffset + i]
                val wRow = wOffset + i * nOut
                for (o in 0 until nOut) {
                    out[outOffset + o] += xv * w[wRow + o]
                }
                i++
            }
        }

        private fun halfToFloat(halfBits: Int): Float {
            val sign = (halfBits ushr 15) and 1
            val exp = (halfBits ushr 10) and 0x1F
            val man = halfBits and 0x3FF
            val value = when (exp) {
                0 -> Math.scalb(man.toDouble(), -24).toFloat()
                31 -> if (man != 0) Float.NaN else Float.POSITIVE_INFINITY
                else -> Math.scalb((man or 0x400).toDouble(), exp - 25).toFloat()
            }
            return if (sign != 0) -value else value
        }

        internal fun fastExp(x: Float): Float {
            val clamped = when {
                x < -87f -> -87f
                x > 87f -> 87f
                else -> x
            }
            val t = clamped * 1.44269504089f
            val n = (t + 12582912f) - 12582912f
            val r = (t - n) * 0.69314718056f
            var p = 1f / 720f
            p = p * r + 1f / 120f
            p = p * r + 1f / 24f
            p = p * r + 1f / 6f
            p = p * r + 0.5f
            p = p * r + 1f
            p = p * r + 1f
            val scale = Float.fromBits((n.toInt() + 127) shl 23)
            return p * scale
        }

        internal fun sigmoid(x: Float): Float = 1f / (1f + fastExp(-x))

        internal fun fastTanh(x: Float): Float = 1f - 2f / (fastExp(2f * x) + 1f)

        private fun lowerBound(arr: DoubleArray, size: Int, target: Double): Int {
            var lo = 0
            var hi = size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (arr[mid] < target) {
                    lo = mid + 1
                } else {
                    hi = mid
                }
            }
            return lo
        }

        private fun computeKeyPitchUnit(
            cx: DoubleArray,
            cy: DoubleArray,
            count: Int,
            nearestOut: DoubleArray
        ): Double {
            if (count < 2) return 1.0
            for (i in 0 until count) {
                var best = Double.POSITIVE_INFINITY
                for (j in 0 until count) {
                    if (i == j) continue
                    val d = hypot(cx[i] - cx[j], cy[i] - cy[j])
                    if (d < best) best = d
                }
                nearestOut[i] = best
            }
            nearestOut.sort(0, count)
            val median = nearestOut[count / 2]
            if (!median.isFinite() || median <= 0.0) return 0.0
            return 1.0 / max(1e-3, median)
        }

        private fun deduplicateKeyRects(rects: List<SknnKeyRect>): List<SknnKeyRect>? {
            val seen = HashSet<Char>(rects.size)
            val out = ArrayList<SknnKeyRect>(rects.size)
            for (rect in rects) {
                val ch = rect.char.lowercaseChar()
                if (seen.add(ch)) {
                    out += rect.copy(char = ch)
                }
            }
            return if (out.size >= 2) out else null
        }

        internal fun deriveKeyRectsFromCenters(keyCenters: List<KeyCenter>): List<SknnKeyRect>? {
            val seen = HashSet<Char>(keyCenters.size)
            val unique = ArrayList<KeyCenter>(keyCenters.size)
            for (kc in keyCenters) {
                if (!kc.x.isFinite() || !kc.y.isFinite()) return null
                val ch = kc.char.lowercaseChar()
                if (seen.add(ch)) {
                    unique += KeyCenter(ch, kc.x, kc.y)
                }
            }
            val n = unique.size
            if (n < 2) return null

            // Estimate horizontal pitch from nearest neighbor distances.
            val minDist = DoubleArray(n)
            for (i in 0 until n) {
                var best = Double.POSITIVE_INFINITY
                for (j in 0 until n) {
                    if (i == j) continue
                    val d = hypot((unique[i].x - unique[j].x).toDouble(), (unique[i].y - unique[j].y).toDouble())
                    if (d > 1e-6 && d < best) best = d
                }
                minDist[i] = if (best.isFinite()) best else 0.0
            }
            minDist.sort()
            val dxPitch = minDist[n / 2].toFloat()
            if (!dxPitch.isFinite() || dxPitch <= 0f) return null

            // Estimate vertical pitch from minimum row separation (> half horizontal pitch).
            val minRowDy = ArrayList<Float>(n)
            val rowThreshold = dxPitch * 0.5f
            for (i in 0 until n) {
                var bestDy = Float.POSITIVE_INFINITY
                for (j in 0 until n) {
                    if (i == j) continue
                    val dy = abs(unique[i].y - unique[j].y)
                    if (dy > rowThreshold && dy < bestDy) bestDy = dy
                }
                if (bestDy.isFinite()) minRowDy += bestDy
            }
            val dyPitch = if (minRowDy.isNotEmpty()) {
                minRowDy.sort()
                minRowDy[minRowDy.size / 2]
            } else {
                dxPitch
            }
            if (!dyPitch.isFinite() || dyPitch <= 0f) return null

            val halfW = dxPitch * 0.5f
            val halfH = dyPitch * 0.5f
            return unique.map { kc ->
                SknnKeyRect(
                    char = kc.char,
                    x = kc.x - halfW,
                    y = kc.y - halfH,
                    width = dxPitch,
                    height = dyPitch
                )
            }
        }
    }
}
