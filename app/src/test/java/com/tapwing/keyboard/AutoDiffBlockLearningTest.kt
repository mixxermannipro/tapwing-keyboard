// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.stt.AutoDiffLearner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoDiffBlockLearningTest {

    @Test
    fun learnsSingleWordNameFixInEditedBlockTail() {
        val corrections = AutoDiffLearner.correctionsFromEditedBlock(
            committedBlock = "Rufen Sie bitte Frau Maier an.",
            currentBeforeCursor = "Hallo, rufen Sie bitte Frau Meyer an. "
        )
        assertEquals(1, corrections.size)
        assertEquals("Maier", corrections.single().heardWord)
        assertEquals("Meyer", corrections.single().correctedWord)
    }

    @Test
    fun unchangedBlockLearnsNothing() {
        assertTrue(
            AutoDiffLearner.correctionsFromEditedBlock(
                "Wir treffen uns morgen um 14 Uhr.",
                "Wir treffen uns morgen um 14 Uhr. "
            ).isEmpty()
        )
    }

    @Test
    fun multiWordRewriteDoesNotFalseLearn() {
        assertTrue(
            AutoDiffLearner.correctionsFromEditedBlock(
                "Ich gehe morgen zum Arzt.",
                "Ich gehe am Donnerstag zum Arzt. "
            ).isEmpty()
        )
    }

    @Test
    fun singleWordBlockIsNotLearned() {
        assertTrue(
            AutoDiffLearner.correctionsFromEditedBlock("Maier", "Meyer ").isEmpty()
        )
    }

    @Test
    fun shortEditedTailIsIgnored() {
        assertTrue(
            AutoDiffLearner.correctionsFromEditedBlock(
                "Rufen Sie bitte Frau Maier an.",
                "Meyer "
            ).isEmpty()
        )
    }
}
