// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.SecureKeyStorage
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.stt.CloudRateLimitTracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class CloudAiClientOkHttpCooldownTest {

    @Before
    fun setUp() {
        CloudRateLimitTracker.shared.clear()
    }

    @After
    fun tearDown() {
        CloudRateLimitTracker.shared.clear()
    }

    private data class RecordedRequest(
        val requestLine: String,
        val headers: Map<String, String>,
        val body: String
    )

    private inner class LocalHttpServer(
        private val handler: (Socket, RecordedRequest) -> Unit
    ) : AutoCloseable {
        val serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val requestCount = AtomicInteger(0)
        val lastRequest = AtomicReference<RecordedRequest?>()
        val port: Int get() = serverSocket.localPort
        val baseUrl: String get() = "http://127.0.0.1:$port"

        private val acceptThread = thread(isDaemon = true, name = "test-http-${serverSocket.localPort}") {
            while (!serverSocket.isClosed) {
                val client = runCatching { serverSocket.accept() }.getOrNull() ?: break
                thread(isDaemon = true, name = "test-conn-${serverSocket.localPort}") {
                    client.use { socket ->
                        val req = runCatching { readHttpRequest(socket) }.getOrNull() ?: return@use
                        requestCount.incrementAndGet()
                        lastRequest.set(req)
                        try {
                            handler(socket, req)
                        } catch (_: Throwable) {
                            // Test socket may be closed abruptly by client cancellation.
                        }
                    }
                }
            }
        }

        override fun close() {
            try {
                serverSocket.close()
            } catch (_: Throwable) {
            }
            acceptThread.join(1_000L)
        }
    }

    private fun readHttpRequest(socket: Socket): RecordedRequest {
        val input = BufferedInputStream(socket.getInputStream())
        val headerBytes = ByteArrayOutputStream()
        var state = 0
        while (true) {
            val b = input.read()
            if (b == -1) break
            headerBytes.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> break
                b == '\r'.code -> 1
                else -> 0
            }
        }
        val headerText = headerBytes.toString(StandardCharsets.UTF_8.name())
        val lines = headerText.split("\r\n").filter { it.isNotEmpty() }
        val requestLine = lines.firstOrNull().orEmpty()
        val headers = LinkedHashMap<String, String>()
        for (line in lines.drop(1)) {
            val sep = line.indexOf(':')
            if (sep > 0) {
                headers[line.substring(0, sep).trim().lowercase()] = line.substring(sep + 1).trim()
            }
        }
        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        val bodyBytes = ByteArray(contentLength)
        var offset = 0
        while (offset < contentLength) {
            val read = input.read(bodyBytes, offset, contentLength - offset)
            if (read <= 0) break
            offset += read
        }
        return RecordedRequest(
            requestLine = requestLine,
            headers = headers,
            body = String(bodyBytes, 0, offset, StandardCharsets.UTF_8)
        )
    }

    private fun writeResponse(
        socket: Socket,
        statusLine: String,
        body: String,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(statusLine).append("\r\n")
        sb.append("Content-Type: application/json; charset=utf-8\r\n")
        sb.append("Content-Length: ").append(bytes.size).append("\r\n")
        extraHeaders.forEach { (k, v) ->
            sb.append(k).append(": ").append(v).append("\r\n")
        }
        sb.append("Connection: close\r\n\r\n")
        val out = socket.getOutputStream()
        out.write(sb.toString().toByteArray(StandardCharsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private fun fakeSecureKeyStorage(initialKeys: Map<AiProviderType, String>): SecureKeyStorage {
        val data = LinkedHashMap<String, String?>()
        val kvStore = object : SecureKeyStorage.KvStore {
            override fun getAll(): Map<String, *> = data.toMap()
            override fun getString(key: String): String? = data[key]
            override fun putStrings(values: Map<String, String?>) {
                values.forEach { (k, v) ->
                    if (v == null) data.remove(k) else data[k] = v
                }
            }
        }
        val cipherBackend = object : SecureKeyStorage.CipherBackend {
            override fun encrypt(plainText: String): Pair<String, String> = plainText to "iv"
            override fun decrypt(cipherB64: String, ivB64: String): String = cipherB64
        }
        return SecureKeyStorage(
            isUnlocked = { true },
            kvStore = kvStore,
            cipherBackend = cipherBackend
        ).also { storage ->
            initialKeys.forEach { (provider, key) -> storage.saveKey(provider, key) }
        }
    }

    @Test
    fun http429WithRetryAfterRecordsCooldownAndSecondRequestFastFailsWithoutNetwork() = runTest {
        LocalHttpServer { socket, _ ->
            writeResponse(
                socket = socket,
                statusLine = "429 Too Many Requests",
                body = """{"error":"rate_limited"}""",
                extraHeaders = mapOf("Retry-After" to "15")
            )
        }.use { server ->
            val consent = CloudProviderPolicy.requireConsent(
                setOf(AiProviderType.OPENAI_COMPATIBLE.name),
                AiProviderType.OPENAI_COMPATIBLE
            )
            val endpoint = "${server.baseUrl}/v1/chat/completions"

            val first = CloudAiClient.rewrite(
                text = "Hallo Welt",
                action = WritingAction.PROOFREAD,
                locale = "de",
                provider = AiProviderType.OPENAI_COMPATIBLE,
                apiKey = "sk-test-429",
                model = "gpt-5.4-mini",
                customEndpoint = endpoint,
                consent = consent
            )
            assertTrue("Expected Failure on 429, got $first", first is CloudAiResult.Failure)
            assertTrue(
                "Expected cooldown to be recorded for OPENAI_COMPATIBLE",
                CloudRateLimitTracker.shared.isCoolingDown(AiProviderType.OPENAI_COMPATIBLE.name)
            )
            assertEquals("Retry loop must not hammer a 429 cooled-down provider", 1, server.requestCount.get())

            val second = CloudAiClient.rewrite(
                text = "Hallo Welt",
                action = WritingAction.PROOFREAD,
                locale = "de",
                provider = AiProviderType.OPENAI_COMPATIBLE,
                apiKey = "sk-test-429",
                model = "gpt-5.4-mini",
                customEndpoint = endpoint,
                consent = consent
            )
            assertTrue("Expected fast-fail Failure during cooldown, got $second", second is CloudAiResult.Failure)
            val msg = (second as CloudAiResult.Failure).message
            assertTrue("Expected remaining seconds in message, got '$msg'", Regex("""\d+s""").containsMatchIn(msg))
            assertEquals("Second request must dispatch 0 HTTP calls during cooldown", 1, server.requestCount.get())
        }
    }

    @Test
    fun http302RedirectIsNotFollowedForOpenAiAndGeminiPaths() = runTest {
        LocalHttpServer { socket, _ ->
            writeResponse(socket, "200 OK", """{"choices":[{"message":{"content":"SHOULD_NOT_REACH"}}]}""")
        }.use { target ->
            LocalHttpServer { socket, _ ->
                writeResponse(
                    socket = socket,
                    statusLine = "302 Found",
                    body = "",
                    extraHeaders = mapOf("Location" to "${target.baseUrl}/evil")
                )
            }.use { redirector ->
                val consent = CloudProviderPolicy.requireConsent(
                    setOf(AiProviderType.OPENAI_COMPATIBLE.name),
                    AiProviderType.OPENAI_COMPATIBLE
                )
                val openAiRes = CloudAiClient.rewrite(
                    text = "Test redirect",
                    action = WritingAction.PROOFREAD,
                    locale = "en",
                    provider = AiProviderType.OPENAI_COMPATIBLE,
                    apiKey = "sk-redirect",
                    model = "gpt-5.4-mini",
                    customEndpoint = "${redirector.baseUrl}/v1/chat/completions",
                    consent = consent
                )
                assertTrue("Expected Failure on 302, got $openAiRes", openAiRes is CloudAiResult.Failure)
                assertTrue(
                    "Expected 302 in error message, got $openAiRes",
                    (openAiRes as CloudAiResult.Failure).message.contains("302")
                )

                val (geminiStatus, geminiRes) = CloudAiClient.callGeminiSingleModel(
                    apiKey = "gem-redirect",
                    cleanModel = "gemini-3.8-flash",
                    parts = CloudPromptParts("sys", "usr"),
                    fastMode = true,
                    geminiEndpointOverride = "${redirector.baseUrl}/v1beta/models/gemini-3.8-flash:generateContent"
                )
                assertEquals(302, geminiStatus)
                assertTrue("Expected Failure on Gemini 302, got $geminiRes", geminiRes is CloudAiResult.Failure)
                assertTrue(
                    "Expected 302 in Gemini error message, got $geminiRes",
                    (geminiRes as CloudAiResult.Failure).message.contains("302")
                )

                val modelsRes = CloudAiClient.fetchGroqModelIds(
                    apiKey = "groq-redirect",
                    baseUrl = redirector.baseUrl
                )
                assertTrue("Expected fetchGroqModelIds to fail on 302", modelsRes.isFailure)
                assertTrue(
                    modelsRes.exceptionOrNull()?.message?.contains("302") == true
                )
                assertEquals("Target server must receive 0 redirected requests", 0, target.requestCount.get())
            }
        }
    }

    @Test
    fun responseLargerThan4MiBIsRejectedBySizeCap() = runTest {
        val overLimitBytes = ByteArray(4 * 1024 * 1024 + 64 * 1024) { 'a'.code.toByte() }
        LocalHttpServer { socket, _ ->
            val out = socket.getOutputStream()
            // Chunked transfer so the streaming readStreamSafely cap is exercised directly.
            val headers = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/json; charset=utf-8\r\n" +
                "Transfer-Encoding: chunked\r\n" +
                "Connection: close\r\n\r\n"
            out.write(headers.toByteArray(StandardCharsets.UTF_8))
            val chunkSize = 65_536
            var offset = 0
            while (offset < overLimitBytes.size) {
                val len = minOf(chunkSize, overLimitBytes.size - offset)
                out.write("${len.toString(16)}\r\n".toByteArray(StandardCharsets.UTF_8))
                out.write(overLimitBytes, offset, len)
                out.write("\r\n".toByteArray(StandardCharsets.UTF_8))
                offset += len
            }
            out.write("0\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
            out.flush()
        }.use { server ->
            val consent = CloudProviderPolicy.requireConsent(
                setOf(AiProviderType.OPENAI_COMPATIBLE.name),
                AiProviderType.OPENAI_COMPATIBLE
            )
            val result = CloudAiClient.rewrite(
                text = "Huge payload test",
                action = WritingAction.PROOFREAD,
                locale = "en",
                provider = AiProviderType.OPENAI_COMPATIBLE,
                apiKey = "sk-cap",
                model = "gpt-5.4-mini",
                customEndpoint = "${server.baseUrl}/v1/chat/completions",
                consent = consent
            )
            assertTrue("Expected oversize response Failure, got $result", result is CloudAiResult.Failure)
            val msg = (result as CloudAiResult.Failure).message
            assertTrue("Expected 4 MB limit message, got '$msg'", msg.contains("4 MB"))
            assertEquals("Oversize response must not be retried", 1, server.requestCount.get())
        }
    }

    @Test
    fun coroutineCancellationPromptlyCancelsInFlightRequest() = runBlocking {
        val requestReceived = CountDownLatch(1)
        val releaseServer = CountDownLatch(1)
        LocalHttpServer { socket, _ ->
            requestReceived.countDown()
            releaseServer.await(10, TimeUnit.SECONDS)
            writeResponse(socket, "200 OK", """{"choices":[{"message":{"content":"Too late"}}]}""")
        }.use { server ->
            val consent = CloudProviderPolicy.requireConsent(
                setOf(AiProviderType.OPENAI_COMPATIBLE.name),
                AiProviderType.OPENAI_COMPATIBLE
            )
            var caughtCancellation = false
            val job = launch(Dispatchers.IO) {
                try {
                    CloudAiClient.rewrite(
                        text = "Slow request",
                        action = WritingAction.PROOFREAD,
                        locale = "en",
                        provider = AiProviderType.OPENAI_COMPATIBLE,
                        apiKey = "sk-cancel",
                        model = "gpt-5.4-mini",
                        customEndpoint = "${server.baseUrl}/v1/chat/completions",
                        consent = consent
                    )
                } catch (ce: CancellationException) {
                    caughtCancellation = true
                    throw ce
                }
            }
            try {
                assertTrue("Server did not receive request in time", requestReceived.await(3, TimeUnit.SECONDS))
                val startMs = System.currentTimeMillis()
                job.cancel()
                withTimeout(2_000L) {
                    job.join()
                }
                val elapsedMs = System.currentTimeMillis() - startMs
                assertTrue("Expected job to be cancelled", job.isCancelled)
                assertTrue("Expected CancellationException to propagate", caughtCancellation)
                assertTrue("Expected prompt cancellation (< 2000 ms), took ${elapsedMs} ms", elapsedMs < 2_000L)
            } finally {
                releaseServer.countDown()
            }
        }
    }

    @Test
    fun openAiAndGeminiPathsPreserveHeadersAndClearCooldownOnSuccess() = runTest {
        LocalHttpServer { socket, req ->
            if (req.requestLine.contains("generateContent")) {
                val body = """
                    {"candidates":[{"content":{"parts":[
                      {"thought":true,"text":"internal reasoning"},
                      {"text":"Bereinigter Gemini-Text"}
                    ]}}]}
                """.trimIndent()
                writeResponse(socket, "200 OK", body)
            } else {
                writeResponse(
                    socket,
                    "200 OK",
                    """{"choices":[{"message":{"content":"Bereinigter OpenAI-Text"}}]}"""
                )
            }
        }.use { server ->
            // OpenAI-compatible path via rewrite + Authorization header check
            val openAiConsent = CloudProviderPolicy.requireConsent(
                setOf(AiProviderType.OPENAI_COMPATIBLE.name),
                AiProviderType.OPENAI_COMPATIBLE
            )
            val openAiRes = CloudAiClient.rewrite(
                text = "hallo welt",
                action = WritingAction.PROOFREAD,
                locale = "de",
                provider = AiProviderType.OPENAI_COMPATIBLE,
                apiKey = "sk-openai-header-check",
                model = "gpt-5.4-mini",
                customEndpoint = "${server.baseUrl}/v1/chat/completions",
                consent = openAiConsent
            )
            assertTrue("Expected OpenAI Success, got $openAiRes", openAiRes is CloudAiResult.Success)
            assertEquals("Bereinigter OpenAI-Text", (openAiRes as CloudAiResult.Success).text)
            val openAiReq = server.lastRequest.get()
            assertEquals("Bearer sk-openai-header-check", openAiReq?.headers?.get("authorization"))
            assertTrue(openAiReq?.headers?.get("content-type")?.contains("application/json") == true)

            // Extra headers preserved on callOpenAiCompatibleWithStatus
            val (extraStatus, extraRes) = CloudAiClient.callOpenAiCompatibleWithStatus(
                apiKey = "sk-extra",
                model = "test-model",
                endpoint = "${server.baseUrl}/v1/chat/completions",
                parts = CloudPromptParts("sys", "usr"),
                fastMode = false,
                label = "Custom",
                extraHeaders = mapOf("HTTP-Referer" to CloudAiClient.OPENROUTER_REFERER),
                rateLimitKey = ""
            )
            assertEquals(200, extraStatus)
            assertTrue(extraRes is CloudAiResult.Success)
            assertEquals(
                CloudAiClient.OPENROUTER_REFERER,
                server.lastRequest.get()?.headers?.get("http-referer")
            )

            // Gemini path via internal test seam + x-goog-api-key header check
            val (geminiStatus, geminiRes) = CloudAiClient.callGeminiSingleModel(
                apiKey = "gem-secret-header",
                cleanModel = "gemini-3.8-flash",
                parts = CloudPromptParts("sys", "usr"),
                fastMode = true,
                geminiEndpointOverride = "${server.baseUrl}/v1beta/models/gemini-3.8-flash:generateContent"
            )
            assertEquals(200, geminiStatus)
            assertTrue("Expected Gemini Success, got $geminiRes", geminiRes is CloudAiResult.Success)
            assertEquals("Bereinigter Gemini-Text", (geminiRes as CloudAiResult.Success).text)
            val geminiReq = server.lastRequest.get()
            assertEquals("gem-secret-header", geminiReq?.headers?.get("x-goog-api-key"))
            assertTrue(geminiReq?.headers?.get("content-type")?.contains("application/json") == true)
        }
    }

    @Test
    fun gemini429RecordsCooldownAndFastFailsWithoutSecondRequest() = runTest {
        LocalHttpServer { socket, _ ->
            writeResponse(
                socket = socket,
                statusLine = "429 Too Many Requests",
                body = """{"error":{"message":"quota"}}""",
                extraHeaders = mapOf("Retry-After" to "20")
            )
        }.use { server ->
            val endpoint = "${server.baseUrl}/v1beta/models/gemini-3.8-flash:generateContent"
            val (firstStatus, firstRes) = CloudAiClient.callGeminiSingleModel(
                apiKey = "gem-429",
                cleanModel = "gemini-3.8-flash",
                parts = CloudPromptParts("sys", "usr"),
                fastMode = true,
                geminiEndpointOverride = endpoint
            )
            assertEquals(429, firstStatus)
            assertTrue(firstRes is CloudAiResult.Failure)
            assertTrue(CloudRateLimitTracker.shared.isCoolingDown(AiProviderType.GEMINI_API.name))
            assertEquals(1, server.requestCount.get())

            val (secondStatus, secondRes) = CloudAiClient.callGeminiSingleModel(
                apiKey = "gem-429",
                cleanModel = "gemini-3.8-flash",
                parts = CloudPromptParts("sys", "usr"),
                fastMode = true,
                geminiEndpointOverride = endpoint
            )
            assertEquals(429, secondStatus)
            assertTrue(secondRes is CloudAiResult.Failure)
            assertEquals("Cooled-down Gemini must not send a second request", 1, server.requestCount.get())
        }
    }

    @Test
    fun writingToolsEngineNeverFallsBackToUnconsentedProviderWhenPrimaryCoolingDown() = runTest {
        LocalHttpServer { socket, _ ->
            writeResponse(socket, "200 OK", """{"choices":[{"message":{"content":"Should not be called"}}]}""")
        }.use { server ->
            CloudRateLimitTracker.shared.recordRateLimited(AiProviderType.OPENAI_COMPATIBLE.name, 30_000L)
            val storage = fakeSecureKeyStorage(
                mapOf(
                    AiProviderType.OPENAI_COMPATIBLE to "sk-primary",
                    AiProviderType.GROQ_API to "sk-unconsented-fallback"
                )
            )
            val prefs = TapwingPrefs(
                activeLocale = "en",
                aiProvider = AiProviderType.OPENAI_COMPATIBLE,
                aiModel = "gpt-5.4-mini",
                aiCustomEndpoint = "${server.baseUrl}/v1/chat/completions",
                aiFallbackProvider = AiProviderType.GROQ_API,
                aiFallbackModel = CloudAiClient.DEFAULT_GROQ_MODEL,
                consentedCloudProviders = setOf(AiProviderType.OPENAI_COMPATIBLE.name)
            )
            assertFalse(CloudProviderPolicy.isConsentValid(null, AiProviderType.GROQ_API))

            val attempted = mutableListOf<AiProviderType>()
            val engine = WritingToolsEngine(secureKeyStorage = storage)
            val output = engine.runAction(
                sourceText = "hello world",
                action = WritingAction.PROOFREAD,
                prefs = prefs,
                onProviderAttempt = { attempted += it }
            )

            assertEquals("Primary cooldown must trigger 0 HTTP requests", 0, server.requestCount.get())
            assertEquals(
                "Fallback must not execute unconsented cloud provider",
                AiProviderType.LOCAL_RULES,
                output.usedProvider
            )
            assertTrue(
                "Expected fallbackNote mentioning rate-limit cooldown, got '${output.fallbackNote}'",
                output.fallbackNote?.contains("rate-limited", ignoreCase = true) == true
            )
            assertEquals(
                listOf(AiProviderType.OPENAI_COMPATIBLE, AiProviderType.GROQ_API, AiProviderType.LOCAL_RULES),
                attempted
            )
        }
    }
}
