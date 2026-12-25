// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import android.content.Context
import android.net.Uri
import com.tapwing.keyboard.BuildConfig
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

sealed interface ModelInstallState {
    data object NotInstalled : ModelInstallState
    data class Downloading(val progress: Float, val downloadedBytes: Long, val totalBytes: Long) : ModelInstallState
    data class Extracting(val progress: Float) : ModelInstallState
    data class Installed(val filePath: String, val sizeBytes: Long) : ModelInstallState
    data class Error(val message: String) : ModelInstallState
}

/**
 * Downloads, extracts, imports, validates, and deletes on-device speech and LLM models
 * (Sherpa-ONNX directory packages, Whisper .bin files, and GGUF language models) inside app-private noBackupFilesDir.
 */
class LocalModelManager(
    context: Context,
    private val isUserUnlocked: () -> Boolean = {
        TapwingPreferencesRepository.isUserUnlocked(context.applicationContext)
    }
) {

    private val appContext = context.applicationContext
    private val modelsRoot: File by lazy {
        File(appContext.noBackupFilesDir ?: appContext.filesDir, "tapwing_models")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _states = MutableStateFlow<Map<String, ModelInstallState>>(emptyMap())
    val states: StateFlow<Map<String, ModelInstallState>> = _states.asStateFlow()

    init {
        NativeModelMemoryGuard.init(appContext)
        if (isUserUnlocked()) {
            refreshStatesAsync()
        }
    }

    fun onUserUnlocked() {
        if (isUserUnlocked()) {
            refreshStatesAsync()
        }
    }

    fun refreshStatesAsync() {
        if (!isUserUnlocked()) return
        scope.launch { refreshStates() }
    }

    fun close() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        scope.coroutineContext[Job]?.cancel()
    }

    fun refreshStates() {
        if (!isUserUnlocked()) return
        _states.update { currentMap ->
            val next = LinkedHashMap<String, ModelInstallState>()
            LocalModelCatalog.allModels.forEach { spec ->
                val current = currentMap[spec.id]
                val isDownloadingOrExtracting =
                    activeJobs[spec.id]?.isActive == true ||
                        current is ModelInstallState.Downloading ||
                        current is ModelInstallState.Extracting

                if (isDownloadingOrExtracting && (current is ModelInstallState.Downloading || current is ModelInstallState.Extracting)) {
                    next[spec.id] = current
                } else if (spec.kind.isSherpa) {
                    val dir = sherpaModelDirFor(spec)
                    if (!isDownloadingOrExtracting && current !is ModelInstallState.Error) {
                        cleanupOrphanArtifactsFor(spec)
                    }
                    if (hasValidSherpaInstallation(spec, dir)) {
                        next[spec.id] = ModelInstallState.Installed(dir.absolutePath, directorySizeBytes(dir))
                    } else {
                        if (dir.exists()) dir.deleteRecursively()
                        next[spec.id] = ModelInstallState.NotInstalled
                    }
                } else {
                    val file = modelFileFor(spec)
                    if (!isDownloadingOrExtracting && current !is ModelInstallState.Error) {
                        cleanupOrphanArtifactsFor(spec)
                    }
                    if (file.isFile && file.length() > MIN_VALID_MODEL_BYTES && hasValidModelHeader(file, spec.kind)) {
                        next[spec.id] = ModelInstallState.Installed(file.absolutePath, file.length())
                    } else {
                        if (file.isFile && (file.length() <= MIN_VALID_MODEL_BYTES || !hasValidModelHeader(file, spec.kind))) {
                            file.delete()
                        }
                        next[spec.id] = ModelInstallState.NotInstalled
                    }
                }
            }
            next
        }
    }

    private fun cleanupOrphanArtifactsFor(spec: LocalModelSpec) {
        if (spec.kind.isSherpa) {
            val dir = sherpaModelDirFor(spec)
            val parent = dir.parentFile ?: return
            File(parent, "${spec.id}.tar.bz2.part").delete()
            File(parent, "${spec.id}.tar.bz2.part.etag").delete()
            File(parent, "${spec.id}.tmp").deleteRecursively()
        } else {
            val target = modelFileFor(spec)
            val parent = target.parentFile ?: return
            File(parent, "${spec.fileName}.part").delete()
            File(parent, "${spec.fileName}.part.etag").delete()
        }
    }

    fun modelFileFor(spec: LocalModelSpec): File {
        return when {
            spec.kind.isSherpa -> sherpaModelDirFor(spec)
            spec.kind.isLlm -> {
                val dir = File(modelsRoot, "llm")
                if (!dir.exists()) dir.mkdirs()
                File(dir, spec.fileName)
            }
            spec.kind.isAudioLlm -> {
                val dir = File(modelsRoot, "audio_llm")
                if (!dir.exists()) dir.mkdirs()
                File(dir, spec.fileName)
            }
            else -> {
                val dir = File(modelsRoot, "whisper")
                if (!dir.exists()) dir.mkdirs()
                File(dir, spec.fileName)
            }
        }
    }

    fun sherpaModelDirFor(spec: LocalModelSpec): File {
        val dir = File(modelsRoot, "sherpa")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, spec.id)
    }

    fun installedModelFile(modelId: String): File? {
        if (!isUserUnlocked()) return null
        val spec = LocalModelCatalog.findById(modelId) ?: return null
        return if (spec.kind.isSherpa) {
            val dir = sherpaModelDirFor(spec)
            if (hasValidSherpaInstallation(spec, dir)) dir else null
        } else {
            val f = modelFileFor(spec)
            if (f.isFile && f.length() > MIN_VALID_MODEL_BYTES && hasValidModelHeader(f, spec.kind)) f else null
        }
    }

    /**
     * Picks the best installed on-device speech model for the active locale:
     * 1) Preferred model if installed, fits RAM (when specified), supports the active locale (and multilingual if requested)
     * 2) Catalog recommendation for the normalized locale (and RAM budget when specified) if installed
     * 3) When preferMultilingual=true, installed speech models with native multilingual code-switching
     * 4) Next-gen Sherpa-ONNX model supporting the active locale
     * 5) Any installed Whisper model (supports all locales)
     * 6) Fallback without RAM filter, preferred model regardless of locale, or any installed speech model
     */
    @JvmOverloads
    fun bestInstalledSpeechModel(
        preferredId: String,
        locale: String,
        preferMultilingual: Boolean = false,
        totalRamGb: Int? = null
    ): Pair<LocalModelSpec, File>? {
        if (!isUserUnlocked()) return null
        val resolvedFiles = HashMap<String, File?>()
        fun resolveFile(id: String): File? {
            if (resolvedFiles.containsKey(id)) return resolvedFiles[id]
            return installedModelFile(id).also { resolvedFiles[id] = it }
        }
        val chosen = selectBestInstalledSpeechSpec(
            isInstalled = { id -> resolveFile(id) != null },
            preferredId = preferredId,
            locale = locale,
            preferMultilingual = preferMultilingual,
            totalRamGb = totalRamGb
        ) ?: return null
        val file = resolveFile(chosen.id) ?: return null
        return chosen to file
    }

    /**
     * Picks the best installed on-device GGUF LLM for local writing aid & dictation cleanup.
     */
    fun bestInstalledLlmModel(preferredId: String): Pair<LocalModelSpec, File>? {
        val preferred = LocalModelCatalog.findById(preferredId)?.takeIf { it.kind.isLlm }
        if (preferred != null) {
            installedModelFile(preferred.id)?.let { return preferred to it }
        }
        for (spec in LocalModelCatalog.llmModels) {
            installedModelFile(spec.id)?.let { return spec to it }
        }
        return null
    }

    /**
     * Picks the best installed on-device LiteRT-LM Audio-LLM (e.g. Gemma 4 E2B / E4B).
     */
    fun bestInstalledAudioLlmModel(preferredId: String): Pair<LocalModelSpec, File>? {
        val preferred = LocalModelCatalog.findById(preferredId)?.takeIf { it.kind.isAudioLlm }
        if (preferred != null) {
            installedModelFile(preferred.id)?.let { return preferred to it }
        }
        for (spec in LocalModelCatalog.audioLlmModels) {
            installedModelFile(spec.id)?.let { return spec to it }
        }
        return null
    }

    fun firstInstalledModel(kind: LocalModelKind, preferredId: String): Pair<LocalModelSpec, File>? {
        val preferred = LocalModelCatalog.findById(preferredId)
        if (preferred != null && preferred.kind == kind) {
            val f = installedModelFile(preferred.id)
            if (f != null) return preferred to f
        }
        for (spec in LocalModelCatalog.allModels) {
            if (spec.kind == kind) {
                val f = installedModelFile(spec.id)
                if (f != null) return spec to f
            }
        }
        return null
    }

    fun startDownload(spec: LocalModelSpec) {
        if (!DistributionCapabilities.IN_APP_DOWNLOADS_ENABLED) {
            // foss: no network permission; models arrive via importModelFromUri (Issue #326).
            updateState(spec.id, ModelInstallState.Error("In-app downloads are not part of this build; import the model file instead"))
            return
        }
        if (activeJobs[spec.id]?.isActive == true) return
        val totalRam = NativeModelMemoryGuard.deviceTotalRamBytes()
        if (totalRam != null && !NativeModelMemoryGuard.hasEnoughRam(totalRam, spec.minRamGb)) {
            updateState(
                spec.id,
                ModelInstallState.Error(NativeModelMemoryGuard.insufficientRamMessage(spec, totalRam))
            )
            return
        }
        if (!modelsRoot.exists()) modelsRoot.mkdirs()
        if (!hasEnoughStorageForDownload(modelsRoot.usableSpace, spec)) {
            val needMb = requiredSpaceMbFor(spec)
            updateState(
                spec.id,
                ModelInstallState.Error("Not enough free storage (need ~${needMb} MB)")
            )
            return
        }
        val job = scope.launch {
            try {
                if (spec.kind.isSherpa) {
                    downloadAndInstallSherpa(spec)
                } else {
                    downloadAndInstallSingleFile(spec)
                }
            } finally {
                activeJobs.remove(spec.id)
            }
        }
        activeJobs[spec.id] = job
    }

    private suspend fun downloadAndInstallSingleFile(spec: LocalModelSpec) {
        val target = modelFileFor(spec)
        val part = File(target.parentFile, "${spec.fileName}.part")
        val maxBytes = if (spec.exactSizeBytes > 0L) spec.exactSizeBytes else spec.approxSizeMb * 1_200_000L
        val resumeOffset = if (part.isFile) part.length().coerceAtLeast(0L) else 0L
        updateState(spec.id, ModelInstallState.Downloading((resumeOffset.toFloat() / maxBytes.coerceAtLeast(1L)).coerceIn(0f, 0.99f), resumeOffset, maxBytes))
        try {
            val digest = downloadWithResume(spec.downloadUrl, part, maxBytes) { downloaded, total ->
                val effectiveTotal = if (total > 0L) total else maxBytes
                val progress = (downloaded.toFloat() / effectiveTotal.toFloat()).coerceIn(0f, 0.99f)
                updateState(spec.id, ModelInstallState.Downloading(progress, downloaded, effectiveTotal))
            }
            val integrity = DownloadIntegrityVerifier.verify(
                file = part,
                expectedSizeBytes = spec.exactSizeBytes,
                expectedSha256 = spec.sha256,
                precomputedSha256 = digest
            )
            if (integrity.isFailure || !part.isFile || part.length() <= MIN_VALID_MODEL_BYTES || !hasValidModelHeader(part, spec.kind)) {
                part.delete()
                File(part.parentFile, "${part.name}.etag").delete()
                val msg = integrity.exceptionOrNull()?.localizedMessage ?: "Downloaded file failed integrity verification"
                updateState(spec.id, ModelInstallState.Error(msg))
                return
            }
            if (spec.kind.isLlm) {
                LocalLlmEngine.unloadIfModelBlocking(target.absolutePath)
            } else if (spec.kind.isAudioLlm) {
                LocalAudioLlmEngine.unloadIfModelBlocking(target.absolutePath)
            } else {
                LocalInferenceEngine.unloadIfModelBlocking(target.absolutePath)
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            File(part.parentFile, "${part.name}.etag").delete()
            updateState(spec.id, ModelInstallState.Installed(target.absolutePath, target.length()))
        } catch (ce: CancellationException) {
            part.delete()
            File(part.parentFile, "${part.name}.etag").delete()
            updateState(spec.id, ModelInstallState.NotInstalled)
            throw ce
        } catch (se: SecurityException) {
            part.delete()
            File(part.parentFile, "${part.name}.etag").delete()
            updateState(spec.id, ModelInstallState.Error(se.localizedMessage ?: "Download blocked"))
        } catch (ex: Exception) {
            if (ex !is IOException) {
                part.delete()
                File(part.parentFile, "${part.name}.etag").delete()
            }
            updateState(spec.id, ModelInstallState.Error(ex.localizedMessage ?: "Download failed"))
        }
    }

    private suspend fun downloadAndInstallSherpa(spec: LocalModelSpec) {
        val targetDir = sherpaModelDirFor(spec)
        val parentDir = targetDir.parentFile ?: modelsRoot
        val archivePart = File(parentDir, "${spec.id}.tar.bz2.part")
        val extractTmpDir = File(parentDir, "${spec.id}.tmp")
        val estBytes = if (spec.exactSizeBytes > 0L) spec.exactSizeBytes else spec.approxSizeMb * 1_000_000L
        val resumeOffset = if (archivePart.isFile) archivePart.length().coerceAtLeast(0L) else 0L
        updateState(spec.id, ModelInstallState.Downloading(((resumeOffset.toFloat() / estBytes.coerceAtLeast(1L)) * 0.85f).coerceIn(0f, 0.85f), resumeOffset, estBytes))
        try {
            val digest = downloadWithResume(spec.downloadUrl, archivePart, estBytes) { downloaded, total ->
                val effectiveTotal = if (total > 0L) total else estBytes
                val progress = ((downloaded.toFloat() / effectiveTotal.toFloat()) * 0.85f).coerceIn(0f, 0.85f)
                updateState(spec.id, ModelInstallState.Downloading(progress, downloaded, effectiveTotal))
            }
            val integrity = DownloadIntegrityVerifier.verify(
                file = archivePart,
                expectedSizeBytes = spec.exactSizeBytes,
                expectedSha256 = spec.sha256,
                precomputedSha256 = digest
            )
            if (integrity.isFailure || !archivePart.isFile || archivePart.length() <= MIN_VALID_MODEL_BYTES) {
                archivePart.delete()
                File(archivePart.parentFile, "${archivePart.name}.etag").delete()
                val msg = integrity.exceptionOrNull()?.localizedMessage ?: "Downloaded archive failed integrity check"
                updateState(spec.id, ModelInstallState.Error(msg))
                return
            }
            updateState(spec.id, ModelInstallState.Extracting(0.86f))
            if (extractTmpDir.exists()) extractTmpDir.deleteRecursively()
            extractTmpDir.mkdirs()

            val coroutineCtx = currentCoroutineContext()
            TarBz2Extractor.extract(
                archiveFile = archivePart,
                targetDir = extractTmpDir,
                checkCancelled = { coroutineCtx.ensureActive() }
            ) { count, _ ->
                val frac = (0.86f + (count.coerceAtMost(5) / 5f) * 0.12f).coerceIn(0.86f, 0.99f)
                updateState(spec.id, ModelInstallState.Extracting(frac))
            }
            archivePart.delete()
            File(archivePart.parentFile, "${archivePart.name}.etag").delete()

            if (!hasValidSherpaInstallation(spec, extractTmpDir)) {
                extractTmpDir.deleteRecursively()
                updateState(spec.id, ModelInstallState.Error("Extracted archive missing required ONNX files"))
                return
            }

            SherpaOnnxEngine.unloadIfModelBlocking(spec.id)
            if (targetDir.exists()) targetDir.deleteRecursively()
            if (!extractTmpDir.renameTo(targetDir)) {
                extractTmpDir.copyRecursively(targetDir, overwrite = true)
                extractTmpDir.deleteRecursively()
            }
            updateState(spec.id, ModelInstallState.Installed(targetDir.absolutePath, directorySizeBytes(targetDir)))
        } catch (ce: CancellationException) {
            archivePart.delete()
            File(archivePart.parentFile, "${archivePart.name}.etag").delete()
            extractTmpDir.deleteRecursively()
            updateState(spec.id, ModelInstallState.NotInstalled)
            throw ce
        } catch (se: SecurityException) {
            archivePart.delete()
            File(archivePart.parentFile, "${archivePart.name}.etag").delete()
            extractTmpDir.deleteRecursively()
            updateState(spec.id, ModelInstallState.Error(se.localizedMessage ?: "Archive failed security validation"))
        } catch (ex: Exception) {
            if (ex !is IOException) {
                archivePart.delete()
                File(archivePart.parentFile, "${archivePart.name}.etag").delete()
            }
            extractTmpDir.deleteRecursively()
            updateState(spec.id, ModelInstallState.Error(ex.localizedMessage ?: "Download failed"))
        }
    }

    fun cancelDownload(modelId: String) {
        activeJobs.remove(modelId)?.cancel()
        val spec = LocalModelCatalog.findById(modelId)
        if (spec != null) {
            cleanupOrphanArtifactsFor(spec)
        }
        _states.update { current ->
            val next = LinkedHashMap(current)
            next.remove(modelId)
            next
        }
        refreshStates()
    }

    fun deleteModel(modelId: String) {
        activeJobs.remove(modelId)?.cancel()
        scope.launch {
            deleteModelBlocking(modelId)
        }
    }

    suspend fun deleteModelBlocking(modelId: String) = withContext(Dispatchers.IO) {
        activeJobs.remove(modelId)?.cancel()
        val spec = LocalModelCatalog.findById(modelId) ?: return@withContext
        if (spec.kind.isSherpa) {
            SherpaOnnxEngine.unloadIfModelBlocking(spec.id)
            val dir = sherpaModelDirFor(spec)
            if (dir.exists()) dir.deleteRecursively()
        } else {
            val target = modelFileFor(spec)
            if (spec.kind.isLlm) {
                LocalLlmEngine.unloadIfModelBlocking(target.absolutePath)
            } else if (spec.kind.isAudioLlm) {
                LocalAudioLlmEngine.unloadIfModelBlocking(target.absolutePath)
            } else {
                LocalInferenceEngine.unloadIfModelBlocking(target.absolutePath)
            }
            if (target.exists()) target.delete()
        }
        cleanupOrphanArtifactsFor(spec)
        _states.update { current ->
            val next = LinkedHashMap(current)
            next.remove(modelId)
            next
        }
        refreshStates()
    }

    suspend fun importModelFromUri(spec: LocalModelSpec, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        if (!modelsRoot.exists()) modelsRoot.mkdirs()
        if (!hasEnoughStorageForDownload(modelsRoot.usableSpace, spec)) {
            val needMb = requiredSpaceMbFor(spec)
            updateState(spec.id, ModelInstallState.Error("Not enough free storage (need ~${needMb} MB)"))
            return@withContext false
        }

        if (spec.kind.isSherpa) {
            val targetDir = sherpaModelDirFor(spec)
            val parentDir = targetDir.parentFile ?: modelsRoot
            val archivePart = File(parentDir, "${spec.id}.tar.bz2.part")
            val extractTmpDir = File(parentDir, "${spec.id}.tmp")
            updateState(spec.id, ModelInstallState.Downloading(0.15f, 0L, spec.approxSizeMb * 1_000_000L))
            return@withContext runCatchingCancellable {
                copyUriWithSizeLimit(uri, archivePart, MAX_IMPORT_BYTES)

                updateState(spec.id, ModelInstallState.Extracting(0.86f))
                if (extractTmpDir.exists()) extractTmpDir.deleteRecursively()
                extractTmpDir.mkdirs()
                val ctx = currentCoroutineContext()
                TarBz2Extractor.extract(
                    archiveFile = archivePart,
                    targetDir = extractTmpDir,
                    checkCancelled = { ctx.ensureActive() }
                )
                archivePart.delete()

                if (!hasValidSherpaInstallation(spec, extractTmpDir)) {
                    extractTmpDir.deleteRecursively()
                    updateState(spec.id, ModelInstallState.Error("Selected archive is missing required model files"))
                    return@withContext false
                }
                SherpaOnnxEngine.unloadIfModelBlocking(spec.id)
                if (targetDir.exists()) targetDir.deleteRecursively()
                if (!extractTmpDir.renameTo(targetDir)) {
                    extractTmpDir.copyRecursively(targetDir, overwrite = true)
                    extractTmpDir.deleteRecursively()
                }
                updateState(spec.id, ModelInstallState.Installed(targetDir.absolutePath, directorySizeBytes(targetDir)))
                true
            }.getOrElse { ex ->
                archivePart.delete()
                extractTmpDir.deleteRecursively()
                updateState(spec.id, ModelInstallState.Error(ex.localizedMessage ?: "Import failed"))
                false
            }
        }

        val target = modelFileFor(spec)
        val part = File(target.parentFile, "${spec.fileName}.part")
        updateState(spec.id, ModelInstallState.Downloading(0.1f, 0L, spec.approxSizeMb * 1_000_000L))
        return@withContext runCatchingCancellable {
            copyUriWithSizeLimit(uri, part, MAX_IMPORT_BYTES)

            if (!part.isFile || part.length() <= MIN_VALID_MODEL_BYTES || !hasValidModelHeader(part, spec.kind)) {
                part.delete()
                val errMsg = when {
                    spec.kind.isLlm -> "Selected file is not a valid GGUF language model"
                    spec.kind.isAudioLlm -> "Selected file is not a valid LiteRT-LM audio model"
                    else -> "Selected file is not a valid Whisper speech model"
                }
                updateState(spec.id, ModelInstallState.Error(errMsg))
                return@withContext false
            }
            if (spec.kind.isLlm) {
                LocalLlmEngine.unloadIfModelBlocking(target.absolutePath)
            } else if (spec.kind.isAudioLlm) {
                LocalAudioLlmEngine.unloadIfModelBlocking(target.absolutePath)
            } else {
                LocalInferenceEngine.unloadIfModelBlocking(target.absolutePath)
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            updateState(spec.id, ModelInstallState.Installed(target.absolutePath, target.length()))
            true
        }.getOrElse { ex ->
            part.delete()
            updateState(spec.id, ModelInstallState.Error(ex.localizedMessage ?: "Import failed"))
            false
        }
    }

    private suspend fun copyUriWithSizeLimit(uri: Uri, dest: File, maxBytes: Long) {
        val ctx = currentCoroutineContext()
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { output ->
                val buffer = ByteArray(32 * 1024)
                var total = 0L
                while (true) {
                    ctx.ensureActive()
                    val n = input.read(buffer)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) {
                        throw SecurityException("Imported model exceeds max allowed size ($maxBytes bytes)")
                    }
                    output.write(buffer, 0, n)
                }
                output.flush()
            }
        } ?: error("Cannot open selected model file")
    }

    internal suspend fun downloadWithResume(
        startUrl: String,
        dest: File,
        maxBytes: Long,
        allowLoopbackHttpForTests: Boolean = false,
        maxRetries: Int = 2,
        retryDelayMs: Long = 800L,
        onProgress: (Long, Long) -> Unit
    ): String {
        val etagFile = File(dest.parentFile, "${dest.name}.etag")
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                downloadSingleAttempt(
                    startUrl = startUrl,
                    dest = dest,
                    etagFile = etagFile,
                    maxBytes = maxBytes,
                    allowLoopbackHttpForTests = allowLoopbackHttpForTests,
                    onProgress = onProgress
                )
                return DownloadIntegrityVerifier.sha256Of(dest)
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: SecurityException) {
                throw se
            } catch (ioe: IOException) {
                if (attempt >= maxRetries) throw ioe
                attempt++
                delay(retryDelayMs * attempt)
            }
        }
    }

    private suspend fun downloadSingleAttempt(
        startUrl: String,
        dest: File,
        etagFile: File,
        maxBytes: Long,
        allowLoopbackHttpForTests: Boolean,
        onProgress: (Long, Long) -> Unit
    ) {
        var existingBytes = if (dest.isFile) dest.length().coerceAtLeast(0L) else 0L
        if (maxBytes > 0L && existingBytes > maxBytes) {
            dest.delete()
            etagFile.delete()
            existingBytes = 0L
        }
        val savedEtag = if (existingBytes > 0L && etagFile.isFile) {
            etagFile.readText().trim().takeIf { it.isNotEmpty() }
        } else null

        var currentUrl = startUrl
        var redirects = 0
        var conn: HttpURLConnection
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!isAllowedDownloadUrl(currentUrl, allowLoopbackHttpForTests)) {
                throw SecurityException("Blocked non-HTTPS model download URL")
            }
            conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "TapwingKeyboard/${BuildConfig.VERSION_NAME} (Android)")
                if (existingBytes > 0L) {
                    setRequestProperty("Range", "bytes=$existingBytes-")
                    if (savedEtag != null) {
                        setRequestProperty("If-Range", savedEtag)
                    }
                }
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location") ?: error("Redirect without Location")
                conn.disconnect()
                val nextUrl = URL(URL(currentUrl), loc).toString()
                if (!isAllowedDownloadUrl(nextUrl, allowLoopbackHttpForTests)) {
                    throw SecurityException("Blocked non-HTTPS redirect target")
                }
                currentUrl = nextUrl
                redirects++
                if (redirects > 10) error("Too many redirects")
                continue
            }
            if (code == HttpURLConnection.HTTP_ENTITY_TOO_LARGE || code == 416) {
                conn.disconnect()
                dest.delete()
                etagFile.delete()
                if (existingBytes > 0L) {
                    existingBytes = 0L
                    redirects = 0
                    currentUrl = startUrl
                    continue
                }
                throw IOException("HTTP $code")
            }
            if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                conn.disconnect()
                if (code in 500..599 || code == 429) {
                    throw IOException("HTTP $code")
                }
                error("HTTP $code")
            }
            break
        }

        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { conn.disconnect() }
        }
        try {
            val isPartial = conn.responseCode == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L
            val contentLength = conn.contentLengthLong
            val total = if (isPartial) {
                parseContentRangeTotal(conn.getHeaderField("Content-Range"))
                    ?: if (contentLength > 0L) existingBytes + contentLength else -1L
            } else {
                contentLength
            }
            if (maxBytes > 0L && total > maxBytes) {
                throw SecurityException("Model download exceeds expected size ($total > $maxBytes)")
            }

            conn.getHeaderField("ETag")?.trim()?.takeIf { it.isNotEmpty() }?.let { etag ->
                runCatching { etagFile.writeText(etag) }
            }

            val appendMode = isPartial
            if (!appendMode && existingBytes > 0L) {
                existingBytes = 0L
            }

            conn.inputStream.use { input ->
                FileOutputStream(dest, appendMode).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var downloaded = existingBytes
                    var lastReportMs = 0L
                    while (currentCoroutineContext().isActive) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        downloaded += read
                        if (maxBytes > 0L && downloaded > maxBytes) {
                            throw SecurityException("Downloaded stream exceeded expected size limit ($maxBytes bytes)")
                        }
                        output.write(buffer, 0, read)
                        val now = System.currentTimeMillis()
                        if (now - lastReportMs >= 160L) {
                            lastReportMs = now
                            onProgress(downloaded, total)
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    output.flush()
                    onProgress(downloaded, total)
                }
            }
        } finally {
            cancelHandle?.dispose()
            conn.disconnect()
        }
    }

    private fun updateState(id: String, state: ModelInstallState) {
        _states.update { current ->
            val next = LinkedHashMap(current)
            next[id] = state
            next
        }
    }

    companion object {
        private const val MIN_VALID_MODEL_BYTES = 1_000_000L
        private const val MIN_VALID_ONNX_BYTES = 10_240L
        private const val MAX_IMPORT_BYTES = 4_000_000_000L

        @Volatile
        private var instance: LocalModelManager? = null

        fun getInstance(context: Context): LocalModelManager {
            return instance ?: synchronized(this) {
                instance ?: LocalModelManager(context.applicationContext).also { instance = it }
            }
        }

        internal fun isHttpsUrl(raw: String): Boolean = runCatching {
            val u = URL(raw.trim())
            u.protocol.equals("https", ignoreCase = true) && u.host.isNotBlank()
        }.getOrDefault(false)

        private fun isAllowedDownloadUrl(raw: String, allowLoopbackHttpForTests: Boolean): Boolean {
            if (isHttpsUrl(raw)) return true
            if (!allowLoopbackHttpForTests) return false
            return runCatching {
                val u = URL(raw.trim())
                u.protocol.equals("http", ignoreCase = true) &&
                    (u.host == "127.0.0.1" || u.host.equals("localhost", ignoreCase = true))
            }.getOrDefault(false)
        }

        private fun parseContentRangeTotal(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            val slashIdx = header.lastIndexOf('/')
            if (slashIdx < 0 || slashIdx + 1 >= header.length) return null
            val totalPart = header.substring(slashIdx + 1).trim()
            if (totalPart == "*") return null
            return totalPart.toLongOrNull()
        }

        internal fun requiredSpaceMbFor(spec: LocalModelSpec): Long {
            val factor = if (spec.kind.isSherpa) 2.8 else 1.15
            return (spec.approxSizeMb * factor).toLong().coerceAtLeast(spec.approxSizeMb + 20L)
        }

        internal fun hasEnoughStorageForDownload(
            usableSpaceBytes: Long,
            spec: LocalModelSpec,
            allowUnknownZeroSpace: Boolean = false
        ): Boolean {
            if (usableSpaceBytes <= 0L) return allowUnknownZeroSpace
            val neededBytes = requiredSpaceMbFor(spec) * 1_000_000L
            return usableSpaceBytes >= neededBytes
        }

        internal fun hasValidModelHeader(file: File, kind: LocalModelKind): Boolean {
            return runCatching {
                val hdr = ByteArray(4)
                file.inputStream().use { input ->
                    if (input.read(hdr) < 4) return false
                }
                val s = String(hdr, Charsets.US_ASCII)
                when (kind) {
                    LocalModelKind.WHISPER_STT -> s in setOf("lmgg", "ggml", "fmgg", "ggmf", "tjgg", "ggjt", "GGUF")
                    LocalModelKind.LOCAL_LLM -> s == "GGUF"
                    LocalModelKind.LOCAL_AUDIO_LLM -> s == "LITE"
                    LocalModelKind.SHERPA_STREAMING,
                    LocalModelKind.SHERPA_TRANSDUCER,
                    LocalModelKind.SHERPA_CANARY -> false
                }
            }.getOrDefault(false)
        }

        internal fun selectBestInstalledSpeechSpec(
            installedIds: Set<String>,
            preferredId: String,
            locale: String,
            preferMultilingual: Boolean = false,
            totalRamGb: Int? = null
        ): LocalModelSpec? = selectBestInstalledSpeechSpec(
            isInstalled = { it in installedIds },
            preferredId = preferredId,
            locale = locale,
            preferMultilingual = preferMultilingual,
            totalRamGb = totalRamGb
        )

        private fun selectBestInstalledSpeechSpec(
            isInstalled: (String) -> Boolean,
            preferredId: String,
            locale: String,
            preferMultilingual: Boolean,
            totalRamGb: Int?
        ): LocalModelSpec? {
            val normalizedLocale = LocalModelCatalog.normalizeSpeechLocale(locale)
            val preferred = LocalModelCatalog.findById(preferredId)?.takeIf { it.kind.isSpeechModel }
            val recommended = LocalModelCatalog.recommendedForLocale(
                locale = normalizedLocale,
                multilingual = preferMultilingual,
                totalRamGb = totalRamGb
            )

            fun fitsRam(spec: LocalModelSpec): Boolean =
                totalRamGb == null || spec.minRamGb <= totalRamGb

            fun pick(requireRamFit: Boolean): LocalModelSpec? {
                if (preferred != null &&
                    (!requireRamFit || fitsRam(preferred)) &&
                    preferred.supportsLocale(normalizedLocale) &&
                    (!preferMultilingual || preferred.supportsMultilingualCodeSwitching) &&
                    isInstalled(preferred.id)
                ) {
                    return preferred
                }
                if ((!requireRamFit || fitsRam(recommended)) &&
                    recommended.supportsLocale(normalizedLocale) &&
                    (!preferMultilingual || recommended.supportsMultilingualCodeSwitching) &&
                    isInstalled(recommended.id)
                ) {
                    return recommended
                }
                if (preferMultilingual) {
                    LocalModelCatalog.speechModels.firstOrNull { spec ->
                        (!requireRamFit || fitsRam(spec)) &&
                            spec.supportsMultilingualCodeSwitching &&
                            spec.supportsLocale(normalizedLocale) &&
                            isInstalled(spec.id)
                    }?.let { return it }
                }
                if (preferred != null &&
                    (!requireRamFit || fitsRam(preferred)) &&
                    preferred.supportsLocale(normalizedLocale) &&
                    isInstalled(preferred.id)
                ) {
                    return preferred
                }
                LocalModelCatalog.sherpaModels.firstOrNull { spec ->
                    (!requireRamFit || fitsRam(spec)) &&
                        spec.supportsLocale(normalizedLocale) &&
                        isInstalled(spec.id)
                }?.let { return it }
                LocalModelCatalog.whisperModels.firstOrNull { spec ->
                    (!requireRamFit || fitsRam(spec)) &&
                        spec.supportsLocale(normalizedLocale) &&
                        isInstalled(spec.id)
                }?.let { return it }
                return null
            }

            if (totalRamGb != null) {
                pick(requireRamFit = true)?.let { return it }
            }
            pick(requireRamFit = false)?.let { return it }

            if (preferred != null && isInstalled(preferred.id)) return preferred
            return LocalModelCatalog.speechModels.firstOrNull { isInstalled(it.id) }
        }

        internal fun hasValidSherpaInstallation(spec: LocalModelSpec, dir: File): Boolean {
            if (!spec.kind.isSherpa || !dir.isDirectory || spec.requiredFiles.isEmpty()) return false
            return spec.requiredFiles.all { name ->
                val f = File(dir, name)
                if (!f.isFile || f.length() == 0L) return@all false
                if (name.endsWith(".onnx", ignoreCase = true)) f.length() >= MIN_VALID_ONNX_BYTES else true
            }
        }

        private fun directorySizeBytes(dir: File): Long {
            if (!dir.exists()) return 0L
            return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
    }
}
