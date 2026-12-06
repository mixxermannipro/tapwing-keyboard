// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.view.inputmethod.InputConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class EditorEditsTest {

    @Test
    fun graphemeLengthKeepsFamilyZwjFlagsCombiningMarksAndSurrogatesIntact() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\u200D\uD83D\uDC66" // 👨‍👩‍👧‍👦
        assertEquals(family.length, lastGraphemeClusterLength("hi $family"))
        assertEquals(7, lastGraphemeCodePointCount("hi $family"))

        val flags = "\uD83C\uDDFA\uD83C\uDDF8\uD83C\uDDE9\uD83C\uDDEA" // 🇺🇸🇩🇪
        assertEquals(4, lastGraphemeClusterLength(flags))
        assertEquals(2, lastGraphemeCodePointCount(flags))

        val combining = "cafe\u0301"
        assertEquals(2, lastGraphemeClusterLength(combining))
        assertEquals(2, lastGraphemeCodePointCount(combining))

        assertEquals(2, lastGraphemeClusterLength("ok\r\n"))
        assertEquals(1, lastGraphemeClusterLength("abc"))
    }

    @Test
    fun safeDeleteLastGraphemeDeletesWholeEmojiWithoutBrokenSurrogates() {
        val buf = StringBuilder("Hi 👨‍👩‍👧‍👦")
        val ic = fakeInputConnection(buf, cursorPos = { buf.length })
        assertTrue(ic.safeDeleteLastGrapheme())
        assertEquals("Hi ", buf.toString())

        val flagBuf = StringBuilder("Go 🇩🇪")
        val flagIc = fakeInputConnection(flagBuf, cursorPos = { flagBuf.length })
        assertTrue(flagIc.safeDeleteLastGrapheme())
        assertEquals("Go ", flagBuf.toString())
    }

    @Test
    fun replaceEditorTextRollsBackCursorWithAfterLengthWhenCommitFails() {
        val buf = StringBuilder("Hello world!")
        var cursor = 6 // right between "Hello " and "world!"
        val ic = fakeInputConnection(
            buf = buf,
            cursorPos = { cursor },
            setCursorPos = { cursor = it },
            failCommitOn = { text -> text == "FAIL" }
        )

        val ok = ic.replaceEditorText(
            beforeLength = 6,
            afterLength = 6,
            original = "Hello world!",
            replacement = "FAIL"
        )
        assertFalse(ok)
        assertEquals("Hello world!", buf.toString())
        assertEquals(6, cursor)
    }

    @Test
    fun safeCommitAndDeleteCatchDeadObjectExceptionsGracefully() {
        val brokenIc = Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "endBatchEdit" -> true
                else -> throw IllegalStateException("DeadObjectException simulated")
            }
        } as InputConnection

        assertFalse(brokenIc.safeCommitText("a", 1))
        assertFalse(brokenIc.safeDeleteLastGrapheme())
        assertEquals("", brokenIc.safeGetTextBeforeCursor(10))
        assertEquals(SurroundingSnapshot(), brokenIc.safeGetSurroundingSnapshot())
    }

    private fun fakeInputConnection(
        buf: StringBuilder,
        cursorPos: () -> Int,
        setCursorPos: (Int) -> Unit = {},
        failCommitOn: (String) -> Boolean = { false }
    ): InputConnection {
        return Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java)
        ) { _, method, args ->
            when (method.name) {
                "beginBatchEdit", "endBatchEdit", "finishComposingText" -> true
                "getTextBeforeCursor" -> {
                    val n = args[0] as Int
                    val c = cursorPos().coerceIn(0, buf.length)
                    buf.substring((c - n).coerceAtLeast(0), c)
                }
                "getTextAfterCursor" -> {
                    val n = args[0] as Int
                    val c = cursorPos().coerceIn(0, buf.length)
                    buf.substring(c, (c + n).coerceAtMost(buf.length))
                }
                "getSelectedText" -> ""
                "deleteSurroundingTextInCodePoints" -> {
                    val beforeCp = args[0] as Int
                    val afterCp = args[1] as Int
                    val c = cursorPos().coerceIn(0, buf.length)
                    val start = Character.offsetByCodePoints(buf, c, -beforeCp.coerceAtMost(Character.codePointCount(buf, 0, c)))
                    val end = Character.offsetByCodePoints(buf, c, afterCp.coerceAtMost(Character.codePointCount(buf, c, buf.length)))
                    buf.delete(start, end)
                    setCursorPos(start)
                    true
                }
                "deleteSurroundingText" -> {
                    val beforeLen = args[0] as Int
                    val afterLen = args[1] as Int
                    val c = cursorPos().coerceIn(0, buf.length)
                    val start = (c - beforeLen).coerceAtLeast(0)
                    val end = (c + afterLen).coerceAtMost(buf.length)
                    buf.delete(start, end)
                    setCursorPos(start)
                    true
                }
                "commitText" -> {
                    val text = args[0].toString()
                    val newPos = args[1] as Int
                    if (failCommitOn(text)) {
                        false
                    } else {
                        val c = cursorPos().coerceIn(0, buf.length)
                        buf.insert(c, text)
                        val nextCursor = if (newPos > 0) c + text.length + (newPos - 1) else c + newPos
                        setCursorPos(nextCursor.coerceIn(0, buf.length))
                        true
                    }
                }
                else -> null
            }
        } as InputConnection
    }
}
