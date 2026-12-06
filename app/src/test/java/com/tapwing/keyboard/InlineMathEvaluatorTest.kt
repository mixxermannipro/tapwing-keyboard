// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineMathEvaluatorTest {

    @Test
    fun evaluatesGermanAndEnglishArithmeticInStrip() {
        val mul = InlineMathEvaluator.evaluateTrailingExpression("24*7=", "de")
        assertNotNull(mul)
        assertEquals("168", mul?.formattedResult)
        assertEquals(false, mul?.appendEqualsPrefix)

        val dec = InlineMathEvaluator.evaluateTrailingExpression("Preis 19,5+4,5", "de")
        assertNotNull(dec)
        assertEquals("24", dec?.formattedResult)
        assertEquals(true, dec?.appendEqualsPrefix)

        val div = InlineMathEvaluator.evaluateTrailingExpression("(10+5)/2=", "en")
        assertEquals("7.5", div?.formattedResult)

        val pct = InlineMathEvaluator.evaluateTrailingExpression("150+19%=", "de")
        assertEquals("178,5", pct?.formattedResult)

        val pow = InlineMathEvaluator.evaluateTrailingExpression("2^8=", "en")
        assertEquals("256", pow?.formattedResult)

        // Single number without operator must not trigger
        assertNull(InlineMathEvaluator.evaluateTrailingExpression("2026", "de"))
    }

    @Test
    fun ignoresDatesPhoneNumbersHyphenRangesAndTrailingSpaces() {
        assertNull(InlineMathEvaluator.evaluateTrailingExpression("2026-11-28", "de"))
        assertNull(InlineMathEvaluator.evaluateTrailingExpression("28/11/2026", "de"))
        assertNull(InlineMathEvaluator.evaluateTrailingExpression("0170-1234567", "de"))
        assertNull(InlineMathEvaluator.evaluateTrailingExpression("10-12", "de"))
        assertNull(InlineMathEvaluator.evaluateTrailingExpression("24*7 ", "de"))
        assertNull(InlineMathEvaluator.evaluateTrailingExpression("abc1+2", "en"))

        // Explicit '=' or spaced minus still evaluates hyphenated subtraction
        assertEquals("-2", InlineMathEvaluator.evaluateTrailingExpression("10-12=", "de")?.formattedResult)
        assertEquals("-2", InlineMathEvaluator.evaluateTrailingExpression("10 - 12", "de")?.formattedResult)
    }

    @Test
    fun handlesLeadingUnaryMinusThousandsSeparatorsPrecedenceAndLargeExponents() {
        val neg = InlineMathEvaluator.evaluateTrailingExpression("-5+10", "de")
        assertEquals("5", neg?.formattedResult)
        assertEquals(5, neg?.replaceCharCount)

        val negWithPrefix = InlineMathEvaluator.evaluateTrailingExpression("Ergebnis: -5+10=", "de")
        assertEquals("5", negWithPrefix?.formattedResult)
        assertEquals(6, negWithPrefix?.replaceCharCount)

        assertEquals("2000", InlineMathEvaluator.evaluateTrailingExpression("1.500+500", "de")?.formattedResult)
        assertEquals("2000,25", InlineMathEvaluator.evaluateTrailingExpression("1.500,25+500", "de")?.formattedResult)
        assertEquals("2000", InlineMathEvaluator.evaluateTrailingExpression("1,500+500", "en")?.formattedResult)

        assertEquals("-4", InlineMathEvaluator.evaluateTrailingExpression("-2^2=", "en")?.formattedResult)
        assertEquals("4", InlineMathEvaluator.evaluateTrailingExpression("(-2)^2=", "en")?.formattedResult)
        assertEquals("0.25", InlineMathEvaluator.evaluateTrailingExpression("2^-2=", "en")?.formattedResult)

        val huge = InlineMathEvaluator.evaluateTrailingExpression("10^300=", "en")
        assertNotNull(huge)
        assertTrue((huge?.formattedResult?.length ?: 999) <= 24)
    }

    @Test
    fun rejectsDeepParenthesisNestingAndRunsLinearlyWithoutRedos() {
        val deep = "(".repeat(40) + "1+1" + ")".repeat(40) + "="
        assertNull(InlineMathEvaluator.evaluateTrailingExpression(deep, "en"))

        val longDigits = "1".repeat(500) + "+" + "2".repeat(10)
        val startNs = System.nanoTime()
        InlineMathEvaluator.evaluateTrailingExpression(longDigits, "en")
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        assertTrue("Expected linear runtime < 50ms, was $elapsedMs ms", elapsedMs < 50.0)
    }
}
