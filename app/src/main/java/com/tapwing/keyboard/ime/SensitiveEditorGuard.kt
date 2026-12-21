// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo

/**
 * Central privacy guard for all IME learning, suggestion, AI writing, dictation,
 * statistics, Smart Fill, and clipboard paths.
 */
object SensitiveEditorGuard {

    private val CAMEL_CASE_REGEX = Regex("([a-z])([A-Z])")
    private val SEPARATORS_REGEX = Regex("[^\\p{L}\\p{N}]+")

    private val API_KEY_REGEX = Regex(
        """(?<![A-Za-z0-9_-])(?:sk-(?:proj-|ant-)?[A-Za-z0-9_-]{12,}|(?:sk|pk|rk)_live_[A-Za-z0-9]{12,}|sk_test_[A-Za-z0-9]{12,}|AIza[0-9A-Za-z_-]{20,}|(?:ghp|gho|ghs|ghr)_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|glpat-[A-Za-z0-9_-]{16,}|gsk_[A-Za-z0-9]{20,}|hf_[A-Za-z0-9]{20,}|AKIA[0-9A-Z]{16}|xox[bpa]-[0-9A-Za-z-]{16,})(?![A-Za-z0-9_-])"""
    )
    private val PEM_KEY_REGEX = Regex("""-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----""")
    private val BEARER_TOKEN_REGEX = Regex("""(?i)\bBearer\s+[A-Za-z0-9._~+/=-]{20,}""")
    private val BASIC_AUTH_URL_REGEX = Regex("""https?://[^\s:@/]+:[^\s@/]+@[^\s/]+""")
    private val PASSWORD_KV_REGEX = Regex(
        """(?iu)(?<![\p{L}\d])(?:password|passwort|kennwort|pwd|mot de passe|mdp|contraseña|contrasena|senha|wachtwoord|hasło|haslo|şifre|sifre|parola|пароль|كلمة المرور|كلمة السر|κωδικός|κωδικος)\s*[:=]\s*\S{4,}"""
    )
    private val JWT_REGEX = Regex(
        """(?<![A-Za-z0-9_-])eyJ[A-Za-z0-9_-]{6,}\.[A-Za-z0-9_-]{6,}\.[A-Za-z0-9_-]{6,}(?![A-Za-z0-9_-])"""
    )
    private val IBAN_CANDIDATE_REGEX = Regex(
        """(?<![A-Za-z0-9])[A-Z]{2}[0-9]{2}(?:[ -]?[A-Z0-9]{2,4}){2,8}(?![A-Za-z0-9])"""
    )
    private val CARD_CANDIDATE_REGEX = Regex(
        """(?<!\d)(?:\d[ -]?){12,18}\d(?!\d)"""
    )

    private val SENSITIVE_AUTOFILL_HINTS = setOf(
        "password",
        "newpassword",
        "currentpassword",
        "creditcardnumber",
        "creditcardsecuritycode",
        "creditcardexpirationdate",
        "creditcardexpirationmonth",
        "creditcardexpirationyear",
        "creditcardexpirationday",
        "smsotpcode",
        "2faappotpcode",
        "emailotpcode",
        "onetimecode",
        "otp",
        "pin",
        "cvv",
        "cvc",
        "iban",
        "bic",
        "swift",
        "securitycode"
    )

    private val SENSITIVE_FIELD_TOKENS = setOf(
        // EN / DE
        "password", "passwort", "kennwort", "passcode", "geheimzahl", "kontonummer",
        "cvv", "cvc", "iban", "bic", "swift", "otp", "tan", "2fa", "mfa", "totp",
        "seed", "mnemonic", "pincode", "pinnummer",
        // FR / ES / IT / PT / NL / PL / TR
        "mdp", "motdepasse", "contraseña", "contrasena", "senha", "wachtwoord",
        "hasło", "haslo", "şifre", "sifre", "parola",
        // RU / UK / EL
        "пароль", "пин", "пинкод", "пін", "пінкод",
        "κωδικός", "κωδικος", "συνθηματικό", "συνθηματικο"
    )

    private val SENSITIVE_PHRASES = setOf(
        // EN / DE
        "confirm password", "new password", "current password",
        "passwort bestätigen", "neues passwort", "aktuelles passwort",
        "credit card", "kreditkarte", "kartennummer", "sicherheitscode",
        "verification code", "bestätigungscode", "einmalpasswort", "one time code",
        "pin code", "enter pin", "your pin", "sim pin", "card pin", "atm pin",
        "pin eingeben", "pin nummer", "seed phrase", "recovery phrase", "secret key",
        // FR / ES / IT / PT / NL / PL / TR
        "mot de passe", "code pin", "numéro de carte", "numero de carte",
        "code de vérification", "code de sécurité",
        "clave de acceso", "código pin", "codigo pin", "tarjeta de crédito", "tarjeta de credito",
        "código de verificación", "codigo de verificacion",
        "parola chiave", "parola segreta", "codice pin", "carta di credito", "codice di verifica",
        "cartão de crédito", "cartao de credito", "código de verificação", "codigo de verificacao",
        "wachtwoord bevestigen", "beveiligingscode", "verificatiecode", "creditcardnummer",
        "kod pin", "numer karty", "hasło dostępu", "kod weryfikacyjny",
        "kredi kartı", "kredi karti", "doğrulama kodu", "dogrulama kodu", "güvenlik kodu",
        // RU / UK / AR / EL
        "код подтверждения", "номер карты", "кредитная карта", "одноразовый пароль",
        "код підтвердження", "номер картки", "кредитна картка", "одноразовий пароль",
        "كلمة المرور", "كلمة السر", "رمز التحقق", "رقم البطاقة", "بطاقة الائتمان",
        "رمز الأمان", "الرمز السري",
        "κωδικός πρόσβασης", "κωδικός επαλήθευσης", "αριθμός κάρτας", "πιστωτική κάρτα"
    )

    private val PIN_ACTION_PHRASES = setOf(
        "pin a ", "pin this", "pin to ", "pin message", "pin post", "pin chat", "pin note", "pin item"
    )

    fun isSensitiveEditor(info: EditorInfo?): Boolean {
        if (info == null) return true
        val extraHints = info.extras?.getStringArray("autofillHints")
            ?: info.extras?.getString("autofillHints")?.let { arrayOf(it) }
        val combinedFieldName = listOfNotNull(
            info.fieldName?.takeIf { it.isNotBlank() },
            info.privateImeOptions?.takeIf { it.isNotBlank() }
        ).joinToString(" ").ifBlank { null }
        return isSensitiveEditor(
            inputType = info.inputType,
            imeOptions = info.imeOptions,
            fieldName = combinedFieldName,
            hint = info.hintText,
            label = info.label,
            autofillHints = extraHints
        )
    }

    internal fun isSensitiveEditor(
        inputType: Int,
        imeOptions: Int,
        fieldName: String? = null,
        hint: CharSequence? = null,
        autofillHints: Array<String>? = null,
        label: CharSequence? = null
    ): Boolean {
        if ((imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) return true

        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        if (inputClass == InputType.TYPE_CLASS_NUMBER &&
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        ) {
            return true
        }
        if (inputClass == InputType.TYPE_CLASS_TEXT && (
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                )
        ) {
            return true
        }

        if (autofillHints != null) {
            for (raw in autofillHints) {
                val compacted = normalizeCompact(raw)
                if (compacted in SENSITIVE_AUTOFILL_HINTS) return true
            }
        }

        val normalizedField = normalizeWords(fieldName)
        val normalizedHint = normalizeWords(hint?.toString())
        val normalizedLabel = normalizeWords(label?.toString())
        val fieldTokens = if (normalizedField.isEmpty()) emptyList() else normalizedField.split(' ')
        val hintTokens = if (normalizedHint.isEmpty()) emptyList() else normalizedHint.split(' ')
        val labelTokens = if (normalizedLabel.isEmpty()) emptyList() else normalizedLabel.split(' ')

        if (fieldTokens.any { it in SENSITIVE_FIELD_TOKENS } ||
            hintTokens.any { it in SENSITIVE_FIELD_TOKENS } ||
            labelTokens.any { it in SENSITIVE_FIELD_TOKENS }
        ) {
            return true
        }

        // Word-boundary PIN check that distinguishes numeric/field PIN inputs from UI verbs like "Pin a message".
        val hasPinWord = ("pin" in fieldTokens) || ("pin" in hintTokens) || ("pin" in labelTokens)
        if (hasPinWord) {
            val isPinActionVerb = PIN_ACTION_PHRASES.any { it in normalizedHint || it in normalizedLabel }
            if (inputClass == InputType.TYPE_CLASS_NUMBER || ("pin" in fieldTokens) || !isPinActionVerb) {
                return true
            }
        }

        if (SENSITIVE_PHRASES.any {
                it in normalizedField || it in normalizedHint || it in normalizedLabel
            }
        ) {
            return true
        }

        return false
    }

    fun isSensitiveClipboardText(text: String): Boolean {
        if (text.isBlank()) return false
        val trimmed = text.trim()
        if (API_KEY_REGEX.containsMatchIn(trimmed)) return true
        if (PEM_KEY_REGEX.containsMatchIn(trimmed)) return true
        if (BEARER_TOKEN_REGEX.containsMatchIn(trimmed)) return true
        if (BASIC_AUTH_URL_REGEX.containsMatchIn(trimmed)) return true
        if (PASSWORD_KV_REGEX.containsMatchIn(trimmed)) return true
        if (JWT_REGEX.containsMatchIn(trimmed)) return true
        if (containsValidIban(trimmed)) return true
        if (containsLuhnCardNumber(trimmed)) return true
        return false
    }

    /**
     * Sensitive clips (`EXTRA_IS_SENSITIVE`), one-time verification codes (OTP/2FA),
     * payment cards, IBANs, JWTs, and API keys must never be saved to persistent clipboard history.
     */
    fun shouldPersistClipboardEntry(
        isMarkedSensitive: Boolean,
        isVerificationCode: Boolean
    ): Boolean = !isMarkedSensitive && !isVerificationCode

    fun shouldPersistClipboardEntry(
        isMarkedSensitive: Boolean,
        isVerificationCode: Boolean,
        text: String
    ): Boolean = !isMarkedSensitive && !isVerificationCode && !isSensitiveClipboardText(text)

    private fun containsLuhnCardNumber(text: String): Boolean {
        return CARD_CANDIDATE_REGEX.findAll(text).any { match ->
            val digits = match.value.filter { it.isDigit() }
            digits.length in 13..19 &&
                digits.toSet().size > 1 &&
                hasKnownCardIinPrefix(digits) &&
                passesLuhn(digits)
        }
    }

    internal fun hasKnownCardIinPrefix(digits: String): Boolean {
        val len = digits.length
        if (len !in 13..19) return false
        val p2 = digits.substring(0, 2).toIntOrNull() ?: return false
        val p3 = digits.substring(0, 3).toIntOrNull() ?: return false
        val p4 = digits.substring(0, 4).toIntOrNull() ?: return false
        return when {
            // Visa: 4xxx (13, 16, or 19 digits)
            digits[0] == '4' -> len == 13 || len == 16 || len == 19
            // Mastercard: 51-55 or 2221-2720 (16 digits)
            p2 in 51..55 || p4 in 2221..2720 -> len == 16
            // American Express: 34 or 37 (15 digits)
            p2 == 34 || p2 == 37 -> len == 15
            // Discover: 6011, 65, 644-649 (16 or 19 digits)
            p4 == 6011 || p2 == 65 || p3 in 644..649 -> len == 16 || len == 19
            // Diners Club: 300-305, 36, 38, 39 (14 or 16 digits)
            p3 in 300..305 || p2 == 36 || p2 == 38 || p2 == 39 -> len == 14 || len == 16
            // JCB: 3528-3589 (16 digits; avoids 15-digit IMEIs starting with 35)
            p4 in 3528..3589 -> len == 16
            // UnionPay: 62 (16-19 digits)
            p2 == 62 -> len in 16..19
            // Maestro: 50, 56-58, 63, 67 (13-19 digits)
            p2 == 50 || p2 in 56..58 || p2 == 63 || p2 == 67 -> len in 13..19
            else -> false
        }
    }

    private fun passesLuhn(digits: String): Boolean {
        var sum = 0
        var doubleNext = false
        for (i in digits.length - 1 downTo 0) {
            var d = digits[i] - '0'
            if (doubleNext) {
                d *= 2
                if (d > 9) d -= 9
            }
            sum += d
            doubleNext = !doubleNext
        }
        return sum % 10 == 0
    }

    private fun containsValidIban(text: String): Boolean {
        return IBAN_CANDIDATE_REGEX.findAll(text.uppercase()).any { match ->
            val compact = match.value.filter { it.isLetterOrDigit() }
            compact.length in 15..34 && ibanMod97(compact) == 1
        }
    }

    private fun ibanMod97(iban: String): Int {
        val rearranged = iban.substring(4) + iban.substring(0, 4)
        var remainder = 0
        for (ch in rearranged) {
            if (ch in '0'..'9') {
                remainder = (remainder * 10 + (ch - '0')) % 97
            } else if (ch in 'A'..'Z') {
                val value = ch - 'A' + 10
                remainder = (remainder * 100 + value) % 97
            } else {
                return -1
            }
        }
        return remainder
    }

    private fun normalizeWords(value: String?): String = value.orEmpty()
        .replace(CAMEL_CASE_REGEX, "$1 $2")
        .lowercase()
        .replace(SEPARATORS_REGEX, " ")
        .trim()

    private fun normalizeCompact(value: String?): String = value.orEmpty()
        .lowercase()
        .replace(SEPARATORS_REGEX, "")
}
