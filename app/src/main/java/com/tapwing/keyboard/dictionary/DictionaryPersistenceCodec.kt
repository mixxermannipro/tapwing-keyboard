// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.util.UUID

/**
 * References the mutable state maps owned by [AdaptiveDictionaryStore] so serialization and
 * deserialization can run under the store's lock without duplicating state copies.
 */
internal class DictionaryPersistenceState(
    val customWords: LinkedHashMap<String, Int>,
    val customWordsLower: LinkedHashMap<String, String>,
    val shortcuts: LinkedHashMap<String, String>,
    val entryLocales: LinkedHashMap<String, String>,
    val learnedUnigrams: LinkedHashMap<String, Int>,
    val learnedUnigramsLower: LinkedHashMap<String, String>,
    val midSentenceCaseCounts: LinkedHashMap<String, LinkedHashMap<String, Int>>,
    val wordRecency: LinkedHashMap<String, Long>,
    val learnedBigrams: LinkedHashMap<String, LinkedHashMap<String, Int>>,
    val learnedTrigrams: LinkedHashMap<String, LinkedHashMap<String, Int>>,
    val sentenceStartWords: LinkedHashMap<String, Int>,
    val perAppSentenceStarts: LinkedHashMap<String, LinkedHashMap<String, Int>>,
    val learnedWordLocales: LinkedHashMap<String, LinkedHashMap<String, Int>>,
    val learnedEmojis: LinkedHashMap<String, LinkedHashMap<String, Int>>,
    val perAppUnigrams: LinkedHashMap<String, LinkedHashMap<String, Int>>,
    val perAppBigrams: LinkedHashMap<String, LinkedHashMap<String, LinkedHashMap<String, Int>>>,
    val perAppTones: LinkedHashMap<String, String>,
    val emojiSkinTones: LinkedHashMap<String, String>,
    val learnedCorrections: LinkedHashMap<String, String>,
    val learnedCorrectionVotes: LinkedHashMap<String, LinkedHashMap<String, Int>>,
    val voiceCorrections: LinkedHashMap<String, String>,
    val recentEmojis: MutableList<String>,
    val snippets: MutableList<TextSnippet>,
    val rejectedCorrections: LinkedHashSet<String>,
    val rejectedCorrectionPairs: LinkedHashSet<String>,
    val blockedWords: LinkedHashSet<String>,
    val profileLearningStore: ProfileLearningStore
)

/**
 * JSON persistence and JSON / Gboard TSV / ZIP export codec for [AdaptiveDictionaryStore].
 */
internal object DictionaryPersistenceCodec {

    fun exportJson(state: DictionaryPersistenceState): String =
        CustomDictionaryParser.exportToJson(
            words = state.customWords,
            shortcuts = state.shortcuts,
            learnedUnigrams = state.learnedUnigrams,
            entryLocales = state.entryLocales
        )

    fun exportGboardTsv(state: DictionaryPersistenceState, defaultLocaleTag: String = "de-DE"): String =
        CustomDictionaryParser.exportToGboardTsv(
            words = state.customWords,
            shortcuts = state.shortcuts,
            learnedUnigrams = state.learnedUnigrams,
            defaultLocaleTag = defaultLocaleTag,
            entryLocales = state.entryLocales
        )

    fun exportGboardZip(
        state: DictionaryPersistenceState,
        outputStream: OutputStream,
        defaultLocaleTag: String = "de-DE"
    ): Int = CustomDictionaryParser.exportToGboardZip(
        outputStream = outputStream,
        words = state.customWords,
        shortcuts = state.shortcuts,
        learnedUnigrams = state.learnedUnigrams,
        defaultLocaleTag = defaultLocaleTag,
        entryLocales = state.entryLocales
    )

    fun loadFromJson(
        root: JSONObject,
        state: DictionaryPersistenceState,
        mergeWithExisting: Boolean,
        seedDefaultShortcuts: () -> Unit,
        seedDefaultSnippets: () -> Unit
    ): Long {
        if (!mergeWithExisting) {
            state.customWords.clear()
            state.customWordsLower.clear()
        }
        root.optJSONObject("customWords")?.let { obj ->
            obj.keys().forEach { k ->
                val v = obj.optInt(k, 10)
                if (!mergeWithExisting || !state.customWords.containsKey(k)) {
                    state.customWords[k] = v
                    state.customWordsLower[k.lowercase()] = k
                }
            }
        }

        root.optJSONObject("shortcuts")?.let { obj ->
            if (!mergeWithExisting) state.shortcuts.clear()
            obj.keys().forEach { k ->
                val v = obj.optString(k, "")
                if (v.isNotEmpty() && (!mergeWithExisting || !state.shortcuts.containsKey(k))) {
                    state.shortcuts[k] = v
                }
            }
            if (state.shortcuts.isEmpty()) seedDefaultShortcuts()
        }

        if (!mergeWithExisting) {
            state.learnedUnigrams.clear()
            state.learnedUnigramsLower.clear()
        }
        root.optJSONObject("learnedUnigrams")?.let { obj ->
            obj.keys().forEach { k ->
                val diskCount = obj.optInt(k, 1)
                val existing = state.learnedUnigrams[k]
                state.learnedUnigrams[k] = if (mergeWithExisting && existing != null) {
                    (existing + diskCount).coerceAtMost(50_000)
                } else {
                    diskCount
                }
                state.learnedUnigramsLower[k.lowercase()] = k
            }
        }

        if (!mergeWithExisting) state.midSentenceCaseCounts.clear()
        root.optJSONObject("midSentenceCases")?.let { obj ->
            obj.keys().forEach { lower ->
                val sub = obj.optJSONObject(lower) ?: return@forEach
                val map = if (mergeWithExisting) state.midSentenceCaseCounts.getOrPut(lower) { linkedMapOf() } else linkedMapOf()
                sub.keys().forEach { form ->
                    val diskCount = sub.optInt(form, 1)
                    map[form] = if (mergeWithExisting) ((map[form] ?: 0) + diskCount).coerceAtMost(50_000) else diskCount
                }
                if (map.isNotEmpty()) state.midSentenceCaseCounts[lower] = map
            }
        }

        if (!mergeWithExisting) state.wordRecency.clear()
        var recencyClock = root.optLong("recencyClock", 0L)
        root.optJSONObject("wordRecency")?.let { obj ->
            obj.keys().forEach { k ->
                val v = obj.optLong(k, 0L)
                if (v > 0L) {
                    if (!mergeWithExisting || (state.wordRecency[k] ?: 0L) < v) {
                        state.wordRecency[k] = v
                    }
                    if (v > recencyClock) recencyClock = v
                }
            }
        }

        readNestedIntMap(root, "learnedBigrams", state.learnedBigrams, mergeWithExisting)
        readNestedIntMap(root, "learnedTrigrams", state.learnedTrigrams, mergeWithExisting)
        readNestedIntMap(root, "learnedEmojis", state.learnedEmojis, mergeWithExisting)
        readNestedIntMap(root, "perAppUnigrams", state.perAppUnigrams, mergeWithExisting)

        if (!mergeWithExisting) state.perAppBigrams.clear()
        root.optJSONObject("perAppBigrams")?.let { obj ->
            obj.keys().forEach { pkg ->
                val headsObj = obj.optJSONObject(pkg) ?: return@forEach
                val headMap = if (mergeWithExisting) state.perAppBigrams.getOrPut(pkg) { linkedMapOf() } else linkedMapOf()
                headsObj.keys().forEach { prev ->
                    val follObj = headsObj.optJSONObject(prev) ?: return@forEach
                    val follMap = if (mergeWithExisting) headMap.getOrPut(prev) { linkedMapOf() } else linkedMapOf()
                    follObj.keys().forEach { next ->
                        val diskCount = follObj.optInt(next, 1)
                        follMap[next] = if (mergeWithExisting) ((follMap[next] ?: 0) + diskCount).coerceAtMost(50_000) else diskCount
                    }
                    if (follMap.isNotEmpty()) headMap[prev] = follMap
                }
                if (headMap.isNotEmpty()) state.perAppBigrams[pkg] = headMap
            }
        }

        if (!mergeWithExisting) state.sentenceStartWords.clear()
        root.optJSONObject("sentenceStartWords")?.let { obj ->
            obj.keys().forEach { w ->
                val count = obj.optInt(w, 1)
                if (count > 0) {
                    state.sentenceStartWords[w] = if (mergeWithExisting) {
                        ((state.sentenceStartWords[w] ?: 0) + count).coerceAtMost(50_000)
                    } else count
                }
            }
        }

        readPositiveNestedIntMap(root, "perAppSentenceStarts", state.perAppSentenceStarts, mergeWithExisting)
        readPositiveNestedIntMap(root, "learnedWordLocales", state.learnedWordLocales, mergeWithExisting)

        if (!mergeWithExisting) state.learnedCorrections.clear()
        root.optJSONObject("learnedCorrections")?.let { obj ->
            obj.keys().forEach { k ->
                val v = obj.optString(k, "").trim()
                if (v.isNotEmpty() && (!mergeWithExisting || !state.learnedCorrections.containsKey(k))) {
                    state.learnedCorrections[k] = v
                }
            }
        }

        readPositiveNestedIntMap(root, "learnedCorrectionVotes", state.learnedCorrectionVotes, mergeWithExisting)

        if (!mergeWithExisting) state.voiceCorrections.clear()
        root.optJSONObject("voiceCorrections")?.let { obj ->
            obj.keys().forEach { k ->
                val v = obj.optString(k, "").trim()
                if (v.isNotEmpty() && (!mergeWithExisting || !state.voiceCorrections.containsKey(k))) {
                    state.voiceCorrections[k] = v
                }
            }
        }

        if (!mergeWithExisting) state.recentEmojis.clear()
        root.optJSONArray("recentEmojis")?.let { arr ->
            for (i in 0 until arr.length()) {
                val e = arr.optString(i, "").trim()
                if (e.isNotEmpty() && (!mergeWithExisting || e !in state.recentEmojis)) state.recentEmojis += e
            }
        }

        if (!mergeWithExisting) state.perAppTones.clear()
        root.optJSONObject("perAppTones")?.let { obj ->
            obj.keys().forEach { pkg ->
                val tone = obj.optString(pkg, "").trim()
                if (tone.isNotEmpty() && (!mergeWithExisting || !state.perAppTones.containsKey(pkg))) {
                    state.perAppTones[pkg] = tone
                }
            }
        }

        if (!mergeWithExisting) state.emojiSkinTones.clear()
        root.optJSONObject("emojiSkinTones")?.let { obj ->
            obj.keys().forEach { base ->
                val toned = obj.optString(base, "").trim()
                if (base.isNotEmpty() && toned.isNotEmpty() && (!mergeWithExisting || !state.emojiSkinTones.containsKey(base))) {
                    state.emojiSkinTones[base] = toned
                }
            }
        }

        root.optJSONArray("snippets")?.let { arr ->
            state.snippets.clear()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val trig = o.optString("trigger", "").trim()
                val body = o.optString("body", "")
                if (trig.isNotEmpty() && body.isNotEmpty()) {
                    state.snippets += TextSnippet(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        trigger = trig,
                        title = o.optString("title", trig),
                        body = body
                    )
                }
            }
            if (state.snippets.isEmpty()) seedDefaultSnippets()
        }

        state.entryLocales.clear()
        root.optJSONObject("entryLocales")?.let { obj ->
            obj.keys().forEach { k ->
                val loc = obj.optString(k, "").trim()
                if (loc.isNotEmpty()) state.entryLocales[k.lowercase()] = loc
            }
        }

        if (!mergeWithExisting) {
            state.rejectedCorrections.clear()
            state.rejectedCorrectionPairs.clear()
        }
        root.optJSONArray("rejected")?.let { arr ->
            for (i in 0 until arr.length()) {
                val v = arr.optString(i, "")
                if (v.isNotEmpty()) state.rejectedCorrections += v
            }
        }
        root.optJSONArray("rejectedPairs")?.let { arr ->
            for (i in 0 until arr.length()) {
                val v = arr.optString(i, "")
                if (v.isNotEmpty()) state.rejectedCorrectionPairs += v
            }
        }

        if (!mergeWithExisting) state.blockedWords.clear()
        root.optJSONArray("blockedWords")?.let { arr ->
            for (i in 0 until arr.length()) {
                val v = arr.optString(i, "").trim().lowercase()
                if (v.isNotEmpty()) state.blockedWords += v
            }
        }

        state.profileLearningStore.readFromJson(root)
        return recencyClock
    }

    fun serializeState(state: DictionaryPersistenceState, recencyClock: Long): String {
        val root = JSONObject()

        root.put("customWords", JSONObject().apply {
            state.customWords.forEach { (k, v) -> put(k, v) }
        })
        root.put("shortcuts", JSONObject().apply {
            state.shortcuts.forEach { (k, v) -> put(k, v) }
        })
        root.put("entryLocales", JSONObject().apply {
            state.entryLocales.forEach { (k, v) -> put(k, v) }
        })
        root.put("learnedUnigrams", JSONObject().apply {
            state.learnedUnigrams.forEach { (k, v) -> put(k, v) }
        })
        writeNestedIntMap(root, "midSentenceCases", state.midSentenceCaseCounts)
        root.put("recencyClock", recencyClock)
        root.put("wordRecency", JSONObject().apply {
            state.wordRecency.forEach { (k, v) -> put(k, v) }
        })
        writeNestedIntMap(root, "learnedBigrams", state.learnedBigrams)
        writeNestedIntMap(root, "learnedTrigrams", state.learnedTrigrams)
        writeNestedIntMap(root, "learnedEmojis", state.learnedEmojis)
        writeNestedIntMap(root, "perAppUnigrams", state.perAppUnigrams)
        root.put("perAppBigrams", JSONObject().apply {
            state.perAppBigrams.forEach { (pkg, heads) ->
                put(pkg, JSONObject().apply {
                    heads.forEach { (prev, sub) ->
                        put(prev, JSONObject().apply { sub.forEach { (next, c) -> put(next, c) } })
                    }
                })
            }
        })
        root.put("sentenceStartWords", JSONObject().apply {
            state.sentenceStartWords.forEach { (w, c) -> put(w, c) }
        })
        writeNestedIntMap(root, "perAppSentenceStarts", state.perAppSentenceStarts)
        writeNestedIntMap(root, "learnedWordLocales", state.learnedWordLocales)
        root.put("learnedCorrections", JSONObject().apply {
            state.learnedCorrections.forEach { (k, v) -> put(k, v) }
        })
        writeNestedIntMap(root, "learnedCorrectionVotes", state.learnedCorrectionVotes)
        root.put("voiceCorrections", JSONObject().apply {
            state.voiceCorrections.forEach { (k, v) -> put(k, v) }
        })
        root.put("recentEmojis", JSONArray().apply {
            state.recentEmojis.forEach { put(it) }
        })
        root.put("perAppTones", JSONObject().apply {
            state.perAppTones.forEach { (pkg, tone) -> put(pkg, tone) }
        })
        root.put("emojiSkinTones", JSONObject().apply {
            state.emojiSkinTones.forEach { (base, toned) -> put(base, toned) }
        })
        root.put("snippets", JSONArray().apply {
            state.snippets.forEach { s ->
                put(JSONObject().apply {
                    put("id", s.id)
                    put("trigger", s.trigger)
                    put("title", s.title)
                    put("body", s.body)
                })
            }
        })
        root.put("rejected", JSONArray().apply {
            state.rejectedCorrections.forEach { put(it) }
        })
        root.put("rejectedPairs", JSONArray().apply {
            state.rejectedCorrectionPairs.forEach { put(it) }
        })
        root.put("blockedWords", JSONArray().apply {
            state.blockedWords.forEach { put(it) }
        })
        state.profileLearningStore.writeToJson(root)
        return root.toString()
    }

    private fun readNestedIntMap(
        root: JSONObject,
        key: String,
        target: MutableMap<String, LinkedHashMap<String, Int>>,
        mergeWithExisting: Boolean = false
    ) {
        if (!mergeWithExisting) target.clear()
        root.optJSONObject(key)?.let { obj ->
            obj.keys().forEach { outer ->
                val sub = obj.optJSONObject(outer) ?: return@forEach
                val map = if (mergeWithExisting) target.getOrPut(outer) { linkedMapOf() } else linkedMapOf()
                sub.keys().forEach { inner ->
                    val diskCount = sub.optInt(inner, 1)
                    map[inner] = if (mergeWithExisting) ((map[inner] ?: 0) + diskCount).coerceAtMost(50_000) else diskCount
                }
                if (map.isNotEmpty()) target[outer] = map
            }
        }
    }

    private fun readPositiveNestedIntMap(
        root: JSONObject,
        key: String,
        target: MutableMap<String, LinkedHashMap<String, Int>>,
        mergeWithExisting: Boolean = false
    ) {
        if (!mergeWithExisting) target.clear()
        root.optJSONObject(key)?.let { obj ->
            obj.keys().forEach { outer ->
                val sub = obj.optJSONObject(outer) ?: return@forEach
                val map = if (mergeWithExisting) target.getOrPut(outer) { linkedMapOf() } else linkedMapOf()
                sub.keys().forEach { inner ->
                    val count = sub.optInt(inner, 1)
                    if (count > 0) {
                        map[inner] = if (mergeWithExisting) ((map[inner] ?: 0) + count).coerceAtMost(50_000) else count
                    }
                }
                if (map.isNotEmpty()) target[outer] = map
            }
        }
    }

    private fun writeNestedIntMap(
        root: JSONObject,
        key: String,
        source: Map<String, Map<String, Int>>
    ) {
        root.put(key, JSONObject().apply {
            source.forEach { (outer, sub) ->
                put(outer, JSONObject().apply { sub.forEach { (inner, count) -> put(inner, count) } })
            }
        })
    }
}
