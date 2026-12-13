// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.sync

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class SyncPairingPayload(
    val version: Int = 1,
    val deviceId: String,
    val deviceName: String,
    val publicKeyB64: String,
    val host: String,
    val port: Int,
    val oneTimeToken: String,
    val expiresAtEpochMs: Long
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs > expiresAtEpochMs

    fun toUriString(): String {
        fun enc(v: String): String = URLEncoder.encode(v, StandardCharsets.UTF_8.name())
        return "tapwing-sync://v1" +
            "?v=$version" +
            "&d=${enc(deviceId)}" +
            "&n=${enc(deviceName)}" +
            "&pk=${enc(publicKeyB64)}" +
            "&h=${enc(host)}" +
            "&p=$port" +
            "&t=${enc(oneTimeToken)}" +
            "&exp=$expiresAtEpochMs"
    }

    companion object {
        const val DEFAULT_TTL_MS = 5L * 60L * 1000L

        fun parse(rawUri: String): SyncPairingPayload? = runCatching {
            val trimmed = rawUri.trim()
            if (!trimmed.startsWith("tapwing-sync://")) return null
            val uri = URI(trimmed)
            val query = uri.rawQuery ?: return null
            val params = mutableMapOf<String, String>()
            query.split('&').forEach { pair ->
                val idx = pair.indexOf('=')
                if (idx > 0) {
                    val k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8.name())
                    val v = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8.name())
                    params[k] = v
                }
            }
            val version = params["v"]?.toIntOrNull() ?: 1
            if (version != 1) return null
            val deviceId = params["d"]?.takeIf { it.isNotBlank() } ?: return null
            val deviceName = params["n"]?.takeIf { it.isNotBlank() } ?: "Tapwing"
            val publicKeyB64 = params["pk"]?.takeIf { it.isNotBlank() } ?: return null
            val host = params["h"]?.takeIf { it.isNotBlank() } ?: return null
            val port = params["p"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val token = params["t"]?.takeIf { it.length >= 8 } ?: return null
            val exp = params["exp"]?.toLongOrNull() ?: return null
            SyncPairingPayload(
                version = version,
                deviceId = deviceId,
                deviceName = deviceName,
                publicKeyB64 = publicKeyB64,
                host = host,
                port = port,
                oneTimeToken = token,
                expiresAtEpochMs = exp
            )
        }.getOrNull()
    }
}
