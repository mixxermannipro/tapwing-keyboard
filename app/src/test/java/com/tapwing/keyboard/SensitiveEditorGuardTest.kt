// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.tapwing.keyboard.ime.SensitiveEditorGuard
import org.junit.Assert.assertEquals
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
        // Visible-password and web-password fields must be just as sensitive.
        assertTrue(
            SensitiveEditorGuard.isSensitiveEditor(
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                imeOptions = 0
            )
        )
        assertTrue(
            SensitiveEditorGuard.isSensitiveEditor(
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
                imeOptions = 0
            )
        )
        // OTP autofill hint (Android AUTOFILL_HINT_ONE_TIME_CODE) is sensitive
        // even on a plain text input type.
        assertTrue(
            SensitiveEditorGuard.isSensitiveEditor(
                inputType = InputType.TYPE_CLASS_TEXT,
                imeOptions = 0,
                autofillHints = arrayOf("oneTimeCode")
            )
        )
        assertFalse(
            SensitiveEditorGuard.isSensitiveEditor(
                inputType = InputType.TYPE_CLASS_TEXT,
                imeOptions = 0,
                hint = "Nachricht schreiben"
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
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("4111 1111 1111 1111"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("DE89370400440532013000"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("IBAN: DE89 3704 0044 0532 0130 00"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTYifQ.sig123456"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("sk-proj-1234567890abcdef123456"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("sk_live_1234567890abcdef"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("AIzaSyD1234567890abcdefghijklmno"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("ghp_1234567890abcdef1234567890abcdef1234"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("xoxb-1234567890-1234567890-abcdef"))

        assertFalse(SensitiveEditorGuard.isSensitiveClipboardText("4111 1111 1111 1112")) // invalid Luhn
        assertFalse(SensitiveEditorGuard.isSensitiveClipboardText("DE00 3704 0044 0532 0130 00")) // invalid IBAN checksum
        assertFalse(SensitiveEditorGuard.isSensitiveClipboardText("Bestellung #12345678901234 abgeschlossen"))
        assertFalse(SensitiveEditorGuard.shouldPersistClipboardEntry(false, false, "sk_live_1234567890abcdef"))
        assertTrue(SensitiveEditorGuard.shouldPersistClipboardEntry(false, false, "Hallo Tapwing"))
    }

    @Test
    fun detectsMultilingualPasswordsAndCryptoKeywordsWithoutPinFalsePositives() {
        val textType = InputType.TYPE_CLASS_TEXT
        assertTrue(SensitiveEditorGuard.isSensitiveEditor(textType, 0, hint = "Mot de passe"))
        assertTrue(SensitiveEditorGuard.isSensitiveEditor(textType, 0, hint = "Contraseña"))
        assertTrue(SensitiveEditorGuard.isSensitiveEditor(textType, 0, hint = "Senha"))
        assertTrue(SensitiveEditorGuard.isSensitiveEditor(textType, 0, hint = "Wachtwoord"))
        assertTrue(SensitiveEditorGuard.isSensitiveEditor(textType, 0, hint = "Hasło"))
        assertTrue(SensitiveEditorGuard.isSensitiveEditor(textType, 0, hint = "Şifre"))
        assertTrue(SensitiveEditorGuard.isSensitiveEditor(textType, 0, hint = "Parola"))
        assertTrue(SensitiveEditorGuard.isSensitiveEditor(textType, 0, hint = "Seed phrase"))
        assertTrue(SensitiveEditorGuard.isSensitiveEditor(textType, 0, fieldName = "totp_code"))
        assertTrue(SensitiveEditorGuard.isSensitiveEditor(textType, 0, label = "BIC / SWIFT"))

        // "Pin a message" must NOT trigger private mode false positive
        assertFalse(SensitiveEditorGuard.isSensitiveEditor(textType, 0, hint = "Pin a message"))
        assertFalse(SensitiveEditorGuard.isSensitiveEditor(InputType.TYPE_NULL, 0, hint = "Search"))
        // Numeric PIN or explicit PIN code prompt MUST still trigger
        assertTrue(SensitiveEditorGuard.isSensitiveEditor(InputType.TYPE_CLASS_NUMBER, 0, hint = "PIN"))
        assertTrue(SensitiveEditorGuard.isSensitiveEditor(textType, 0, hint = "PIN eingeben"))
    }

    @Test
    fun luhnCheckRequiresKnownCardIinPrefixToAvoidTrackingAndEanFalsePositives() {
        // Known card issuers with valid Luhn checksum MUST still be blocked
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("4111 1111 1111 1111")) // Visa
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("5500 0000 0000 0004")) // Mastercard
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("3782 822463 10005"))   // Amex (15 digits)

        // Valid-Luhn non-card identifiers (15-digit IMEI starting with 86, 16-digit tracking starting with 12) MUST be allowed
        assertFalse(SensitiveEditorGuard.isSensitiveClipboardText("IMEI 867530912345674"))
        assertFalse(SensitiveEditorGuard.isSensitiveClipboardText("Sendungsnummer 1234567890123452"))
    }

    @Test
    fun detectsExtendedSecretTokenFormatsAndNaturalOtpPhrasings() {
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("gsk_12345678901234567890abcd"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("gho_12345678901234567890abcd"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("github_pat_12345678901234567890abcd"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("glpat-1234567890abcdef"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("AKIAIOSFODNN7EXAMPLE"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("xoxp-123456789012-abcdef"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("Bearer abcdef1234567890abcdef1234567890"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("https://admin:secretpass@example.com/api"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("passwort: MySecretValue1"))
        assertTrue(SensitiveEditorGuard.isSensitiveClipboardText("-----BEGIN OPENSSH PRIVATE KEY-----"))

        assertEquals("482910", com.tapwing.keyboard.dictionary.SuggestionEngine.extractOtpFromClipboard("Dein Code ist 482910"))
        assertEquals("738291", com.tapwing.keyboard.dictionary.SuggestionEngine.extractOtpFromClipboard("Your code is 738291"))
        assertEquals("12345678", com.tapwing.keyboard.dictionary.SuggestionEngine.extractOtpFromClipboard("MFA 1234 5678"))
        assertEquals("4829", com.tapwing.keyboard.dictionary.SuggestionEngine.extractOtpFromClipboard("PIN: 4829"))
        assertEquals(null, com.tapwing.keyboard.dictionary.SuggestionEngine.extractOtpFromClipboard("2026"))
        assertEquals(null, com.tapwing.keyboard.dictionary.SuggestionEngine.extractOtpFromClipboard("10115"))
    }
}
