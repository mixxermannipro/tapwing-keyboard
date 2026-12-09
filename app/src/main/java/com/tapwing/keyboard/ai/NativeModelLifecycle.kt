// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import android.app.ActivityManager
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Heavy native model slots that share the IME process address space.
 * Only one slot may be resident in memory at a time to prevent in-process OOM / lmkd kills.
 */
enum class NativeModelSlot {
    LLM,
    SHERPA_OFFLINE,
    SHERPA_ONLINE,
    WHISPER
}

/**
 * Guards against loading or downloading native AI/speech models whose RAM requirement
 * exceeds the device's physical memory.
 */
object NativeModelMemoryGuard {

    // Android ActivityManager.MemoryInfo.totalMem typically reports ~85–92% of marketed RAM
    // (e.g., 4 GB device ≈ 3.6–3.8 GB, 8 GB device ≈ 7.3–7.6 GB) due to kernel/GPU reservations.
    private const val MARKETED_GB_TOLERANCE = 0.85
    private const val BYTES_PER_GIB = 1024.0 * 1024.0 * 1024.0

    @Volatile
    private var cachedTotalRamBytes: Long? = null

    fun init(context: Context) {
        if (cachedTotalRamBytes != null) return
        val total = runCatching {
            val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val info = ActivityManager.MemoryInfo()
                am.getMemoryInfo(info)
                info.totalMem.takeIf { it > 0L }
            } else {
                null
            }
        }.getOrNull()
        if (total != null) {
            cachedTotalRamBytes = total
        }
    }

    internal fun setDeviceRamOverrideForTests(totalRamBytes: Long?) {
        cachedTotalRamBytes = totalRamBytes
    }

    fun deviceTotalRamBytes(): Long? = cachedTotalRamBytes

    fun hasEnoughRam(totalRamBytes: Long, minRamGb: Int): Boolean {
        if (minRamGb <= 0 || totalRamBytes <= 0L) return true
        val requiredBytes = (minRamGb.toDouble() * MARKETED_GB_TOLERANCE * BYTES_PER_GIB).toLong()
        return totalRamBytes >= requiredBytes
    }

    fun insufficientRamMessage(spec: LocalModelSpec, totalRamBytes: Long): String {
        val deviceGb = String.format(Locale.US, "%.1f", totalRamBytes / BYTES_PER_GIB)
        return "Not enough RAM for ${spec.displayName} (requires ${spec.minRamGb} GB RAM, device has ~${deviceGb} GB)"
    }

    fun requireSufficientRam(spec: LocalModelSpec, totalRamBytes: Long? = cachedTotalRamBytes) {
        val total = totalRamBytes ?: return
        if (!hasEnoughRam(total, spec.minRamGb)) {
            throw IllegalStateException(insufficientRamMessage(spec, total))
        }
    }

    /**
     * Returns true on 8+ GB devices where keeping a lightweight streaming speech recognizer (~100 MB)
     * resident alongside a small local cleanup LLM avoids repeated cold-load thrashing.
     */
    fun canCoexistLightSpeechAndLlm(totalRamBytes: Long? = cachedTotalRamBytes): Boolean {
        val total = totalRamBytes ?: return false
        return hasEnoughRam(total, 8)
    }
}

/**
 * Reusable, unit-testable lifecycle controller for a native model engine slot.
 * Coordinates:
 * - Mutual exclusion across slots (single heavy native model resident at a time)
 * - Deterministic blocking unload before disk deletion/overwrite (preventing SIGBUS on mmap'd files)
 * - Deferred `pendingUnload` when non-blocking unload is requested during active inference
 * - Active cancellation watcher for blocking JNI calls with timeout
 */
internal class NativeEngineSlotController(
    val slot: NativeModelSlot,
    private val idleUnloadMs: Long = 60_000L,
    private val watchdogScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val onCancelNativeInference: () -> Unit = {},
    private val onReleaseNative: () -> Unit = {},
    private val onEvictOtherSlots: suspend (NativeModelSlot) -> Unit = {}
) {
    private val mutex = Mutex()
    private val pendingUnload = AtomicBoolean(false)
    private var idleUnloadJob: Job? = null

    @Volatile
    var loadedModelId: String? = null
        private set

    fun scheduleIdleUnload() {
        if (idleUnloadMs <= 0L) return
        idleUnloadJob?.cancel()
        idleUnloadJob = watchdogScope.launch {
            delay(idleUnloadMs)
            unloadAllNonBlocking()
        }
    }

    fun cancelIdleUnload() {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
    }

    suspend fun <T> withLoadedModel(
        modelId: String,
        spec: LocalModelSpec? = null,
        totalRamBytes: Long? = NativeModelMemoryGuard.deviceTotalRamBytes(),
        timeoutMs: Long? = null,
        loadNative: () -> Unit,
        block: () -> T
    ): T {
        if (spec != null) {
            NativeModelMemoryGuard.requireSufficientRam(spec, totalRamBytes)
        }
        if (loadedModelId != modelId) {
            onEvictOtherSlots(slot)
        }
        return mutex.withLock {
            cancelIdleUnload()
            try {
                if (loadedModelId != modelId) {
                    if (loadedModelId != null) {
                        releaseLocked()
                    }
                    loadNative()
                    loadedModelId = modelId
                }
                if (timeoutMs != null && timeoutMs > 0L) {
                    runBlockingNativeWithTimeout(timeoutMs, block)
                } else {
                    block()
                }
            } finally {
                if (pendingUnload.getAndSet(false)) {
                    releaseLocked()
                } else if (loadedModelId != null) {
                    scheduleIdleUnload()
                }
            }
        }
    }

    private suspend fun <T> runBlockingNativeWithTimeout(timeoutMs: Long, block: () -> T): T {
        val finished = AtomicBoolean(false)
        val timedOut = AtomicBoolean(false)
        val watcher = watchdogScope.launch {
            delay(timeoutMs)
            if (finished.compareAndSet(false, true)) {
                timedOut.set(true)
                runCatching { onCancelNativeInference() }
            }
        }
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null && finished.compareAndSet(false, true)) {
                runCatching { onCancelNativeInference() }
            }
        }
        val result = try {
            block()
        } finally {
            finished.set(true)
            watcher.cancel()
            cancelHandle?.dispose()
        }
        try {
            currentCoroutineContext().ensureActive()
        } catch (ce: CancellationException) {
            throw ce
        }
        if (timedOut.get()) {
            throw IllegalStateException("Native inference timeout after ${timeoutMs}ms")
        }
        return result
    }

    fun unloadIfModelNonBlocking(modelId: String) {
        if (!mutex.tryLock()) {
            if (loadedModelId == modelId) {
                pendingUnload.set(true)
            }
            return
        }
        try {
            if (loadedModelId == modelId) {
                cancelIdleUnload()
                releaseLocked()
            }
        } finally {
            mutex.unlock()
        }
    }

    fun unloadAllNonBlocking() {
        if (!mutex.tryLock()) {
            if (loadedModelId != null) {
                pendingUnload.set(true)
            }
            return
        }
        try {
            cancelIdleUnload()
            releaseLocked()
        } finally {
            mutex.unlock()
        }
    }

    suspend fun unloadIfModelBlocking(modelId: String) {
        cancelIdleUnload()
        if (loadedModelId == modelId) {
            pendingUnload.set(true)
            runCatching { onCancelNativeInference() }
        }
        mutex.withLock {
            if (loadedModelId == modelId) {
                releaseLocked()
            }
            pendingUnload.set(false)
        }
    }

    suspend fun unloadAllBlocking() {
        cancelIdleUnload()
        if (loadedModelId != null) {
            pendingUnload.set(true)
            runCatching { onCancelNativeInference() }
        }
        mutex.withLock {
            releaseLocked()
            pendingUnload.set(false)
        }
    }

    private fun releaseLocked() {
        if (loadedModelId == null) return
        runCatching { onReleaseNative() }
        loadedModelId = null
    }
}
