// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import android.content.Context
import android.content.ContextWrapper
import com.tapwing.keyboard.ai.DownloadIntegrityVerifier
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.ai.TarBz2Extractor
import com.tapwing.keyboard.dictionary.OfflineDictionaryPackManager
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class ModelIntegrityAndArchiveSecurityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun verifyAcceptsExactSizeAndSha256AndRejectsTampering() {
        val sample = File(tempFolder.root, "model.bin").apply {
            writeBytes("tapwing-verified-payload".toByteArray())
        }
        val expectedHash = DownloadIntegrityVerifier.sha256Of(sample)
        val expectedSize = sample.length()

        assertTrue(DownloadIntegrityVerifier.verify(sample, expectedSize, expectedHash).isSuccess)
        assertTrue(DownloadIntegrityVerifier.verify(sample, expectedSize + 1, expectedHash).isFailure)
        val corruptedHash = (if (expectedHash.first() == '0') '1' else '0') + expectedHash.drop(1)
        assertTrue(DownloadIntegrityVerifier.verify(sample, expectedSize, corruptedHash).isFailure)
        assertTrue(DownloadIntegrityVerifier.verify(sample, expectedSize, "invalid-sha").isFailure)
    }

    @Test
    fun everyCatalogModelHasPinnedHttpsUrlExactSizeSha256AndLicense() {
        val hexRegex = Regex("^[0-9a-f]{64}$")
        assertTrue("Expected non-empty model catalog", LocalModelCatalog.allModels.isNotEmpty())
        LocalModelCatalog.allModels.forEach { spec ->
            assertTrue("${spec.id} must use HTTPS", spec.downloadUrl.startsWith("https://"))
            assertTrue("${spec.id} must have exactSizeBytes > 0", spec.exactSizeBytes > 0L)
            assertTrue("${spec.id} must have 64-hex sha256", hexRegex.matches(spec.sha256))
            assertTrue("${spec.id} must declare licenseName", spec.licenseName.isNotBlank())
            assertTrue("${spec.id} must declare licenseUrl", spec.licenseUrl.startsWith("https://"))
            assertTrue("${spec.id} must declare attributionNotice", spec.attributionNotice.isNotBlank())
        }
    }

    @Test
    fun everyDictionaryPackHasCommitPinnedUrlExactSizeSha256AndLicense() {
        val hexRegex = Regex("^[0-9a-f]{64}$")
        assertTrue("Expected non-empty pack catalog", OfflineDictionaryPackManager.availablePacks.isNotEmpty())
        OfflineDictionaryPackManager.availablePacks.forEach { pack ->
            assertTrue("${pack.langCode} must use HTTPS", pack.downloadUrl.startsWith("https://"))
            assertFalse("${pack.langCode} must not use mutable refs/heads URL", "/refs/heads/" in pack.downloadUrl)
            assertTrue("${pack.langCode} must have exactSizeBytes > 0", pack.exactSizeBytes > 0L)
            assertTrue("${pack.langCode} must have 64-hex sha256", hexRegex.matches(pack.sha256))
            assertTrue("${pack.langCode} must declare licenseName", pack.licenseName.isNotBlank())
        }
    }

    @Test
    fun tarBz2ExtractorRejectsBackslashNullByteAndEntryBombs() {
        val backslashRejected = runCatching {
            TarBz2Extractor.sanitizeEntryPath("model\\evil.bin")
        }.exceptionOrNull() is SecurityException
        assertTrue("Backslash entry must throw SecurityException", backslashRejected)

        val nulRejected = runCatching {
            TarBz2Extractor.sanitizeEntryPath("model/evil\u0000.bin")
        }.exceptionOrNull() is SecurityException
        assertTrue("NUL byte entry must throw SecurityException", nulRejected)

        val archive = File(tempFolder.root, "bomb.tar.bz2")
        val rawOut = ByteArrayOutputStream()
        BZip2CompressorOutputStream(rawOut).use { bz ->
            TarArchiveOutputStream(bz).use { tar ->
                for (i in 1..10) {
                    val dirEntry = TarArchiveEntry("root/dir$i/")
                    tar.putArchiveEntry(dirEntry)
                    tar.closeArchiveEntry()
                }
            }
        }
        archive.writeBytes(rawOut.toByteArray())

        val bombThrown = runCatching {
            TarBz2Extractor.extract(
                archiveFile = archive,
                targetDir = File(tempFolder.root, "bomb_out"),
                maxExtractedFiles = 5,
                maxTotalEntries = 5
            )
        }.exceptionOrNull() is SecurityException
        assertTrue("Expected SecurityException on directory entry bomb", bombThrown)
    }

    @Test
    fun downloadWithResumeSupportsHttp206AndTransientRetries() = runBlocking {
        val fullPayload = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz".toByteArray()
        val expectedSha = DownloadIntegrityVerifier.sha256Of(
            File(tempFolder.root, "expected.bin").apply { writeBytes(fullPayload) }
        )
        val requests = AtomicInteger(0)
        val observedRangeHeader = AtomicInteger(0)
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val serverThread = thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use { s ->
                    val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                    var rangeHeader: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Range:", ignoreCase = true)) {
                            rangeHeader = line.substringAfter(':').trim()
                        }
                    }
                    val attempt = requests.incrementAndGet()
                    val out = s.getOutputStream()
                    if (attempt == 1) {
                        val hdr = "HTTP/1.1 500 Internal Server Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        out.write(hdr.toByteArray(Charsets.US_ASCII))
                        out.flush()
                    } else if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                        observedRangeHeader.incrementAndGet()
                        val start = rangeHeader.removePrefix("bytes=").substringBefore("-").toInt()
                        val remaining = fullPayload.copyOfRange(start, fullPayload.size)
                        val hdr = buildString {
                            append("HTTP/1.1 206 Partial Content\r\n")
                            append("ETag: \"v1\"\r\n")
                            append("Content-Range: bytes $start-${fullPayload.size - 1}/${fullPayload.size}\r\n")
                            append("Content-Length: ${remaining.size}\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        out.write(hdr.toByteArray(Charsets.US_ASCII))
                        out.write(remaining)
                        out.flush()
                    }
                }
            }
        }
        try {
            val dest = File(tempFolder.root, "model.bin.part").apply {
                writeBytes(fullPayload.copyOfRange(0, 20))
            }
            File(tempFolder.root, "model.bin.part.etag").writeText("\"v1\"")
            val fakeCtx = object : ContextWrapper(null) {
                override fun getApplicationContext(): Context = this
                override fun getNoBackupFilesDir(): File = tempFolder.root
                override fun getFilesDir(): File = tempFolder.root
            }
            val manager = LocalModelManager(fakeCtx, isUserUnlocked = { false })
            val sha = manager.downloadWithResume(
                startUrl = "http://127.0.0.1:${server.localPort}/model.bin",
                dest = dest,
                maxBytes = 10_000L,
                allowLoopbackHttpForTests = true,
                retryDelayMs = 10L,
                onProgress = { _, _ -> }
            )
            assertEquals(expectedSha, sha)
            assertEquals(2, requests.get())
            assertEquals(1, observedRangeHeader.get())
            assertTrue(dest.readBytes().contentEquals(fullPayload))
            manager.close()
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    private fun assertFalse(message: String, condition: Boolean) {
        org.junit.Assert.assertFalse(message, condition)
    }
}
