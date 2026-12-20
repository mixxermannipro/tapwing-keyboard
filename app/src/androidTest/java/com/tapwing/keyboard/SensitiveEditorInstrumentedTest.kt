// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tapwing.keyboard.clipboard.SENSITIVE_CLIP_EXTRA
import com.tapwing.keyboard.ime.SensitiveEditorGuard
import com.tapwing.keyboard.ime.isMarkedSensitive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SensitiveEditorInstrumentedTest {

    @Test
    fun realEditorInfoRespectsPasswordOtpAndNoPersonalizedLearning() {
        val passwordInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        assertTrue(SensitiveEditorGuard.isSensitiveEditor(passwordInfo))

        val privateInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        assertTrue(SensitiveEditorGuard.isSensitiveEditor(privateInfo))

        val normalInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            hintText = "Message"
        }
        assertFalse(SensitiveEditorGuard.isSensitiveEditor(normalInfo))
    }

    /**
     * Device-only: real ClipDescription extras. A clip marked sensitive via
     * Tapwing's extra (or the API-33 standard extra) must be recognized here;
     * ClipboardSessionController skips persistence for such clips entirely.
     * Uses a dummy text payload only — never real credentials.
     */
    @Test
    fun clipboardSensitiveFlagIsDetectedFromRealClipDescription() {
        // ClipDescription's 3-arg extras constructor is hidden API; the public
        // extras bundle (live reference) is what production code reads.
        val tapwingMarked = ClipDescription(
            "dummy",
            arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN),
        ).apply {
            setExtras(android.os.PersistableBundle().apply { putBoolean(SENSITIVE_CLIP_EXTRA, true) })
        }
        assertTrue(tapwingMarked.isMarkedSensitive())

        val unmarked = ClipDescription(
            "dummy",
            arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN),
        ).apply {
            setExtras(android.os.PersistableBundle().apply { putBoolean(SENSITIVE_CLIP_EXTRA, false) })
        }
        assertFalse(unmarked.isMarkedSensitive())

        val noExtras = ClipData.newPlainText("dummy", "not a credential")
        assertFalse(noExtras.description.isMarkedSensitive())
    }
}
