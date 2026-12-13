// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.sync

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * E2E-encrypted LAN TCP transport for peer pairing and LWW settings sync.
 *
 * Security guarantees:
 * - Strictly refuses connections to non-private/public IP addresses (`isPrivateLanOrLoopback`).
 * - Zero plaintext settings over the wire: every settings payload uses ephemeral session keys
 *   derived from the ECDH P-256 shared secret + mutual nonces, encrypted with AES-256-GCM.
 * - Pairing requires knowledge of both the QR ephemeral public key and one-time token.
 */
class LanSyncTransport(
    private val delegate: Delegate
) {

    interface Delegate {
        fun localIdentity(): LocalSyncIdentity
        fun isSyncEnabled(): Boolean
        fun findPeer(deviceId: String): PairedSyncPeer?
        fun onPeerPaired(peer: PairedSyncPeer)
        fun onExchangeState(
            peerId: String,
            remoteHost: String,
            remoteListenPort: Int,
            remoteState: Map<String, SyncFieldState>
        ): Map<String, SyncFieldState>
        fun onRemoteUnpaired(peerId: String)
    }

    data class ActivePairingOffer(
        val token: String,
        val expiresAtEpochMs: Long
    )

    private val running = AtomicBoolean(false)
    private val activeOffer = AtomicReference<ActivePairingOffer?>(null)
    @Volatile
    private var serverSocket: ServerSocket? = null
    private val acceptExecutor = Executors.newCachedThreadPool()

    val listeningPort: Int
        get() = serverSocket?.localPort?.takeIf { it > 0 } ?: 0

    fun start(bindPort: Int = 0): Int {
        serverSocket?.takeIf { !it.isClosed }?.let { return it.localPort }
        synchronized(this) {
            serverSocket?.takeIf { !it.isClosed }?.let { return it.localPort }
            val srv = ServerSocket()
            srv.reuseAddress = true
            srv.bind(InetSocketAddress(bindPort))
            serverSocket = srv
            running.set(true)
            acceptExecutor.execute { acceptLoop(srv) }
            return srv.localPort
        }
    }

    fun stop() {
        running.set(false)
        activeOffer.set(null)
        synchronized(this) {
            runCatching { serverSocket?.close() }
            serverSocket = null
        }
    }

    fun publishPairingOffer(
        ttlMs: Long = SyncPairingPayload.DEFAULT_TTL_MS,
        nowMs: Long = System.currentTimeMillis()
    ): ActivePairingOffer {
        val offer = ActivePairingOffer(
            token = SyncCrypto.generateToken(16),
            expiresAtEpochMs = nowMs + ttlMs
        )
        activeOffer.set(offer)
        return offer
    }

    fun currentPairingOffer(nowMs: Long = System.currentTimeMillis()): ActivePairingOffer? {
        val offer = activeOffer.get() ?: return null
        return if (nowMs > offer.expiresAtEpochMs) {
            activeOffer.compareAndSet(offer, null)
            null
        } else {
            offer
        }
    }

    fun clearPairingOffer() {
        activeOffer.set(null)
    }

    private fun acceptLoop(srv: ServerSocket) {
        while (running.get() && !srv.isClosed) {
            val client = runCatching { srv.accept() }.getOrNull() ?: break
            acceptExecutor.execute {
                handleIncomingSocket(client)
            }
        }
    }

    private fun handleIncomingSocket(socket: Socket) {
        socket.use { sock ->
            runCatching {
                sock.soTimeout = SOCKET_TIMEOUT_MS
                val remoteAddr = sock.inetAddress ?: return
                if (!isPrivateLanOrLoopback(remoteAddr)) return
                val remoteHost = remoteAddr.hostAddress.orEmpty()

                val input = DataInputStream(BufferedInputStream(sock.getInputStream()))
                val output = DataOutputStream(BufferedOutputStream(sock.getOutputStream()))

                val first = readJsonFrame(input) ?: return
                when (first.optString("type")) {
                    TYPE_PAIR_REQUEST -> handlePairRequest(first, remoteHost, output)
                    TYPE_HELLO -> handleSyncSession(first, remoteHost, input, output)
                    TYPE_UNPAIR -> handleUnpair(first, output)
                    else -> writeJsonFrame(output, errorFrame("UNSUPPORTED_MESSAGE"))
                }
            }
        }
    }

    private fun handlePairRequest(
        req: JSONObject,
        remoteHost: String,
        output: DataOutputStream
    ) {
        val offer = currentPairingOffer()
        if (offer == null) {
            writeJsonFrame(output, errorFrame("NO_ACTIVE_PAIRING"))
            return
        }
        val peerDeviceId = req.optString("deviceId").trim()
        val peerName = req.optString("deviceName").trim().ifEmpty { "Tapwing Device" }
        val peerPub = req.optString("publicKey").trim()
        val peerToken = req.optString("token").trim()
        val peerAckMacB64 = req.optString("ackMac").trim()
        val peerPort = req.optInt("listenPort", 0)

        val local = delegate.localIdentity()
        if (peerDeviceId.isEmpty() || peerDeviceId == local.deviceId || peerPub.isEmpty() || peerToken != offer.token) {
            writeJsonFrame(output, errorFrame("INVALID_PAIRING"))
            return
        }

        val sharedKey = runCatching { SyncCrypto.deriveSharedKey(local.privateKeyB64, peerPub) }.getOrNull()
        if (sharedKey == null) {
            writeJsonFrame(output, errorFrame("KEY_AGREEMENT_FAILED"))
            return
        }

        val expectedMacData = "PAIR_REQ|${offer.token}|${local.deviceId}|$peerDeviceId".toByteArray(StandardCharsets.UTF_8)
        val receivedMac = runCatching { SyncCrypto.decodeBase64Url(peerAckMacB64) }.getOrNull()
        if (receivedMac == null || !SyncCrypto.verifyHmac(sharedKey, expectedMacData, receivedMac)) {
            writeJsonFrame(output, errorFrame("BAD_PAIR_AUTH"))
            return
        }

        // Atomically consume the one-time pairing token
        if (!activeOffer.compareAndSet(offer, null)) {
            writeJsonFrame(output, errorFrame("PAIRING_ALREADY_USED"))
            return
        }

        val now = System.currentTimeMillis()
        delegate.onPeerPaired(
            PairedSyncPeer(
                deviceId = peerDeviceId,
                deviceName = peerName,
                publicKeyB64 = peerPub,
                sharedKey = sharedKey,
                pairedAtMs = now,
                lastSeenMs = now,
                lastSyncMs = 0L,
                lastHost = remoteHost,
                lastPort = if (peerPort in 1..65535) peerPort else 0
            )
        )

        val respMacData = "PAIR_ACK|${offer.token}|${local.deviceId}|$peerDeviceId".toByteArray(StandardCharsets.UTF_8)
        val respMac = SyncCrypto.encodeBase64Url(SyncCrypto.hmacSha256(sharedKey, respMacData))
        writeJsonFrame(
            output,
            JSONObject().apply {
                put("type", TYPE_PAIR_ACCEPT)
                put("deviceId", local.deviceId)
                put("deviceName", local.deviceName)
                put("publicKey", local.publicKeyB64)
                put("listenPort", listeningPort)
                put("ackMac", respMac)
            }
        )
    }

    private fun handleSyncSession(
        hello: JSONObject,
        remoteHost: String,
        input: DataInputStream,
        output: DataOutputStream
    ) {
        if (!delegate.isSyncEnabled()) {
            writeJsonFrame(output, errorFrame("SYNC_DISABLED"))
            return
        }
        val peerId = hello.optString("deviceId").trim()
        val peerPort = hello.optInt("listenPort", 0)
        val clientNonceB64 = hello.optString("clientNonce").trim()
        val peer = delegate.findPeer(peerId)
        if (peer == null || clientNonceB64.isEmpty()) {
            writeJsonFrame(output, errorFrame("UNKNOWN_PEER"))
            return
        }
        val clientNonce = runCatching { SyncCrypto.decodeBase64Url(clientNonceB64) }.getOrNull()
        if (clientNonce == null || clientNonce.size < 12) {
            writeJsonFrame(output, errorFrame("BAD_NONCE"))
            return
        }

        val local = delegate.localIdentity()
        val serverNonce = SyncCrypto.generateNonce(16)
        val serverNonceB64 = SyncCrypto.encodeBase64Url(serverNonce)
        val sessionKey = SyncCrypto.deriveSessionKey(
            sharedKey = peer.sharedKey,
            clientNonce = clientNonce,
            serverNonce = serverNonce,
            clientId = peer.deviceId,
            serverId = local.deviceId
        )

        val serverProofData = "S|$clientNonceB64|$serverNonceB64".toByteArray(StandardCharsets.UTF_8)
        val serverProofB64 = SyncCrypto.encodeBase64Url(SyncCrypto.hmacSha256(sessionKey, serverProofData))

        writeJsonFrame(
            output,
            JSONObject().apply {
                put("type", TYPE_CHALLENGE)
                put("deviceId", local.deviceId)
                put("serverNonce", serverNonceB64)
                put("serverProof", serverProofB64)
            }
        )

        val authSync = readJsonFrame(input) ?: return
        if (authSync.optString("type") != TYPE_AUTH_SYNC) return
        val clientProofB64 = authSync.optString("clientProof").trim()
        val clientProof = runCatching { SyncCrypto.decodeBase64Url(clientProofB64) }.getOrNull() ?: return
        val expectedClientProofData = "C|$clientNonceB64|$serverNonceB64".toByteArray(StandardCharsets.UTF_8)
        if (!SyncCrypto.verifyHmac(sessionKey, expectedClientProofData, clientProof)) {
            writeJsonFrame(output, errorFrame("AUTH_FAILED"))
            return
        }

        val encFrame = EncryptedSyncFrame(
            ivB64 = authSync.optString("iv"),
            ciphertextB64 = authSync.optString("ciphertext")
        )
        val reqAad = "SYNC_REQ:${peer.deviceId}:${local.deviceId}".toByteArray(StandardCharsets.UTF_8)
        val plainBytes = runCatching { SyncCrypto.decryptFrame(sessionKey, encFrame, reqAad) }.getOrNull()
        if (plainBytes == null) {
            writeJsonFrame(output, errorFrame("DECRYPT_FAILED"))
            return
        }

        val payloadJson = runCatching { JSONObject(String(plainBytes, StandardCharsets.UTF_8)) }.getOrNull()
        val remoteState = payloadJson?.optJSONObject("fields")?.let(SyncStateEngine::decodeStateJson) ?: emptyMap()

        val mergedState = delegate.onExchangeState(
            peerId = peer.deviceId,
            remoteHost = remoteHost,
            remoteListenPort = peerPort,
            remoteState = remoteState
        )

        val replyPlain = JSONObject().apply {
            put("fields", SyncStateEngine.encodeStateJson(mergedState))
        }.toString().toByteArray(StandardCharsets.UTF_8)
        val resAad = "SYNC_RES:${local.deviceId}:${peer.deviceId}".toByteArray(StandardCharsets.UTF_8)
        val encReply = SyncCrypto.encryptFrame(sessionKey, replyPlain, resAad)

        writeJsonFrame(
            output,
            JSONObject().apply {
                put("type", TYPE_SYNC_REPLY)
                put("iv", encReply.ivB64)
                put("ciphertext", encReply.ciphertextB64)
            }
        )
    }

    private fun handleUnpair(msg: JSONObject, output: DataOutputStream) {
        val peerId = msg.optString("deviceId").trim()
        val nonce = msg.optString("nonce").trim()
        val macB64 = msg.optString("mac").trim()
        val peer = delegate.findPeer(peerId)
        val local = delegate.localIdentity()
        val macBytes = runCatching { SyncCrypto.decodeBase64Url(macB64) }.getOrNull()
        if (peer == null || nonce.isEmpty() || macBytes == null) {
            writeJsonFrame(output, errorFrame("UNKNOWN_PEER"))
            return
        }
        val expected = "UNPAIR|$peerId|${local.deviceId}|$nonce".toByteArray(StandardCharsets.UTF_8)
        if (!SyncCrypto.verifyHmac(peer.sharedKey, expected, macBytes)) {
            writeJsonFrame(output, errorFrame("AUTH_FAILED"))
            return
        }
        delegate.onRemoteUnpaired(peerId)
        writeJsonFrame(output, JSONObject().apply { put("type", TYPE_UNPAIR_ACK) })
    }

    fun pairWithRemote(
        payload: SyncPairingPayload,
        localIdentity: LocalSyncIdentity,
        localListenPort: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Result<PairedSyncPeer> = runCatching {
        require(!payload.isExpired(nowMs)) { "QR pairing code has expired" }
        require(payload.deviceId != localIdentity.deviceId) { "Cannot pair a device with itself" }
        val targetAddr = resolvePrivateAddress(payload.host)

        val sharedKey = SyncCrypto.deriveSharedKey(localIdentity.privateKeyB64, payload.publicKeyB64)
        val reqMacData = "PAIR_REQ|${payload.oneTimeToken}|${payload.deviceId}|${localIdentity.deviceId}"
            .toByteArray(StandardCharsets.UTF_8)
        val reqMacB64 = SyncCrypto.encodeBase64Url(SyncCrypto.hmacSha256(sharedKey, reqMacData))

        Socket().use { sock ->
            sock.connect(InetSocketAddress(targetAddr, payload.port), CONNECT_TIMEOUT_MS)
            sock.soTimeout = SOCKET_TIMEOUT_MS
            val output = DataOutputStream(BufferedOutputStream(sock.getOutputStream()))
            val input = DataInputStream(BufferedInputStream(sock.getInputStream()))

            writeJsonFrame(
                output,
                JSONObject().apply {
                    put("type", TYPE_PAIR_REQUEST)
                    put("deviceId", localIdentity.deviceId)
                    put("deviceName", localIdentity.deviceName)
                    put("publicKey", localIdentity.publicKeyB64)
                    put("listenPort", localListenPort)
                    put("token", payload.oneTimeToken)
                    put("ackMac", reqMacB64)
                }
            )

            val resp = readJsonFrame(input) ?: error("Empty pairing response")
            if (resp.optString("type") == TYPE_ERROR) {
                error("Pairing rejected: ${resp.optString("code", "UNKNOWN")}")
            }
            require(resp.optString("type") == TYPE_PAIR_ACCEPT) { "Unexpected pairing response" }
            val responderId = resp.optString("deviceId").trim()
            val responderName = resp.optString("deviceName").trim().ifEmpty { payload.deviceName }
            val responderPub = resp.optString("publicKey").trim()
            val responderPort = resp.optInt("listenPort", payload.port)
            val respMacB64 = resp.optString("ackMac").trim()

            require(responderId == payload.deviceId && responderPub == payload.publicKeyB64) {
                "Peer identity mismatch during pairing"
            }
            val expectedRespData = "PAIR_ACK|${payload.oneTimeToken}|$responderId|${localIdentity.deviceId}"
                .toByteArray(StandardCharsets.UTF_8)
            val receivedRespMac = SyncCrypto.decodeBase64Url(respMacB64)
            require(SyncCrypto.verifyHmac(sharedKey, expectedRespData, receivedRespMac)) {
                "Pairing confirmation authentication failed"
            }

            PairedSyncPeer(
                deviceId = responderId,
                deviceName = responderName,
                publicKeyB64 = responderPub,
                sharedKey = sharedKey,
                pairedAtMs = nowMs,
                lastSeenMs = nowMs,
                lastSyncMs = 0L,
                lastHost = targetAddr.hostAddress ?: payload.host,
                lastPort = if (responderPort in 1..65535) responderPort else payload.port
            )
        }
    }

    fun syncWithPeer(
        peer: PairedSyncPeer,
        host: String,
        port: Int,
        localIdentity: LocalSyncIdentity,
        localListenPort: Int,
        localState: Map<String, SyncFieldState>
    ): Result<Map<String, SyncFieldState>> = runCatching {
        require(port in 1..65535) { "Invalid port: $port" }
        val targetAddr = resolvePrivateAddress(host)
        val clientNonce = SyncCrypto.generateNonce(16)
        val clientNonceB64 = SyncCrypto.encodeBase64Url(clientNonce)

        Socket().use { sock ->
            sock.connect(InetSocketAddress(targetAddr, port), CONNECT_TIMEOUT_MS)
            sock.soTimeout = SOCKET_TIMEOUT_MS
            val output = DataOutputStream(BufferedOutputStream(sock.getOutputStream()))
            val input = DataInputStream(BufferedInputStream(sock.getInputStream()))

            writeJsonFrame(
                output,
                JSONObject().apply {
                    put("type", TYPE_HELLO)
                    put("deviceId", localIdentity.deviceId)
                    put("listenPort", localListenPort)
                    put("clientNonce", clientNonceB64)
                }
            )

            val challenge = readJsonFrame(input) ?: error("No challenge received")
            if (challenge.optString("type") == TYPE_ERROR) {
                error("Sync rejected: ${challenge.optString("code", "UNKNOWN")}")
            }
            require(challenge.optString("type") == TYPE_CHALLENGE) { "Unexpected challenge frame" }
            val serverId = challenge.optString("deviceId").trim()
            val serverNonceB64 = challenge.optString("serverNonce").trim()
            val serverProofB64 = challenge.optString("serverProof").trim()
            require(serverId == peer.deviceId) { "Remote deviceId mismatch" }

            val serverNonce = SyncCrypto.decodeBase64Url(serverNonceB64)
            val sessionKey = SyncCrypto.deriveSessionKey(
                sharedKey = peer.sharedKey,
                clientNonce = clientNonce,
                serverNonce = serverNonce,
                clientId = localIdentity.deviceId,
                serverId = peer.deviceId
            )

            val expectedServerProof = "S|$clientNonceB64|$serverNonceB64".toByteArray(StandardCharsets.UTF_8)
            val receivedServerProof = SyncCrypto.decodeBase64Url(serverProofB64)
            require(SyncCrypto.verifyHmac(sessionKey, expectedServerProof, receivedServerProof)) {
                "Server authentication failed"
            }

            val clientProofData = "C|$clientNonceB64|$serverNonceB64".toByteArray(StandardCharsets.UTF_8)
            val clientProofB64 = SyncCrypto.encodeBase64Url(SyncCrypto.hmacSha256(sessionKey, clientProofData))

            val statePlain = JSONObject().apply {
                put("fields", SyncStateEngine.encodeStateJson(localState))
            }.toString().toByteArray(StandardCharsets.UTF_8)
            val reqAad = "SYNC_REQ:${localIdentity.deviceId}:${peer.deviceId}".toByteArray(StandardCharsets.UTF_8)
            val encReq = SyncCrypto.encryptFrame(sessionKey, statePlain, reqAad)

            writeJsonFrame(
                output,
                JSONObject().apply {
                    put("type", TYPE_AUTH_SYNC)
                    put("clientProof", clientProofB64)
                    put("iv", encReq.ivB64)
                    put("ciphertext", encReq.ciphertextB64)
                }
            )

            val reply = readJsonFrame(input) ?: error("Missing sync reply")
            if (reply.optString("type") == TYPE_ERROR) {
                error("Sync failed: ${reply.optString("code", "UNKNOWN")}")
            }
            require(reply.optString("type") == TYPE_SYNC_REPLY) { "Unexpected sync reply" }

            val resAad = "SYNC_RES:${peer.deviceId}:${localIdentity.deviceId}".toByteArray(StandardCharsets.UTF_8)
            val decrypted = SyncCrypto.decryptFrame(
                sessionKey,
                EncryptedSyncFrame(reply.optString("iv"), reply.optString("ciphertext")),
                resAad
            )
            val replyJson = JSONObject(String(decrypted, StandardCharsets.UTF_8))
            SyncStateEngine.decodeStateJson(replyJson.optJSONObject("fields") ?: JSONObject())
        }
    }

    fun notifyUnpair(
        peer: PairedSyncPeer,
        host: String,
        port: Int,
        localIdentity: LocalSyncIdentity
    ): Boolean = runCatching {
        if (host.isBlank() || port !in 1..65535) return@runCatching false
        val targetAddr = resolvePrivateAddress(host)
        val nonce = SyncCrypto.generateToken(12)
        val macData = "UNPAIR|${localIdentity.deviceId}|${peer.deviceId}|$nonce".toByteArray(StandardCharsets.UTF_8)
        val macB64 = SyncCrypto.encodeBase64Url(SyncCrypto.hmacSha256(peer.sharedKey, macData))
        Socket().use { sock ->
            sock.connect(InetSocketAddress(targetAddr, port), 1500)
            sock.soTimeout = 1500
            val output = DataOutputStream(BufferedOutputStream(sock.getOutputStream()))
            val input = DataInputStream(BufferedInputStream(sock.getInputStream()))
            writeJsonFrame(
                output,
                JSONObject().apply {
                    put("type", TYPE_UNPAIR)
                    put("deviceId", localIdentity.deviceId)
                    put("nonce", nonce)
                    put("mac", macB64)
                }
            )
            readJsonFrame(input)?.optString("type") == TYPE_UNPAIR_ACK
        }
    }.getOrDefault(false)

    private fun writeJsonFrame(output: DataOutputStream, obj: JSONObject) {
        val bytes = obj.toString().toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= MAX_FRAME_BYTES) { "Frame exceeds max size" }
        output.writeInt(bytes.size)
        output.write(bytes)
        output.flush()
    }

    private fun readJsonFrame(input: DataInputStream): JSONObject? {
        val len = input.readInt()
        if (len <= 0 || len > MAX_FRAME_BYTES) return null
        val buf = ByteArray(len)
        input.readFully(buf)
        return JSONObject(String(buf, StandardCharsets.UTF_8))
    }

    private fun errorFrame(code: String): JSONObject = JSONObject().apply {
        put("type", TYPE_ERROR)
        put("code", code)
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 4_000
        private const val SOCKET_TIMEOUT_MS = 6_000
        private const val MAX_FRAME_BYTES = 1_500_000

        private const val TYPE_PAIR_REQUEST = "PAIR_REQUEST"
        private const val TYPE_PAIR_ACCEPT = "PAIR_ACCEPT"
        private const val TYPE_HELLO = "HELLO"
        private const val TYPE_CHALLENGE = "CHALLENGE"
        private const val TYPE_AUTH_SYNC = "AUTH_SYNC"
        private const val TYPE_SYNC_REPLY = "SYNC_REPLY"
        private const val TYPE_UNPAIR = "UNPAIR"
        private const val TYPE_UNPAIR_ACK = "UNPAIR_ACK"
        private const val TYPE_ERROR = "ERROR"

        fun isPrivateLanOrLoopback(address: InetAddress): Boolean {
            if (address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress) {
                return true
            }
            if (address is Inet6Address) {
                val raw = address.address
                if (raw.size == 16 && (raw[0].toInt() and 0xFE) == 0xFC) {
                    return true
                }
            }
            return false
        }

        fun resolvePrivateAddress(host: String): InetAddress {
            val clean = host.trim()
            require(clean.isNotEmpty()) { "Host must not be empty" }
            val resolved = InetAddress.getByName(clean)
            if (!isPrivateLanOrLoopback(resolved)) {
                throw SecurityException("Refused non-local address: $clean")
            }
            return resolved
        }
    }
}
