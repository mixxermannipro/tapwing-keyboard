// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.tapwing.keyboard.ime.SensitiveEditorGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveEditorGuardTest {

    @Test
    fun detectsPasswordsNoPersonalizedLearningCreditCardsAndOtpFields() {
        assertTrue(
            SensitiveEditorGuard.isSensitiveEditor(
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                imeOptions = 0
            )
        )
        assertTrue(
            SensitiveEditorGuard.isSensitiveEditor(
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
                imeOptions = 0
            )
        )
        assertTrue(
            SensitiveEditorGuard.isSensitiveEditor(
                inputType = InputType.TYPE_CLASS_TEXT,
                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            )
        )
        assertTrue(
            SensitiveEditorGuard.isSensitiveEditor(
                inputType = InputType.TYPE_CLASS_NUMBER,
                imeOptions = 0,
                autofillHints = arrayOf("creditCardSecurityCode")
            )
        )
        assertTrue(
            SensitiveEditorGuard.isSensitiveEditor(
                inputType = InputType.TYPE_CLASS_NUMBER,
                imeOptions = 0,
                hint = "Einmalpasswort / TAN"
            )
        )
        assertTrue(
            SensitiveEditorGuard.isSensitiveEditor(
                inputType = InputType.TYPE_CLASS_TEXT,
                imeOptions = 0,
                fieldName = "smsOtpCode"
            )
        )
    }

    @Test
    fun allowsOrdinaryTextAndEmailEditors() {
        assertFalse(
            SensitiveEditorGuard.isSensitiveEditor(
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                imeOptions = 0,
                fieldName = "email",
                hint = "E-Mail-Adresse",
                autofillHints = arrayOf("emailAddress")
            )
        )
    }

    @Test
    fun blocksSensitiveOrOtpClipboardEntriesFromPersistence() {
        assertFalse(SensitiveEditorGuard.shouldPersistClipboardEntry(isMarkedSensitive = true, isVerificationCode = false))
        assertFalse(SensitiveEditorGuard.shouldPersistClipboardEntry(isMarkedSensitive = false, isVerificationCode = true))
        assertFalse(SensitiveEditorGuard.shouldPersistClipboardEntry(isMarkedSensitive = true, isVerificationCode = true))
        assertTrue(SensitiveEditorGuard.shouldPersistClipboardEntry(isMarkedSensitive = false, isVerificationCode = false))
    }

    @Test
    fun detectsSensitiveClipboardSecretsCardsIbansAndJwts() {
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("4532 1488 0343 6467"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("DE89370400440532013000"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("IBAN: DE89 3704 0044 0532 0130 00"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTYifQ.sig123456"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("sk-proj-1234567890abcdef123456"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("sk_live_1234567890abcdef"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("AIzaSyD1234567890abcdefghijklmno"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("ghp_1234567890abcdef1234567890abcdef1234"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("xoxb-1234567890-1234567890-abcdef"))

        assertFalse(SensitiveEditorGuard.isSensitiveClipboardText("4532 1488 0343 6468")) // invalid Luhn
        assertFalse(SensitiveEditorGuard.isSensitiveClipboardText("DE00 3704 0044 0532 0130 00")) // invalid IBAN checksum
        assertFalse(SensitiveEditorGuard.isSensitiveClipboardText("Bestellung #12345678901234 abgeschlossen"))
        assertFalse(SensitiveEditorGuard.shouldPersistClipboardEntry(false, false, "sk_live_1234567890abcdef"))
        assertTrue(SensitiveEditorGuard.shouldPersistClipboardEntry(false, false, "Hallo Tapwing"))
    }
}
