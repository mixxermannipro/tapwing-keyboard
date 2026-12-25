// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.ai.CloudAiClient
import com.tapwing.keyboard.ai.CloudAiResult
import com.tapwing.keyboard.ai.CloudConsentRequiredException
import com.tapwing.keyboard.ai.CloudProviderPolicy
import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.voice.CloudDictation
import com.tapwing.keyboard.voice.CloudSpeechProvider
import com.tapwing.keyboard.voice.GeminiLiveConfig
import com.tapwing.keyboard.voice.GeminiLiveDictation
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class CloudConsentEnforcementTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun cloudAiClientRewriteBlocksWithoutConsentAndAllowsWithMatchingConsent() = runTest {
        // Cloud providers are compiled out of the foss flavor (Issue #326).
        org.junit.Assume.assumeTrue(com.tapwing.keyboard.ai.DistributionCapabilities.CLOUD_ENABLED)
        val requests = AtomicInteger(0)
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val acceptThread = thread(isDaemon = true) {
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                requests.incrementAndGet()
                client.use { socket ->
                    val input = socket.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val body = """{"choices":[{"message":{"content":"Hallo Welt!"}}]}"""
                    val response = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: application/json\r\n" +
                        "Content-Length: ${body.toByteArray(StandardCharsets.UTF_8).size}\r\n" +
                        "Connection: close\r\n\r\n$body"
                    socket.getOutputStream().write(response.toByteArray(StandardCharsets.UTF_8))
                    socket.getOutputStream().flush()
                }
            }
        }
        val endpoint = "http://127.0.0.1:${server.localPort}/v1/chat/completions"
        try {
            val missing = CloudAiClient.rewrite(
                text = "Hallo Welt",
                action = WritingAction.PROOFREAD,
                locale = "de",
                provider = AiProviderType.OPENAI_COMPATIBLE,
                apiKey = "test-key",
                model = "gpt-5.4-mini",
                customEndpoint = endpoint,
                consent = null
            )
            assertTrue("Expected Failure without consent, got $missing", missing is CloudAiResult.Failure)
            assertEquals("No HTTP request may be sent without consent", 0, requests.get())

            val wrongProviderConsent = CloudProviderPolicy.requireConsent(
                setOf(AiProviderType.GROQ_API.name),
                AiProviderType.GROQ_API
            )
            val mismatched = CloudAiClient.rewrite(
                text = "Hallo Welt",
                action = WritingAction.PROOFREAD,
                locale = "de",
                provider = AiProviderType.OPENAI_COMPATIBLE,
                apiKey = "test-key",
                model = "gpt-5.4-mini",
                customEndpoint = endpoint,
                consent = wrongProviderConsent
            )
            assertTrue("Expected Failure with mismatched consent, got $mismatched", mismatched is CloudAiResult.Failure)
            assertEquals("No HTTP request may be sent with mismatched consent", 0, requests.get())

            val validConsent = CloudProviderPolicy.requireConsent(
                setOf(AiProviderType.OPENAI_COMPATIBLE.name),
                AiProviderType.OPENAI_COMPATIBLE
            )
            val ok = CloudAiClient.rewrite(
                text = "Hallo Welt",
                action = WritingAction.PROOFREAD,
                locale = "de",
                provider = AiProviderType.OPENAI_COMPATIBLE,
                apiKey = "test-key",
                model = "gpt-5.4-mini",
                customEndpoint = endpoint,
                consent = validConsent
            )
            assertTrue("Expected Success with matching consent, got $ok", ok is CloudAiResult.Success)
            assertEquals(1, requests.get())
        } finally {
            runCatching { server.close() }
            acceptThread.join(1_000L)
        }
    }

    @Test
    fun cloudAiClientTestConnectionBlocksWithoutConsent() = runTest {
        val requests = AtomicInteger(0)
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val acceptThread = thread(isDaemon = true) {
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                requests.incrementAndGet()
                client.close()
            }
        }
        val endpoint = "http://127.0.0.1:${server.localPort}/v1/chat/completions"
        try {
            val res = CloudAiClient.testConnection(
                provider = AiProviderType.OPENAI_COMPATIBLE,
                apiKey = "test-key",
                model = "gpt-5.4-mini",
                customEndpoint = endpoint,
                locale = "en",
                consent = null
            )
            assertTrue(res is CloudAiResult.Failure)
            assertEquals(0, requests.get())
        } finally {
            runCatching { server.close() }
            acceptThread.join(1_000L)
        }
    }

    @Test
    fun cloudDictationBlocksWithoutOrWithMismatchedConsentBeforeAudioOrHttpWork() = runTest {
        val dummyWav = File(tempFolder.root, "sample.wav").apply {
            writeBytes(ByteArray(64))
        }

        val noConsent = CloudDictation(
            provider = CloudSpeechProvider.GROQ,
            apiKey = "test-key",
            natural = true,
            removeFillers = true,
            autoPunctuate = true,
            consent = null
        )
        val noConsentRes = noConsent.transcribe(dummyWav, "de")
        assertTrue(noConsentRes.isFailure)
        assertTrue(noConsentRes.exceptionOrNull() is CloudConsentRequiredException)

        val wrongConsent = CloudProviderPolicy.requireConsent(
            setOf(AiProviderType.GEMINI_API.name),
            AiProviderType.GEMINI_API
        )
        val mismatched = CloudDictation(
            provider = CloudSpeechProvider.OPENAI,
            apiKey = "test-key",
            natural = true,
            removeFillers = true,
            autoPunctuate = true,
            consent = wrongConsent
        )
        val mismatchedRes = mismatched.transcribe(dummyWav, "en")
        assertTrue(mismatchedRes.isFailure)
        assertTrue(mismatchedRes.exceptionOrNull() is CloudConsentRequiredException)
    }

    @Test
    fun geminiLiveDictationNeverOpensWebSocketWithoutConsent() = runTest {
        val socketCalls = AtomicInteger(0)
        val failureCallbacks = AtomicInteger(0)
        val countingFactory = WebSocket.Factory { request, _ ->
            socketCalls.incrementAndGet()
            object : WebSocket {
                override fun request(): Request = request
                override fun queueSize(): Long = 0L
                override fun send(text: String): Boolean = false
                override fun send(bytes: ByteString): Boolean = false
                override fun close(code: Int, reason: String?): Boolean = true
                override fun cancel() {}
            }
        }

        val liveNoConsent = GeminiLiveDictation(
            config = GeminiLiveConfig("fixture-key", smartFormatting = true, languageCode = "de-DE", consent = null),
            onPreview = {},
            onFailure = { failureCallbacks.incrementAndGet() },
            socketFactory = countingFactory
        )
        val noConsentRes = liveNoConsent.finish()
        liveNoConsent.close()
        assertEquals(0, socketCalls.get())
        assertEquals(1, failureCallbacks.get())
        assertTrue(noConsentRes.isFailure)
        assertTrue(noConsentRes.exceptionOrNull() is CloudConsentRequiredException)

        val wrongConsent = CloudProviderPolicy.requireConsent(
            setOf(AiProviderType.GROQ_API.name),
            AiProviderType.GROQ_API
        )
        val liveWrongConsent = GeminiLiveDictation(
            config = GeminiLiveConfig("fixture-key", smartFormatting = true, languageCode = "de-DE", consent = wrongConsent),
            onPreview = {},
            onFailure = { failureCallbacks.incrementAndGet() },
            socketFactory = countingFactory
        )
        val wrongRes = liveWrongConsent.finish()
        liveWrongConsent.close()
        assertEquals(0, socketCalls.get())
        assertTrue(wrongRes.isFailure)
        assertTrue(wrongRes.exceptionOrNull() is CloudConsentRequiredException)
    }

    @Test
    fun httpAndWebSocketClientsAreRestrictedToCentralAllowlistedFiles() {
        val srcRoot = listOf(
            File("app/src/main/java/com/tapwing/keyboard"),
            File("src/main/java/com/tapwing/keyboard")
        ).firstOrNull { it.isDirectory }
        assertTrue("Could not locate main Kotlin source directory", srcRoot != null)

        val allowlistedFiles = setOf(
            "CloudAiClient.kt",
            "CloudDictation.kt",
            "GeminiLiveDictation.kt",
            "LocalModelManager.kt",
            "OfflineDictionaryPackManager.kt"
        )
        val violations = srcRoot!!.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name !in allowlistedFiles }
            .filter { file ->
                val text = file.readText()
                "HttpURLConnection" in text || "OkHttpClient" in text
            }
            .map { it.name }
            .toList()

        assertTrue(
            "Unexpected HTTP/WebSocket client usage outside central allowlist: $violations",
            violations.isEmpty()
        )
        assertFalse(CloudProviderPolicy.isConsentValid(null, AiProviderType.GEMINI_API))
        assertTrue(CloudProviderPolicy.isConsentValid(null, AiProviderType.LOCAL_RULES))
    }
}
