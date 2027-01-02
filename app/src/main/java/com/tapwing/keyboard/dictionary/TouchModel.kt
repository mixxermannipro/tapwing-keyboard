// SPDX-License-Identifier: MIT

package com.tapwing.keyboard.dictionary

import android.content.Context
import com.tapwing.keyboard.data.AndroidKeyStoreFileCodec
import com.tapwing.keyboard.data.EncryptedFileStore
import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.TextEncryptionCodec
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Single captured touch coordinate for spatial noisy-channel decoding.
 * Coordinates use the same coordinate space as [KeyCenter] (grid-local pixels).
 */
data class TapSample(
    val x: Float,
    val y: Float,
    val key: Char
)

/**
 * Pure spatial touch likelihood model for Noisy Channel typing correction.
 *
 * Computes Gaussian log-likelihood of observed [TapSample] coordinates given a candidate word
 * and keyboard [KeyCenter] geometry, optionally adjusted by aggregated per-key personal offsets.
 */
object TouchModel {
    private const val FALLBACK_SIGMA_X = 40f
    private const val FALLBACK_SIGMA_Y = 48f
    private const val SIGMA_X_RATIO = 0.30f
    private const val SIGMA_Y_RATIO = 0.34f
    private const val UNKNOWN_KEY_LOG_P = -4.5
    private const val TRANSPOSITION_PENALTY = -1.2
    private const val GAP_PENALTY = -2.5
    private const val MAX_SQUARED_Z = 24.0

    fun logLikelihood(
        taps: List<TapSample>,
        candidate: String,
        keyCenters: List<KeyCenter>,
        personalOffsets: Map<Char, Pair<Float, Float>> = emptyMap()
    ): Double {
        if (taps.isEmpty() || candidate.isEmpty() || keyCenters.isEmpty()) return 0.0
        val centerByChar = HashMap<Char, KeyCenter>(keyCenters.size)
        for (kc in keyCenters) {
            centerByChar[kc.char.lowercaseChar()] = kc
        }
        val (sigmaX, sigmaY) = estimateSigmas(keyCenters)
        val n = taps.size
        val m = candidate.length

        fun tapScore(tap: TapSample, ch: Char): Double {
            if (!tap.x.isFinite() || !tap.y.isFinite()) {
                return if (tap.key.lowercaseChar() == ch.lowercaseChar()) 0.0 else -2.5
            }
            val lower = ch.lowercaseChar()
            val baseChar = LanguageVocabularies.foldCharBase(lower)
            val kc = centerByChar[lower] ?: centerByChar[baseChar] ?: return UNKNOWN_KEY_LOG_P
            val off = personalOffsets[lower]
            val cx = kc.x + (off?.first ?: 0f)
            val cy = kc.y + (off?.second ?: 0f)
            val dx = (tap.x - cx) / sigmaX
            val dy = (tap.y - cy) / sigmaY
            val sq = (dx * dx + dy * dy).toDouble().coerceAtMost(MAX_SQUARED_Z)
            return -0.5 * sq
        }

        if (n == m) {
            var direct = 0.0
            for (i in 0 until n) {
                direct += tapScore(taps[i], candidate[i])
            }
            var best = direct
            // Check single adjacent transposition (e.g. "teh" -> "the")
            for (i in 0 until n - 1) {
                val basePair = tapScore(taps[i], candidate[i]) + tapScore(taps[i + 1], candidate[i + 1])
                val swappedPair = tapScore(taps[i], candidate[i + 1]) + tapScore(taps[i + 1], candidate[i])
                val candidateScore = direct - basePair + swappedPair + TRANSPOSITION_PENALTY
                if (candidateScore > best) {
                    best = candidateScore
                }
            }
            return best
        }

        if (n + 1 == m) {
            // One omitted tap relative to candidate
            var best = Double.NEGATIVE_INFINITY
            for (skip in 0 until m) {
                var sum = GAP_PENALTY
                var ti = 0
                for (ci in 0 until m) {
                    if (ci == skip) continue
                    sum += tapScore(taps[ti], candidate[ci])
                    ti++
                }
                if (sum > best) best = sum
            }
            return if (best.isFinite()) best else UNKNOWN_KEY_LOG_P * m
        }

        if (n == m + 1) {
            // One extra/inserted tap relative to candidate
            var best = Double.NEGATIVE_INFINITY
            for (drop in 0 until n) {
                var sum = GAP_PENALTY
                var ci = 0
                for (ti in 0 until n) {
                    if (ti == drop) continue
                    sum += tapScore(taps[ti], candidate[ci])
                    ci++
                }
                if (sum > best) best = sum
            }
            return if (best.isFinite()) best else UNKNOWN_KEY_LOG_P * n
        }

        // Larger length delta: conservative prefix-aligned fallback with per-gap penalty
        val lenDiff = abs(n - m)
        val overlap = minOf(n, m)
        var sum = lenDiff * GAP_PENALTY
        for (i in 0 until overlap) {
            sum += tapScore(taps[i], candidate[i])
        }
        return sum
    }

    /**
     * Computes average per-character spatial log-likelihood so candidates of different lengths
     * can be compared fairly against the raw typed word.
     */
    fun meanLogLikelihood(
        taps: List<TapSample>,
        candidate: String,
        keyCenters: List<KeyCenter>,
        personalOffsets: Map<Char, Pair<Float, Float>> = emptyMap()
    ): Double {
        if (taps.isEmpty() || candidate.isEmpty() || keyCenters.isEmpty()) return 0.0
        val denom = maxOf(taps.size, candidate.length).coerceAtLeast(1)
        return logLikelihood(taps, candidate, keyCenters, personalOffsets) / denom
    }

    internal fun estimateSigmas(keyCenters: List<KeyCenter>): Pair<Float, Float> {
        if (keyCenters.size < 2) return FALLBACK_SIGMA_X to FALLBACK_SIGMA_Y
        val dxCandidates = ArrayList<Float>(keyCenters.size)
        val dyCandidates = ArrayList<Float>(keyCenters.size)
        for (i in keyCenters.indices) {
            val a = keyCenters[i]
            var minSameRowDx = Float.MAX_VALUE
            var minDiffRowDy = Float.MAX_VALUE
            for (j in keyCenters.indices) {
                if (i == j) continue
                val b = keyCenters[j]
                val dy = abs(b.y - a.y)
                val dx = abs(b.x - a.x)
                if (dy < 20f && dx > 5f && dx < minSameRowDx) {
                    minSameRowDx = dx
                } else if (dy > 20f && dy < minDiffRowDy) {
                    minDiffRowDy = dy
                }
            }
            if (minSameRowDx < Float.MAX_VALUE) dxCandidates += minSameRowDx
            if (minDiffRowDy < Float.MAX_VALUE) dyCandidates += minDiffRowDy
        }
        val keyW = if (dxCandidates.isNotEmpty()) {
            dxCandidates.sort()
            dxCandidates[dxCandidates.size / 2]
        } else {
            FALLBACK_SIGMA_X / SIGMA_X_RATIO
        }
        val keyH = if (dyCandidates.isNotEmpty()) {
            dyCandidates.sort()
            dyCandidates[dyCandidates.size / 2]
        } else {
            FALLBACK_SIGMA_Y / SIGMA_Y_RATIO
        }
        val sigmaX = (keyW * SIGMA_X_RATIO).coerceAtLeast(8f)
        val sigmaY = (keyH * SIGMA_Y_RATIO).coerceAtLeast(8f)
        return sigmaX to sigmaY
    }

    internal fun isOffsetPlausible(dx: Float, dy: Float, keyWidth: Float, keyHeight: Float): Boolean {
        if (!dx.isFinite() || !dy.isFinite()) return false
        val maxDist = hypot(keyWidth.toDouble(), keyHeight.toDouble()) * 0.65
        return hypot(dx.toDouble(), dy.toDouble()) <= maxDist
    }

    /**
     * Generates plausible alternative spellings formed by substituting 1 (or 2 when two taps
     * are both noticeably off-center) characters with spatially nearby keys from [keyCenters].
     * Returns only strings accepted by [isKnownWord].
     */
    fun spatialNeighborWords(
        taps: List<TapSample>,
        keyCenters: List<KeyCenter>,
        personalOffsets: Map<Char, Pair<Float, Float>> = emptyMap(),
        isKnownWord: (String) -> Boolean
    ): List<String> {
        if (taps.isEmpty() || keyCenters.size < 2 || taps.size > 24) return emptyList()
        val (sigmaX, sigmaY) = estimateSigmas(keyCenters)
        val n = taps.size
        val chars = CharArray(n) { taps[it].key.lowercaseChar() }

        // For each position, find up to 3 nearest alternative keys with plausible Gaussian distance.
        val alternatives = Array(n) { idx ->
            val tap = taps[idx]
            if (!tap.x.isFinite() || !tap.y.isFinite()) {
                emptyList()
            } else {
                val orig = chars[idx]
                val scored = ArrayList<Pair<Char, Double>>(6)
                for (kc in keyCenters) {
                    val ch = kc.char.lowercaseChar()
                    if (!ch.isLetter() || ch == orig) continue
                    val off = personalOffsets[ch]
                    val dx = (tap.x - (kc.x + (off?.first ?: 0f))) / sigmaX
                    val dy = (tap.y - (kc.y + (off?.second ?: 0f))) / sigmaY
                    val sq = (dx * dx + dy * dy).toDouble()
                    if (sq <= 11.0) {
                        scored += ch to sq
                    }
                }
                scored.sortBy { it.second }
                scored.take(3)
            }
        }

        val out = LinkedHashSet<String>(16)
        // 1-substitution spatial neighbors
        for (i in 0 until n) {
            val orig = chars[i]
            for ((alt, _) in alternatives[i]) {
                chars[i] = alt
                val candidate = String(chars)
                if (isKnownWord(candidate)) out += candidate
            }
            chars[i] = orig
        }

        // 2-substitution spatial neighbors only for the top 3 most ambiguous positions
        val ambiguous = (0 until n)
            .filter { alternatives[it].isNotEmpty() }
            .sortedBy { alternatives[it].first().second }
            .take(3)
        for (aIdx in ambiguous.indices) {
            val i = ambiguous[aIdx]
            val origI = chars[i]
            val topI = alternatives[i].take(2)
            for (bIdx in aIdx + 1 until ambiguous.size) {
                val j = ambiguous[bIdx]
                val origJ = chars[j]
                val topJ = alternatives[j].take(2)
                for ((altI, _) in topI) {
                    chars[i] = altI
                    for ((altJ, _) in topJ) {
                        chars[j] = altJ
                        val candidate = String(chars)
                        if (isKnownWord(candidate)) out += candidate
                    }
                }
                chars[j] = origJ
            }
            chars[i] = origI
        }

        return out.toList()
    }
}

/**
 * Privacy-preserving encrypted store of per-key aggregated tap offset averages,
 * partitioned by [OneHandedMode] (`OFF`, `LEFT`, `RIGHT`) so two-handed, left-handed,
 * and right-handed thumb drift profiles never pollute each other.
 *
 * Stores ONLY `(handMode, lowercaseChar, meanDx, meanDy, count)` — never raw text, words,
 * sentences, timestamps, or coordinates of individual taps. Disabled automatically in private,
 * password, incognito, and `IME_FLAG_NO_PERSONALIZED_LEARNING` fields.
 */
class PersonalTouchOffsetStore(
    private val file: File,
    private val codec: TextEncryptionCodec,
    private val minSamplesPerKey: Int = MIN_SAMPLES_PER_KEY,
    private val maxOffsetPx: Float = MAX_OFFSET_PX,
    private val synchronousPersistence: Boolean = true
) {
    private data class KeyStat(
        var sumDx: Double = 0.0,
        var sumDy: Double = 0.0,
        var count: Int = 0
    )

    private val statsByHand = ConcurrentHashMap<OneHandedMode, ConcurrentHashMap<Char, KeyStat>>()
    private val lock = Any()
    private var dirtyWrites = 0
    private var storeGeneration = 0L
    @Volatile
    private var flushScheduled = false

    init {
        if (synchronousPersistence) {
            loadFromDisk(expectedGeneration = 0L)
        } else {
            ioExecutor.execute {
                loadFromDisk(expectedGeneration = 0L)
            }
        }
    }

    fun recordTapOffset(
        key: Char,
        dx: Float,
        dy: Float,
        allowed: Boolean,
        handMode: OneHandedMode = OneHandedMode.OFF
    ) {
        if (!allowed || !key.isLetter()) return
        if (!dx.isFinite() || !dy.isFinite()) return
        val clampedDx = dx.coerceIn(-maxOffsetPx, maxOffsetPx).toDouble()
        val clampedDy = dy.coerceIn(-maxOffsetPx, maxOffsetPx).toDouble()
        val lower = key.lowercaseChar()
        var syncPayload: Pair<String, Long>? = null
        var shouldScheduleAsync = false
        synchronized(lock) {
            val bucket = statsByHand.getOrPut(handMode) { ConcurrentHashMap() }
            val stat = bucket.getOrPut(lower) { KeyStat() }
            if (stat.count >= MAX_SAMPLES_PER_KEY) {
                // Exponential decay so long-term ergonomics adapt without unbounded counts.
                val scale = 0.9
                stat.sumDx *= scale
                stat.sumDy *= scale
                stat.count = (stat.count * scale).toInt().coerceAtLeast(1)
            }
            stat.sumDx += clampedDx
            stat.sumDy += clampedDy
            stat.count += 1
            dirtyWrites += 1
            if (dirtyWrites >= FLUSH_EVERY_WRITES) {
                if (synchronousPersistence) {
                    syncPayload = snapshotForFlushLocked() to storeGeneration
                } else if (!flushScheduled) {
                    flushScheduled = true
                    shouldScheduleAsync = true
                }
            }
        }
        syncPayload?.let { (plaintext, gen) ->
            writeSnapshotToDisk(plaintext, gen)
        }
        if (shouldScheduleAsync) {
            ioExecutor.execute {
                flushAsyncNow()
            }
        }
    }

    fun offsetsSnapshot(handMode: OneHandedMode = OneHandedMode.OFF): Map<Char, Pair<Float, Float>> {
        synchronized(lock) {
            val bucket = statsByHand[handMode] ?: return emptyMap()
            if (bucket.isEmpty()) return emptyMap()
            val out = HashMap<Char, Pair<Float, Float>>(bucket.size)
            for ((ch, stat) in bucket) {
                if (stat.count < minSamplesPerKey) continue
                val meanDx = (stat.sumDx / stat.count).toFloat().coerceIn(-maxOffsetPx, maxOffsetPx)
                val meanDy = (stat.sumDy / stat.count).toFloat().coerceIn(-maxOffsetPx, maxOffsetPx)
                out[ch] = meanDx to meanDy
            }
            return out
        }
    }

    fun flush() {
        val payload = synchronized(lock) {
            if (dirtyWrites <= 0) return
            snapshotForFlushLocked() to storeGeneration
        }
        writeSnapshotToDisk(payload.first, payload.second)
    }

    fun flushAsync() {
        val shouldSchedule = synchronized(lock) {
            if (dirtyWrites <= 0 || flushScheduled) false
            else {
                flushScheduled = true
                true
            }
        }
        if (shouldSchedule) {
            ioExecutor.execute {
                flushAsyncNow()
            }
        }
    }

    private fun flushAsyncNow() {
        val payload = synchronized(lock) {
            flushScheduled = false
            if (dirtyWrites <= 0) return
            snapshotForFlushLocked() to storeGeneration
        }
        writeSnapshotToDisk(payload.first, payload.second)
    }

    fun clear() {
        synchronized(lock) {
            storeGeneration += 1L
            statsByHand.clear()
            dirtyWrites = 0
            flushScheduled = false
        }
        if (synchronousPersistence) {
            if (file.exists()) {
                runCatching { file.delete() }
            }
        } else {
            ioExecutor.execute {
                if (file.exists()) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    private fun snapshotForFlushLocked(): String {
        val sb = StringBuilder(64)
        for (hand in OneHandedMode.entries) {
            val bucket = statsByHand[hand] ?: continue
            for ((ch, stat) in bucket.entries.sortedBy { it.key }) {
                if (stat.count <= 0) continue
                val meanDx = (stat.sumDx / stat.count).coerceIn(-maxOffsetPx.toDouble(), maxOffsetPx.toDouble())
                val meanDy = (stat.sumDy / stat.count).coerceIn(-maxOffsetPx.toDouble(), maxOffsetPx.toDouble())
                if (hand != OneHandedMode.OFF) {
                    sb.append(hand.name).append('|')
                }
                sb.append(ch).append(':')
                    .append("%.2f".format(java.util.Locale.ROOT, meanDx)).append(',')
                    .append("%.2f".format(java.util.Locale.ROOT, meanDy)).append(',')
                    .append(stat.count).append('\n')
            }
        }
        dirtyWrites = 0
        return sb.toString()
    }

    private fun writeSnapshotToDisk(plaintext: String, expectedGeneration: Long) {
        val stillCurrent = synchronized(lock) { storeGeneration == expectedGeneration }
        if (!stillCurrent) return
        EncryptedFileStore.writeEncryptedAtomically(
            file = file,
            plaintext = plaintext,
            codec = codec,
            tempPrefix = "touch_offsets_"
        )
    }

    private fun loadFromDisk(expectedGeneration: Long) {
        val res = EncryptedFileStore.readDecrypted(file, codec) ?: return
        val parsedByHand = HashMap<OneHandedMode, HashMap<Char, KeyStat>>()
        for (rawLine in res.plaintext.lineSequence()) {
            val raw = rawLine.trim()
            if (raw.isEmpty()) continue
            val pipeIdx = raw.indexOf('|')
            val hand: OneHandedMode
            val line: String
            if (pipeIdx > 0) {
                hand = OneHandedMode.entries.firstOrNull { it.name == raw.substring(0, pipeIdx) } ?: continue
                line = raw.substring(pipeIdx + 1)
            } else {
                hand = OneHandedMode.OFF
                line = raw
            }
            if (line.length < 5 || line[1] != ':') continue
            val ch = line[0].lowercaseChar()
            if (!ch.isLetter()) continue
            val parts = line.substring(2).split(',')
            if (parts.size != 3) continue
            val meanDx = parts[0].toDoubleOrNull() ?: continue
            val meanDy = parts[1].toDoubleOrNull() ?: continue
            val count = parts[2].toIntOrNull()?.coerceIn(1, MAX_SAMPLES_PER_KEY) ?: continue
            if (!meanDx.isFinite() || !meanDy.isFinite()) continue
            val clampedDx = meanDx.coerceIn(-maxOffsetPx.toDouble(), maxOffsetPx.toDouble())
            val clampedDy = meanDy.coerceIn(-maxOffsetPx.toDouble(), maxOffsetPx.toDouble())
            parsedByHand.getOrPut(hand) { HashMap() }[ch] =
                KeyStat(sumDx = clampedDx * count, sumDy = clampedDy * count, count = count)
        }
        val legacyPlaintextToRewrite = synchronized(lock) {
            if (storeGeneration != expectedGeneration) return
            for ((hand, parsed) in parsedByHand) {
                val bucket = statsByHand.getOrPut(hand) { ConcurrentHashMap() }
                for ((ch, diskStat) in parsed) {
                    val existing = bucket[ch]
                    if (existing == null) {
                        bucket[ch] = diskStat
                    } else {
                        // Merge taps recorded on the main thread before async load completed
                        val totalCount = (existing.count + diskStat.count).coerceAtMost(MAX_SAMPLES_PER_KEY)
                        val scale = if (existing.count + diskStat.count > MAX_SAMPLES_PER_KEY) {
                            MAX_SAMPLES_PER_KEY.toDouble() / (existing.count + diskStat.count)
                        } else 1.0
                        existing.sumDx = (diskStat.sumDx + existing.sumDx) * scale
                        existing.sumDy = (diskStat.sumDy + existing.sumDy) * scale
                        existing.count = totalCount
                    }
                }
            }
            if (res.wasLegacyPlaintext) snapshotForFlushLocked() to storeGeneration else null
        }
        legacyPlaintextToRewrite?.let { (plaintext, gen) ->
            writeSnapshotToDisk(plaintext, gen)
        }
    }

    companion object {
        const val FILE_NAME = "personal_touch_offsets.enc"
        private const val KEY_ALIAS = "tapwing_touch_offsets_v1"
        private const val MIN_SAMPLES_PER_KEY = 5
        private const val MAX_SAMPLES_PER_KEY = 500
        private const val MAX_OFFSET_PX = 35f
        private const val FLUSH_EVERY_WRITES = 20

        private val ioExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "tapwing-touch-offsets-io").apply { isDaemon = true }
        }

        @Volatile
        private var instance: PersonalTouchOffsetStore? = null

        fun getInstance(context: Context): PersonalTouchOffsetStore {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: run {
                    val appCtx = context.applicationContext ?: context
                    val file = File(appCtx.noBackupFilesDir, FILE_NAME)
                    val codec = AndroidKeyStoreFileCodec(KEY_ALIAS)
                    PersonalTouchOffsetStore(
                        file = file,
                        codec = codec,
                        synchronousPersistence = false
                    ).also { instance = it }
                }
            }
        }

        internal fun flushExistingAsync() {
            instance?.flushAsync()
        }

        internal fun clearInstanceForWipe(context: Context) {
            instance?.clear() ?: run {
                val appCtx = context.applicationContext ?: context
                val file = File(appCtx.noBackupFilesDir, FILE_NAME)
                if (file.exists()) {
                    runCatching { file.delete() }
                }
            }
        }
    }
}
