// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.ai.WritingToolsOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WritingToolsCoordinatorTest {

    @Test
    fun guardsAgainstStaleAsyncCompletionsAndManagesCloudBadge() {
        val coord = WritingToolsCoordinator()
        coord.beginSession("Original text")
        assertEquals("Original text", coord.state.sourceText)
        assertFalse(coord.state.isLoading)

        val gen1 = coord.startAction(WritingAction.PROOFREAD, cloudLabel = "Groq")
        assertTrue(coord.state.isLoading)
        assertEquals("Groq", coord.state.activeCloudLabel)

        // User starts a newer action before gen1 returns
        val gen2 = coord.startAction(WritingAction.CONCISE, cloudLabel = null)
        assertFalse("Stale generation must be ignored", coord.completeAction(gen1, WritingToolsOutput("Stale", "test")))
        assertTrue(coord.state.isLoading)

        assertTrue(coord.completeAction(gen2, WritingToolsOutput("Concise text", "local")))
        assertFalse(coord.state.isLoading)
        assertNull(coord.state.activeCloudLabel)
        assertEquals("Concise text", coord.state.output?.rewrittenText)

        coord.reset()
        assertEquals("", coord.state.sourceText)
        assertNull(coord.state.output)
    }

    @Test
    fun failActionClearsLoadingOnlyForActiveGeneration() {
        val coord = WritingToolsCoordinator()
        val gen1 = coord.startAction(WritingAction.REPHRASE, cloudLabel = "Gemini")
        val gen2 = coord.startAction(WritingAction.TRANSLATE, cloudLabel = "Gemini")

        assertFalse(coord.failAction(gen1))
        assertTrue(coord.state.isLoading)

        assertTrue(coord.failAction(gen2))
        assertFalse(coord.state.isLoading)
        assertNull(coord.state.activeCloudLabel)
    }
}
