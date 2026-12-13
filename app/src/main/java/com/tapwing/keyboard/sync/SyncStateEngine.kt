// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.sync

import com.tapwing.keyboard.data.SettingsBackupCodec
import com.tapwing.keyboard.data.TapwingPrefs
import org.json.JSONArray
import org.json.JSONObject

data class SyncFieldState(
    val value: Any,
    val updatedAtMs: Long,
    val updatedByDeviceId: String
)

data class SyncMergeResult(
    val mergedState: Map<String, SyncFieldState>,
    val mergedPrefs: TapwingPrefs,
    val appliedRemoteFields: Int
)

/**
 * Deterministic per-setting Last-Write-Wins (LWW) conflict resolver for LAN sync.
 *
 * Each exportable setting key carries `(value, updatedAtMs, updatedByDeviceId)`:
 * - Higher `updatedAtMs` always wins on a per-field basis (non-overlapping edits on two devices both survive).
 * - Identical timestamps break deterministically by lexicographically larger `updatedByDeviceId`.
 * - Sensitive fields in [SettingsBackupCodec.excludedFieldNames] are never stored or accepted from peers.
 */
object SyncStateEngine {

    fun initializeFromPrefs(
        prefs: TapwingPrefs,
        localDeviceId: String,
        nowMs: Long = System.currentTimeMillis()
    ): Map<String, SyncFieldState> {
        val canonical = SettingsBackupCodec.exportCanonicalFieldMap(prefs)
        return canonical.entries
            .filterNot { (key, _) -> key in SettingsBackupCodec.excludedFieldNames }
            .associate { (key, value) ->
                key to SyncFieldState(value = value, updatedAtMs = nowMs, updatedByDeviceId = localDeviceId)
            }
    }

    fun recordLocalChanges(
        currentState: Map<String, SyncFieldState>,
        nextPrefs: TapwingPrefs,
        localDeviceId: String,
        nowMs: Long = System.currentTimeMillis()
    ): Map<String, SyncFieldState> {
        val nextFields = SettingsBackupCodec.exportCanonicalFieldMap(nextPrefs)
        if (currentState.isEmpty()) {
            return initializeFromPrefs(nextPrefs, localDeviceId, nowMs)
        }
        val updated = currentState.toMutableMap()
        nextFields.forEach { (key, nextValue) ->
            if (key in SettingsBackupCodec.excludedFieldNames) return@forEach
            val existing = updated[key]
            if (existing == null || !canonicalValueEquals(existing.value, nextValue)) {
                val monotonicTs = if (existing != null && nowMs <= existing.updatedAtMs) {
                    existing.updatedAtMs + 1L
                } else {
                    nowMs
                }
                updated[key] = SyncFieldState(
                    value = nextValue,
                    updatedAtMs = monotonicTs,
                    updatedByDeviceId = localDeviceId
                )
            }
        }
        return updated
    }

    fun mergeRemote(
        localState: Map<String, SyncFieldState>,
        remoteState: Map<String, SyncFieldState>,
        basePrefs: TapwingPrefs
    ): SyncMergeResult {
        val merged = linkedMapOf<String, SyncFieldState>()
        var remoteWins = 0

        val allKeys = (localState.keys + remoteState.keys)
            .filterNot { it in SettingsBackupCodec.excludedFieldNames }
            .sorted()

        for (key in allKeys) {
            val l = localState[key]
            val r = remoteState[key]
            when {
                l != null && r == null -> merged[key] = l
                l == null && r != null -> {
                    merged[key] = r
                    remoteWins++
                }
                l != null && r != null -> {
                    val useRemote = when {
                        r.updatedAtMs > l.updatedAtMs -> true
                        r.updatedAtMs < l.updatedAtMs -> false
                        else -> r.updatedByDeviceId > l.updatedByDeviceId
                    }
                    if (useRemote) {
                        merged[key] = r
                        if (!canonicalValueEquals(l.value, r.value)) {
                            remoteWins++
                        }
                    } else {
                        merged[key] = l
                    }
                }
            }
        }

        val valueMap = merged.mapValues { (_, state) -> state.value }
        val mergedPrefs = SettingsBackupCodec.applySettingsMap(valueMap, basePrefs)
        return SyncMergeResult(
            mergedState = merged,
            mergedPrefs = mergedPrefs,
            appliedRemoteFields = remoteWins
        )
    }

    fun encodeStateJson(state: Map<String, SyncFieldState>): JSONObject {
        val fieldsObj = JSONObject()
        state.entries
            .filterNot { (key, _) -> key in SettingsBackupCodec.excludedFieldNames }
            .forEach { (key, entry) ->
                fieldsObj.put(
                    key,
                    JSONObject().apply {
                        put("v", entry.value)
                        put("ts", entry.updatedAtMs)
                        put("by", entry.updatedByDeviceId)
                    }
                )
            }
        return fieldsObj
    }

    fun decodeStateJson(fieldsObj: JSONObject): Map<String, SyncFieldState> {
        val out = linkedMapOf<String, SyncFieldState>()
        val keys = fieldsObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key in SettingsBackupCodec.excludedFieldNames) continue
            val entry = fieldsObj.optJSONObject(key) ?: continue
            if (!entry.has("v")) continue
            val value = entry.get("v")
            val ts = entry.optLong("ts", 0L)
            val by = entry.optString("by", "").trim()
            if (ts >= 0L && by.isNotEmpty()) {
                out[key] = SyncFieldState(value = value, updatedAtMs = ts, updatedByDeviceId = by)
            }
        }
        return out
    }

    internal fun canonicalValueEquals(a: Any?, b: Any?): Boolean = when {
        a === b -> true
        a == null || b == null -> false
        a is JSONArray && b is JSONArray -> a.toString() == b.toString()
        a is Number && b is Number -> a.toLong() == b.toLong()
        else -> a == b
    }
}
