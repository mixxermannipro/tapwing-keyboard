// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.data.PersonalProfile
import com.tapwing.keyboard.data.SmartFieldType
import com.tapwing.keyboard.ime.SmartFieldDetector
import org.json.JSONObject

/**
 * Shared LFU/LRU eviction helpers for bounded dictionary and profile maps.
 */
internal fun trimSubMap(map: MutableMap<String, Int>, maxSize: Int) {
    if (map.size <= maxSize) return
    val lowest = map.entries.minByOrNull { it.value }?.key
    if (lowest != null) map.remove(lowest)
}

internal fun <V> trimOuterMap(map: MutableMap<String, V>, maxSize: Int) {
    if (map.size <= maxSize) return
    // Prefer LFU eviction (lowest total frequency) for count maps, breaking ties by insertion/LRU order.
    var victimKey: String? = null
    var lowestScore = Long.MAX_VALUE
    var hasNumericScores = false
    for ((k, v) in map) {
        if (v is Map<*, *>) {
            var sum = 0L
            for (subVal in v.values) {
                if (subVal is Int) {
                    sum += subVal
                    hasNumericScores = true
                } else if (subVal is Map<*, *>) {
                    for (innerVal in subVal.values) {
                        if (innerVal is Int) {
                            sum += innerVal
                            hasNumericScores = true
                        }
                    }
                }
            }
            if (hasNumericScores && sum < lowestScore) {
                lowestScore = sum
                victimKey = k
            }
        }
    }
    val toRemove = if (hasNumericScores && victimKey != null) victimKey else map.keys.firstOrNull()
    if (toRemove != null) map.remove(toRemove)
}

/**
 * Manages dynamically auto-learned Smart-Fill personal values and per-app profile preferences.
 * Callers must hold [AdaptiveDictionaryStore]'s read/write lock.
 */
internal class ProfileLearningStore(
    private val maxValuesPerType: Int = 6,
    private val maxAppProfiles: Int = 40
) {
    private val learnedProfileFields = linkedMapOf<String, LinkedHashMap<String, Int>>()
    private val perAppProfileChoices = linkedMapOf<String, LinkedHashMap<String, String>>()

    fun recordLearnedValue(
        fieldType: SmartFieldType,
        rawValue: String,
        appPackage: String?
    ): Boolean {
        if (fieldType == SmartFieldType.NONE) return false
        val clean = rawValue.trim()
        if (!SmartFieldDetector.isValidAutoLearnValue(fieldType, clean)) return false
        val bucket = learnedProfileFields.getOrPut(fieldType.name) { linkedMapOf() }
        // Deduplicate case-insensitively for emails/names while keeping latest clean casing
        val existingKey = bucket.keys.firstOrNull { it.equals(clean, ignoreCase = true) }
        val prevCount = existingKey?.let { bucket.remove(it) } ?: 0
        bucket[clean] = (prevCount + 1).coerceAtMost(5_000)
        trimSubMap(bucket, maxValuesPerType)

        // If full name learned, also learn first & last name parts dynamically
        if (fieldType == SmartFieldType.FULL_NAME && ' ' in clean) {
            val parts = clean.split(' ').filter { it.isNotBlank() }
            if (parts.size >= 2) {
                val first = parts.first()
                val last = parts.drop(1).joinToString(" ")
                if (SmartFieldDetector.isValidAutoLearnValue(SmartFieldType.FIRST_NAME, first)) {
                    val fb = learnedProfileFields.getOrPut(SmartFieldType.FIRST_NAME.name) { linkedMapOf() }
                    fb[first] = ((fb[first] ?: 0) + 1).coerceAtMost(5_000)
                    trimSubMap(fb, maxValuesPerType)
                }
                if (SmartFieldDetector.isValidAutoLearnValue(SmartFieldType.LAST_NAME, last)) {
                    val lb = learnedProfileFields.getOrPut(SmartFieldType.LAST_NAME.name) { linkedMapOf() }
                    lb[last] = ((lb[last] ?: 0) + 1).coerceAtMost(5_000)
                    trimSubMap(lb, maxValuesPerType)
                }
            }
        }

        val cleanPkg = appPackage?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanPkg != null) {
            val appMap = perAppProfileChoices.getOrPut(cleanPkg) { linkedMapOf() }
            appMap[fieldType.name] = clean
            trimOuterMap(perAppProfileChoices, maxAppProfiles)
        }
        return true
    }

    fun recordSelection(
        fieldType: SmartFieldType,
        value: String,
        appPackage: String?
    ): Boolean {
        if (fieldType == SmartFieldType.NONE) return false
        val clean = value.trim()
        if (clean.isEmpty()) return false
        val cleanPkg = appPackage?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val appMap = perAppProfileChoices.getOrPut(cleanPkg) { linkedMapOf() }
        appMap[fieldType.name] = clean
        trimOuterMap(perAppProfileChoices, maxAppProfiles)
        return true
    }

    fun suggestValues(
        fieldType: SmartFieldType,
        profile: PersonalProfile?,
        locale: String,
        prefix: String,
        appPackage: String?,
        limit: Int
    ): List<String> {
        if (fieldType == SmartFieldType.NONE || limit <= 0) return emptyList()
        val ordered = LinkedHashMap<String, String>() // lower -> display

        fun addCandidate(raw: String?) {
            val clean = raw?.trim().orEmpty()
            if (clean.isEmpty()) return
            ordered.putIfAbsent(clean.lowercase(), clean)
        }

        // 1. Per-app preferred choice gets top priority (e.g. work email in Outlook, personal in Chrome)
        val cleanPkg = appPackage?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanPkg != null) {
            perAppProfileChoices[cleanPkg]?.get(fieldType.name)?.let { addCandidate(it) }
        }

        // 2. Explicit user-configured PersonalProfile entries
        if (profile != null) {
            when (fieldType) {
                SmartFieldType.FIRST_NAME -> {
                    addCandidate(profile.firstName)
                    if (profile.fullName.isNotEmpty() && profile.fullName != profile.firstName) {
                        addCandidate(profile.fullName)
                    }
                }
                SmartFieldType.LAST_NAME -> addCandidate(profile.lastName)
                SmartFieldType.FULL_NAME -> {
                    addCandidate(profile.fullName)
                    addCandidate(profile.firstName)
                }
                SmartFieldType.EMAIL -> profile.emails.forEach { addCandidate(it) }
                SmartFieldType.PHONE -> profile.phones.forEach { addCandidate(it) }
                SmartFieldType.STREET_ADDRESS -> {
                    addCandidate(profile.fullAddress.takeIf { it.isNotBlank() && it != profile.street })
                    addCandidate(profile.street)
                }
                SmartFieldType.POSTAL_CODE -> addCandidate(profile.postalCode)
                SmartFieldType.CITY -> addCandidate(profile.city)
                SmartFieldType.COUNTRY -> addCandidate(profile.country)
                SmartFieldType.BIRTHDATE -> {
                    val formatted = profile.formattedBirthDate(locale)
                    addCandidate(formatted)
                    if (profile.birthDate.isNotBlank() && profile.birthDate != formatted) {
                        addCandidate(profile.birthDate)
                    }
                }
                SmartFieldType.AGE -> {
                    profile.computedAgeYears()?.let { age ->
                        addCandidate(age.toString())
                    }
                }
                SmartFieldType.COMPANY -> addCandidate(profile.company)
                SmartFieldType.WEBSITE -> addCandidate(profile.website)
                SmartFieldType.NONE -> Unit
            }
        }

        // 3. Dynamically auto-learned values sorted by usage count
        learnedProfileFields[fieldType.name]
            ?.entries
            ?.sortedByDescending { it.value }
            ?.forEach { (value, _) -> addCandidate(value) }

        val trimmedPrefix = prefix.trim()
        val filtered = if (trimmedPrefix.isEmpty()) {
            ordered.values.toList()
        } else {
            val digitsPrefix = if (fieldType == SmartFieldType.PHONE) trimmedPrefix.filter(Char::isDigit) else ""
            ordered.values.filter { cand ->
                if (cand.equals(trimmedPrefix, ignoreCase = true)) return@filter false
                if (cand.startsWith(trimmedPrefix, ignoreCase = true)) return@filter true
                if (fieldType == SmartFieldType.PHONE && digitsPrefix.isNotEmpty()) {
                    val candDigits = cand.filter(Char::isDigit)
                    candDigits.startsWith(digitsPrefix) || candDigits.contains(digitsPrefix)
                } else {
                    false
                }
            }
        }
        return filtered.take(limit)
    }

    fun listLearnedValues(): Map<SmartFieldType, List<String>> {
        val out = linkedMapOf<SmartFieldType, List<String>>()
        learnedProfileFields.forEach { (typeName, values) ->
            val type = runCatching { SmartFieldType.valueOf(typeName) }.getOrNull() ?: return@forEach
            val sorted = values.entries.sortedByDescending { it.value }.map { it.key }
            if (sorted.isNotEmpty()) out[type] = sorted
        }
        return out
    }

    fun removeLearnedValue(fieldType: SmartFieldType, value: String): Boolean {
        val bucket = learnedProfileFields[fieldType.name] ?: return false
        bucket.remove(value)
        if (bucket.isEmpty()) learnedProfileFields.remove(fieldType.name)
        perAppProfileChoices.values.forEach { appMap ->
            if (appMap[fieldType.name]?.equals(value, ignoreCase = true) == true) {
                appMap.remove(fieldType.name)
            }
        }
        return true
    }

    fun clear(): Boolean {
        if (learnedProfileFields.isEmpty() && perAppProfileChoices.isEmpty()) return false
        learnedProfileFields.clear()
        perAppProfileChoices.clear()
        return true
    }

    fun readFromJson(root: JSONObject) {
        learnedProfileFields.clear()
        root.optJSONObject("learnedProfileFields")?.let { obj ->
            obj.keys().forEach { typeName ->
                val sub = obj.optJSONObject(typeName) ?: return@forEach
                val map = linkedMapOf<String, Int>()
                sub.keys().forEach { value ->
                    val v = value.trim()
                    if (v.isNotEmpty()) map[v] = sub.optInt(value, 1)
                }
                if (map.isNotEmpty()) learnedProfileFields[typeName] = map
            }
        }

        perAppProfileChoices.clear()
        root.optJSONObject("perAppProfileChoices")?.let { obj ->
            obj.keys().forEach { pkg ->
                val sub = obj.optJSONObject(pkg) ?: return@forEach
                val map = linkedMapOf<String, String>()
                sub.keys().forEach { typeName ->
                    val chosen = sub.optString(typeName, "").trim()
                    if (chosen.isNotEmpty()) map[typeName] = chosen
                }
                if (map.isNotEmpty()) perAppProfileChoices[pkg] = map
            }
        }
    }

    fun writeToJson(root: JSONObject) {
        root.put("learnedProfileFields", JSONObject().apply {
            learnedProfileFields.forEach { (typeName, sub) ->
                put(typeName, JSONObject().apply { sub.forEach { (v, c) -> put(v, c) } })
            }
        })
        root.put("perAppProfileChoices", JSONObject().apply {
            perAppProfileChoices.forEach { (pkg, sub) ->
                put(pkg, JSONObject().apply { sub.forEach { (t, v) -> put(t, v) } })
            }
        })
    }
}
