// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.dictionary.KeyCenter
import com.tapwing.keyboard.dictionary.SwipeGestureDecoder
import com.tapwing.keyboard.dictionary.SwipePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeTurningPointsTest {

    private val centers: List<KeyCenter> by lazy {
        val row1 = "qwertzuiop"
        val row2 = "asdfghjkl"
        val row3 = "yxcvbnm"
        buildList {
            row1.forEachIndexed { idx, ch -> add(KeyCenter(ch, 50f + idx * 100f, 50f)) }
            row2.forEachIndexed { idx, ch -> add(KeyCenter(ch, 100f + idx * 100f, 150f)) }
            row3.forEachIndexed { idx, ch -> add(KeyCenter(ch, 180f + idx * 100f, 250f)) }
        }
    }

    private fun pointAt(ch: Char): SwipePoint {
        val kc = centers.first { it.char == ch }
        return SwipePoint(kc.x, kc.y)
    }

    @Test
    fun sharpReversalIsDetectedAsTurningPoint() {
        // h -> a -> l : goes left, then sharply back right.
        val path = listOf(pointAt('h'), pointAt('a'), pointAt('l'))
        val turns = SwipeGestureDecoder.turningPoints(path, minSegmentPx = 35f)
        assertEquals(1, turns.size)
        assertEquals(pointAt('a').x, turns.single().x, 0.01f)
    }

    @Test
    fun straightLineHasNoTurningPoints() {
        val path = listOf(pointAt('q'), pointAt('w'), pointAt('e'), pointAt('r'))
        assertTrue(SwipeGestureDecoder.turningPoints(path, minSegmentPx = 35f).isEmpty())
    }

    @Test
    fun jitterBelowSegmentThresholdIsIgnored() {
        val path = listOf(
            SwipePoint(0f, 0f), SwipePoint(10f, 0f), SwipePoint(10f, 10f), SwipePoint(100f, 10f)
        )
        assertTrue(SwipeGestureDecoder.turningPoints(path, minSegmentPx = 35f).isEmpty())
    }

    @Test
    fun cornerWordDecodesAsTopCandidate() {
        val points = listOf('h', 'a', 'l', 'o').map(::pointAt)
        val candidates = SwipeGestureDecoder.decodeSwipe(points, centers, locale = "de")
        assertTrue("Expected 'hallo' in $candidates", candidates.any { it.equals("hallo", ignoreCase = true) })
        assertEquals("hallo", candidates.firstOrNull()?.lowercase())
    }
}
