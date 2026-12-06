// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.data.KeyboardLocales
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow

data class MathSuggestion(
    val formattedResult: String,
    val replaceCharCount: Int,
    val appendEqualsPrefix: Boolean
)

/**
 * Pure Kotlin safe recursive-descent arithmetic evaluator for the keyboard suggestion strip.
 * Supports +, -, *, /, ^, and percentage modifiers (e.g. "24*7", "150+19%=", "2^8=", "(12+8)/4=").
 */
object InlineMathEvaluator {

    private const val MAX_PAREN_DEPTH = 32
    private const val MAX_PLAIN_MAGNITUDE = 1e15

    private val DATE_DASH_OR_SLASH_REGEX = Regex("""^(?:\d{4}[-/]\d{1,2}[-/]\d{1,2}|\d{1,2}[-/]\d{1,2}[-/]\d{2,4})$""")
    private val PHONE_NUMBER_REGEX = Regex("""^0\d+(?:[-/]\d{2,})+$""")
    private val HYPHEN_RANGE_REGEX = Regex("""^\d+-\d+$""")
    private val NUMBER_TOKEN_REGEX = Regex("""\d+(?:[.,]\d+)*""")
    private val THOUSANDS_DOT_REGEX = Regex("""^\d{1,3}(?:\.\d{3})+$""")
    private val THOUSANDS_COMMA_REGEX = Regex("""^\d{1,3}(?:,\d{3})+$""")

    fun evaluateTrailingExpression(textBeforeCursor: String, locale: String): MathSuggestion? {
        val extracted = extractTrailingExpression(textBeforeCursor) ?: return null
        val fullMatch = extracted.fullMatch
        val exprRaw = extracted.exprRaw
        val hasTrailingEquals = extracted.hasTrailingEquals
        val exprNoSpaces = exprRaw.replace(" ", "")

        if (isFalseTrigger(exprRaw, exprNoSpaces, hasTrailingEquals)) return null

        val usesCommaDecimal = KeyboardLocales.specFor(locale).usesCommaDecimal
        val normalized = normalizeExpression(exprNoSpaces, usesCommaDecimal)
            .replace('×', '*')
            .replace('÷', '/')

        if (!hasBinaryOperator(normalized)) return null

        val value = runCatching { Parser(normalized).parse() }.getOrNull() ?: return null
        if (!value.isFinite()) return null

        val formatted = formatNumber(value, usesCommaDecimal) ?: return null
        return MathSuggestion(
            formattedResult = formatted,
            replaceCharCount = fullMatch.length,
            appendEqualsPrefix = !hasTrailingEquals
        )
    }

    private data class ExtractedExpression(
        val fullMatch: String,
        val exprRaw: String,
        val hasTrailingEquals: Boolean
    )

    /**
     * Linear O(N) backward scanner replacing regex backtracking.
     */
    private fun extractTrailingExpression(text: String): ExtractedExpression? {
        if (text.isEmpty() || text.last().isWhitespace()) return null

        val hasTrailingEquals = text.last() == '='
        var end = if (hasTrailingEquals) text.length - 1 else text.length
        while (hasTrailingEquals && end > 0 && text[end - 1] == ' ') {
            end--
        }
        if (end <= 0) return null

        val tail = text[end - 1]
        if (!tail.isDigit() && tail != ')' && tail != '%') return null

        var start = end
        var i = end - 1
        while (i >= 0) {
            val ch = text[i]
            if (isMathChar(ch)) {
                start = i
                i--
            } else if (ch == ' ') {
                var j = i
                while (j >= 0 && text[j] == ' ') j--
                if (j < 0) break
                val left = text[j]
                val right = text[start]
                val connectsMath = isMathChar(left) &&
                    (isOperatorOrSign(right) || isOperatorOrSign(left) || left == '(' || right == ')')
                if (!connectsMath) break
                start = j + 1
                i = j
            } else {
                break
            }
        }

        if (start >= end) return null
        if (start > 0) {
            val prev = text[start - 1]
            if (prev.isLetterOrDigit() || prev == '_') return null
        }

        val exprRaw = text.substring(start, end)
        val fullMatch = text.substring(start)
        return ExtractedExpression(fullMatch, exprRaw, hasTrailingEquals)
    }

    private fun isMathChar(ch: Char): Boolean =
        ch in '0'..'9' || ch == '.' || ch == ',' || ch == '+' || ch == '-' ||
            ch == '*' || ch == '/' || ch == '×' || ch == '÷' || ch == '^' ||
            ch == '%' || ch == '(' || ch == ')'

    private fun isOperatorOrSign(ch: Char): Boolean =
        ch == '+' || ch == '-' || ch == '*' || ch == '/' || ch == '×' || ch == '÷' || ch == '^'

    private fun isFalseTrigger(exprRaw: String, exprNoSpaces: String, hasTrailingEquals: Boolean): Boolean {
        if (DATE_DASH_OR_SLASH_REGEX.matches(exprNoSpaces)) return true
        if (PHONE_NUMBER_REGEX.matches(exprNoSpaces)) return true
        if (!hasTrailingEquals && HYPHEN_RANGE_REGEX.matches(exprRaw)) return true
        return false
    }

    private fun normalizeExpression(exprNoSpaces: String, usesCommaDecimal: Boolean): String {
        return NUMBER_TOKEN_REGEX.replace(exprNoSpaces) { match ->
            normalizeNumberToken(match.value, usesCommaDecimal)
        }
    }

    private fun normalizeNumberToken(token: String, usesCommaDecimal: Boolean): String {
        return if (usesCommaDecimal) {
            val commaIdx = token.indexOf(',')
            if (commaIdx >= 0) {
                val intPart = token.substring(0, commaIdx)
                val fracPart = token.substring(commaIdx + 1)
                val cleanInt = if (THOUSANDS_DOT_REGEX.matches(intPart)) intPart.replace(".", "") else intPart
                "$cleanInt.${fracPart.replace(",", ".")}"
            } else if (THOUSANDS_DOT_REGEX.matches(token)) {
                token.replace(".", "")
            } else {
                token
            }
        } else {
            val dotIdx = token.indexOf('.')
            if (dotIdx >= 0) {
                val intPart = token.substring(0, dotIdx)
                val fracPart = token.substring(dotIdx + 1)
                val cleanInt = if (THOUSANDS_COMMA_REGEX.matches(intPart)) intPart.replace(",", "") else intPart
                "$cleanInt.${fracPart.replace(",", "")}"
            } else if (THOUSANDS_COMMA_REGEX.matches(token)) {
                token.replace(",", "")
            } else {
                token.replace(',', '.')
            }
        }
    }

    private fun hasBinaryOperator(normalized: String): Boolean {
        for (i in normalized.indices) {
            val ch = normalized[i]
            if (ch == '+' || ch == '*' || ch == '/' || ch == '^') return true
            if (ch == '-' && i > 0) {
                val prev = normalized[i - 1]
                if (prev.isDigit() || prev == ')' || prev == '%') return true
            }
        }
        return false
    }

    private fun formatNumber(value: Double, usesCommaDecimal: Boolean): String? {
        if (!value.isFinite()) return null
        val absVal = abs(value)
        val raw = if (absVal >= MAX_PLAIN_MAGNITUDE) {
            val symbols = DecimalFormatSymbols(Locale.US)
            DecimalFormat("0.######E0", symbols).format(value)
        } else {
            val bd = BigDecimal.valueOf(value).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros()
            val plain = bd.toPlainString()
            if (plain == "-0") "0" else plain
        }
        if (raw.length > 24) return null
        return if (usesCommaDecimal) raw.replace('.', ',') else raw
    }

    private class Parser(private val s: String) {
        private var pos = 0
        private var parenDepth = 0

        fun parse(): Double {
            val res = parseExpression()
            if (pos != s.length) throw IllegalArgumentException("Unexpected trailing token")
            return res
        }

        private fun parseExpression(): Double {
            var x = parseTerm()
            while (pos < s.length) {
                when (s[pos]) {
                    '+' -> {
                        pos++
                        val term = parseTermWithPercentBase(x)
                        x += term
                    }
                    '-' -> {
                        pos++
                        val term = parseTermWithPercentBase(x)
                        x -= term
                    }
                    else -> return x
                }
            }
            return x
        }

        private fun parseTermWithPercentBase(base: Double): Double {
            val startPos = pos
            val rawTerm = parseTerm()
            // Check if the term ended with '%' at top level (handled in parsePrimary as /100.0;
            // for "+ 19%" or "- 20%" on base, treat x + y% as x + x * (y/100))
            val slice = s.substring(startPos, pos)
            if (slice.endsWith("%") && !slice.contains('*') && !slice.contains('/')) {
                return base * rawTerm
            }
            return rawTerm
        }

        private fun parseTerm(): Double {
            var x = parseSignedFactor()
            while (pos < s.length) {
                when (s[pos]) {
                    '*' -> {
                        pos++
                        x *= parseSignedFactor()
                    }
                    '/' -> {
                        pos++
                        val d = parseSignedFactor()
                        if (d == 0.0) throw ArithmeticException("Division by zero")
                        x /= d
                    }
                    else -> return x
                }
            }
            return x
        }

        private fun parseSignedFactor(): Double {
            if (pos < s.length && s[pos] == '+') {
                pos++
                return parseSignedFactor()
            }
            if (pos < s.length && s[pos] == '-') {
                pos++
                return -parseSignedFactor()
            }
            return parsePower()
        }

        private fun parsePower(): Double {
            var x = parsePrimary()
            if (pos < s.length && s[pos] == '^') {
                pos++
                val exp = parseSignedFactor()
                x = x.pow(exp)
            }
            return x
        }

        private fun parsePrimary(): Double {
            var value: Double
            if (pos < s.length && s[pos] == '(') {
                parenDepth++
                if (parenDepth > MAX_PAREN_DEPTH) {
                    throw IllegalArgumentException("Parenthesis nesting exceeds $MAX_PAREN_DEPTH")
                }
                pos++
                value = parseExpression()
                if (pos >= s.length || s[pos] != ')') {
                    throw IllegalArgumentException("Missing closing paren")
                }
                pos++
                parenDepth--
            } else {
                val start = pos
                while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) {
                    pos++
                }
                if (pos == start) throw IllegalArgumentException("Expected number")
                value = s.substring(start, pos).toDouble()
            }
            while (pos < s.length && s[pos] == '%') {
                pos++
                value /= 100.0
            }
            return value
        }
    }
}
