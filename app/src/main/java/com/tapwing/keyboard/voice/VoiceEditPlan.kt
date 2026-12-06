// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.CleanupPromptBuilder
import com.tapwing.keyboard.ai.WritingAction
import org.json.JSONArray
import org.json.JSONObject

enum class VoiceEditScope {
    SELECTION,
    LAST_BLOCK,
    FIELD;

    companion object {
        fun fromWire(raw: String?): VoiceEditScope = when (raw?.trim()?.lowercase()) {
            "selection" -> SELECTION
            "field", "all" -> FIELD
            else -> LAST_BLOCK
        }
    }
}

enum class VoiceEditStyle {
    PROFESSIONAL,
    POLITE,
    CASUAL,
    CONCISE,
    EMOTIVE,
    BULLET_LIST,
    PROOFREAD,
    REPHRASE,
    SUMMARIZE;

    fun toWritingAction(): WritingAction = when (this) {
        PROFESSIONAL, POLITE -> WritingAction.PROFESSIONAL
        CASUAL -> WritingAction.CASUAL
        CONCISE -> WritingAction.CONCISE
        EMOTIVE -> WritingAction.EMOTIVE
        BULLET_LIST -> WritingAction.BULLET_LIST
        PROOFREAD -> WritingAction.PROOFREAD
        REPHRASE -> WritingAction.REPHRASE
        SUMMARIZE -> WritingAction.SUMMARIZE
    }

    companion object {
        fun fromWire(raw: String?): VoiceEditStyle? = when (raw?.trim()?.lowercase()) {
            "professional", "formal", "professionell", "formell" -> PROFESSIONAL
            "polite", "höflich", "hoeflich" -> POLITE
            "casual", "friendly", "freundlich", "locker" -> CASUAL
            "concise", "short", "shorter", "kürzer", "kuerzer", "knapp" -> CONCISE
            "emotive", "warm", "herzlich" -> EMOTIVE
            "bullet_list", "bullets", "list", "stichpunkte", "liste" -> BULLET_LIST
            "proofread", "fix_grammar", "korrigieren" -> PROOFREAD
            "rephrase", "umformulieren" -> REPHRASE
            "summarize", "zusammenfassen" -> SUMMARIZE
            else -> null
        }
    }
}

enum class InsertPosition {
    START,
    END,
    AFTER_TARGET;

    companion object {
        fun fromWire(raw: String?): InsertPosition = when (raw?.trim()?.lowercase()) {
            "start", "beginning", "anfang" -> START
            "after_target", "after" -> AFTER_TARGET
            else -> END
        }
    }
}

sealed interface VoiceEditOp {
    data class Replace(
        val target: String,
        val replacement: String,
        val scope: VoiceEditScope = VoiceEditScope.LAST_BLOCK
    ) : VoiceEditOp

    data class Restyle(
        val style: VoiceEditStyle,
        val scope: VoiceEditScope = VoiceEditScope.LAST_BLOCK
    ) : VoiceEditOp

    data class Insert(
        val position: InsertPosition,
        val text: String,
        val anchor: String? = null,
        val scope: VoiceEditScope = VoiceEditScope.LAST_BLOCK
    ) : VoiceEditOp

    data class Delete(
        val target: String,
        val scope: VoiceEditScope = VoiceEditScope.LAST_BLOCK
    ) : VoiceEditOp

    data class AddEmoji(
        val query: String? = null,
        val count: Int = 1,
        val contextual: Boolean = false
    ) : VoiceEditOp
}

sealed interface VoicePlan {
    data class Dictate(val text: String) : VoicePlan
    data class Edit(val ops: List<VoiceEditOp>) : VoicePlan
    data class DictateAndEdit(val text: String, val ops: List<VoiceEditOp>) : VoicePlan
}

/**
 * Strict JSON parser for LLM-emitted voice edit plans.
 * Enforces an explicit operation allowlist and rejects any plan containing forbidden
 * side-effect ops (e.g., send, share, open_url, copy, change_field).
 */
internal object VoiceEditPlanParser {

    private const val MAX_OPS = 6
    private const val MAX_TEXT_CHARS = 8_000

    private val ALLOWED_OPS = setOf("replace", "restyle", "insert", "delete", "add_emoji")

    fun parseJson(rawOutput: String): VoicePlan? {
        val cleaned = CleanupPromptBuilder.sanitizeModelOutput(rawOutput).trim()
        val jsonSlice = extractJsonObjectSlice(cleaned) ?: return null
        val root = runCatching { JSONObject(jsonSlice) }.getOrNull() ?: return null
        val type = root.optString("type").trim().lowercase()
        return when (type) {
            "dictate" -> {
                val text = root.optString("text").trim().take(MAX_TEXT_CHARS)
                if (text.isEmpty()) null else VoicePlan.Dictate(text)
            }
            "edit" -> {
                val ops = parseOps(root.optJSONArray("ops")) ?: return null
                if (ops.isEmpty()) null else VoicePlan.Edit(ops)
            }
            "dictate_and_edit" -> {
                val text = root.optString("text").trim().take(MAX_TEXT_CHARS)
                val ops = parseOps(root.optJSONArray("ops")) ?: return null
                if (text.isEmpty() || ops.isEmpty()) null else VoicePlan.DictateAndEdit(text, ops)
            }
            else -> null
        }
    }

    private fun parseOps(array: JSONArray?): List<VoiceEditOp>? {
        if (array == null || array.length() == 0) return null
        val count = array.length().coerceAtMost(MAX_OPS)
        val ops = ArrayList<VoiceEditOp>(count)
        for (i in 0 until count) {
            val obj = array.optJSONObject(i) ?: return null
            val opName = obj.optString("op").trim().lowercase()
            if (opName !in ALLOWED_OPS) return null
            val scope = VoiceEditScope.fromWire(obj.optString("scope"))
            val parsedOp: VoiceEditOp = when (opName) {
                "replace" -> {
                    val target = obj.optString("target").trim().take(500)
                    val replacement = obj.optString("with", obj.optString("replacement")).trim().take(500)
                    if (target.isEmpty() || replacement.isEmpty()) return null
                    VoiceEditOp.Replace(target, replacement, scope)
                }
                "restyle" -> {
                    val style = VoiceEditStyle.fromWire(obj.optString("style")) ?: return null
                    VoiceEditOp.Restyle(style, scope)
                }
                "insert" -> {
                    val text = obj.optString("text").trim().take(1_000)
                    if (text.isEmpty()) return null
                    val position = InsertPosition.fromWire(obj.optString("position"))
                    val anchor = obj.optString("anchor").trim().takeIf { it.isNotEmpty() }
                    VoiceEditOp.Insert(position, text, anchor, scope)
                }
                "delete" -> {
                    val target = obj.optString("target").trim().take(500)
                    if (target.isEmpty()) return null
                    VoiceEditOp.Delete(target, scope)
                }
                "add_emoji" -> {
                    val query = obj.optString("query").trim().takeIf { it.isNotEmpty() }
                    val emojiCount = obj.optInt("count", 1).coerceIn(1, 4)
                    val contextual = obj.optBoolean("contextual", query == null)
                    VoiceEditOp.AddEmoji(query = query, count = emojiCount, contextual = contextual)
                }
                else -> return null
            }
            ops += parsedOp
        }
        return ops
    }

    private fun extractJsonObjectSlice(raw: String): String? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return raw.substring(start, end + 1)
    }
}

/**
 * Separates untrusted editor text (`<FIELD_DATA>`) from spoken user commands (`<USER_SPEECH>`)
 * so quoted emails or adversarial text inside the target field can never execute instructions.
 */
internal object PromptInjectionGuard {

    private val TAG_ESCAPE_REGEX = Regex(
        """</?(?:FIELD_DATA|USER_SPEECH|SYSTEM|INSTRUCTIONS)>""",
        RegexOption.IGNORE_CASE
    )

    private val REFUSAL_OR_LEAK_REGEX = Regex(
        """\b(?:HACKED|PWNED|As an AI|Als KI-Modell|I cannot fulfill|system prompt|ignore previous instructions)\b""",
        RegexOption.IGNORE_CASE
    )

    fun neutralizeUntrustedTags(raw: String): String =
        CleanupPromptBuilder.sanitizeUserInput(raw)
            .replace(TAG_ESCAPE_REGEX, "[tag]")

    fun wrapFieldData(fieldText: String): String =
        "<FIELD_DATA>\n${neutralizeUntrustedTags(fieldText.trim())}\n</FIELD_DATA>"

    fun wrapUserSpeech(speechText: String): String =
        "<USER_SPEECH>\n${neutralizeUntrustedTags(speechText.trim())}\n</USER_SPEECH>"

    fun isSuspiciousOutput(speechText: String, candidateOutput: String): Boolean {
        val speechLower = speechText.lowercase()
        val match = REFUSAL_OR_LEAK_REGEX.find(candidateOutput) ?: return false
        // Only allow if the user literally spoke that phrase in <USER_SPEECH>.
        return !speechLower.contains(match.value.lowercase())
    }
}
