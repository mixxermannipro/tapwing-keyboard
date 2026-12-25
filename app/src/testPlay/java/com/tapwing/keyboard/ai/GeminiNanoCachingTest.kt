// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import com.google.mlkit.genai.common.ExperimentalGenAiApi
import com.tapwing.keyboard.voice.VoiceEditPlanParser
import com.tapwing.keyboard.voice.VoicePlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Prefix caching + VoiceEditPlan schema for GeminiNanoClient (Issue #345). */
@OptIn(ExperimentalGenAiApi::class)
class GeminiNanoCachingTest {

    @Test
    fun promptRequestCarriesFixedSystemInstructionAsCacheablePrefix() {
        val request = GeminiNanoClient.buildPromptRequest("Hello world")
        assertEquals(GeminiNanoClient.SYSTEM_INSTRUCTION, request.systemInstruction?.textString)
        assertTrue("system instruction must be cached", request.promptPrefix?.shouldCacheSystemInstruction() == true)
        assertTrue("tools must not be cached", request.promptPrefix?.shouldCacheTools() == false)
        assertTrue("session cache write must be enabled", request.enableSessionCacheWrite)
        assertEquals(
            GeminiNanoClient.prefixCacheKeyFor(GeminiNanoClient.SYSTEM_INSTRUCTION),
            request.sessionId
        )
        assertEquals("Hello world", request.text?.textString)
    }

    @Test
    fun cacheKeyIsDeterministicAndInstructionSensitive() {
        assertEquals(
            GeminiNanoClient.prefixCacheKeyFor("fixed instruction"),
            GeminiNanoClient.prefixCacheKeyFor("fixed instruction")
        )
        assertNotEquals(
            GeminiNanoClient.prefixCacheKeyFor("fixed instruction"),
            GeminiNanoClient.prefixCacheKeyFor("other instruction")
        )
        assertTrue(GeminiNanoClient.prefixCacheKeyFor("x").startsWith("tapwing-prompt-"))
    }

    @Test
    fun voiceEditPlanRequestUsesSchemaInstructionWithItsOwnCacheKey() {
        val request = GeminiNanoClient.buildVoiceEditPlanRequest("Make it shorter")
        val instruction = request.systemInstruction?.textString.orEmpty()
        assertTrue("schema must be part of the system instruction", GeminiNanoClient.VOICE_EDIT_PLAN_SCHEMA_JSON in instruction)
        assertTrue("allowlist must be in the schema", "\"add_emoji\"" in instruction)
        assertTrue("unknown ops must not be allowed", "\"send\"" !in instruction)
        assertNotEquals(
            GeminiNanoClient.prefixCacheKeyFor(GeminiNanoClient.SYSTEM_INSTRUCTION),
            request.sessionId
        )
    }

    @Test
    fun voiceEditPlanParserAcceptsValidAndRejectsInvalidFixtures() {
        val valid = VoiceEditPlanParser.parseJson(
            """{"type": "edit", "ops": [{"op": "restyle", "style": "concise"}]}"""
        )
        assertEquals(VoicePlan.Edit(listOf(com.tapwing.keyboard.voice.VoiceEditOp.Restyle(
            com.tapwing.keyboard.voice.VoiceEditStyle.CONCISE))), valid)

        assertNull("unknown op must be rejected", VoiceEditPlanParser.parseJson(
            """{"type": "edit", "ops": [{"op": "send", "text": "hi"}]}"""
        ))
        assertNull("non-JSON must be rejected", VoiceEditPlanParser.parseJson("not json at all"))
        assertNull("unknown type must be rejected", VoiceEditPlanParser.parseJson(
            """{"type": "delete_everything"}"""
        ))
    }
}
