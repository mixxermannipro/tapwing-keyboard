// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

/**
 * Pure, strictly local per-app keyboard language memory (`packageName -> locale`).
 * Bounded to [MAX_ENTRIES] entries, never synced to cloud, and strictly disabled
 * whenever [enabled] is false or incognito/private mode is active.
 */
internal object AppLocaleMemory {
    const val MAX_ENTRIES = 64

    fun encode(map: Map<String, String>): String = map.entries
        .asSequence()
        .filter { (pkg, loc) -> pkg.isNotBlank() && loc.isNotBlank() }
        .take(MAX_ENTRIES)
        .joinToString("\n") { (pkg, loc) -> "${pkg.trim()}=${loc.trim()}" }

    fun decode(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>(16)
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            val eqIdx = trimmed.indexOf('=')
            if (eqIdx <= 0 || eqIdx >= trimmed.lastIndex) return@forEach
            val pkg = trimmed.substring(0, eqIdx).trim()
            val loc = trimmed.substring(eqIdx + 1).trim()
            if (pkg.isNotEmpty() && loc.isNotEmpty()) {
                result[pkg] = loc
            }
        }
        while (result.size > MAX_ENTRIES) {
            val oldest = result.keys.firstOrNull() ?: break
            result.remove(oldest)
        }
        return result
    }

    fun recordLocaleForApp(
        existing: Map<String, String>,
        packageName: String,
        locale: String,
        enabled: Boolean,
        incognitoMode: Boolean,
        privateEditor: Boolean = false
    ): Map<String, String> {
        if (!enabled || incognitoMode || privateEditor) return existing
        val pkg = packageName.trim()
        val loc = locale.trim()
        if (pkg.isEmpty() || loc.isEmpty()) return existing
        val updated = LinkedHashMap<String, String>(existing.size + 1)
        for ((k, v) in existing) {
            if (k != pkg) updated[k] = v
        }
        updated[pkg] = loc
        while (updated.size > MAX_ENTRIES) {
            val oldest = updated.keys.firstOrNull() ?: break
            updated.remove(oldest)
        }
        return updated
    }

    fun resolveLocaleForApp(
        existing: Map<String, String>,
        packageName: String,
        enabledLocales: List<String>,
        enabled: Boolean,
        incognitoMode: Boolean
    ): String? {
        if (!enabled || incognitoMode) return null
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return null
        val remembered = existing[pkg] ?: return null
        return remembered.takeIf { it in enabledLocales }
    }
}
