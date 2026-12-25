// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import com.tapwing.keyboard.data.KeyboardLocales

internal enum class UndoLabelKind {
    RESTORE_SELECTION,
    RESTORE_SWIPED_WORD,
    UNDO_SWIPE,
    UNDO_SUGGESTION,
    UNDO_AUTOCORRECT,
    RESTORE_CHARS,
    RESTORE_WORDS
}

/**
 * Pure multilingual undo-banner label formatter covering all 13 base keyboard languages
 * (15 typing locales including de_CH and en_GB).
 */
internal object UndoLabels {

    fun format(
        locale: String,
        kind: UndoLabelKind,
        count: Int = 1,
        detail: String = ""
    ): String {
        val base = KeyboardLocales.baseLang(locale)
        val n = count.coerceAtLeast(1)
        return when (kind) {
            UndoLabelKind.RESTORE_SELECTION -> when (base) {
                "de" -> "Auswahl wiederherstellen"
                "fr" -> "Rétablir la sélection"
                "es" -> "Restaurar selección"
                "it" -> "Ripristina selezione"
                "pt" -> "Restaurar seleção"
                "nl" -> "Selectie herstellen"
                "pl" -> "Przywróć zaznaczenie"
                "tr" -> "Seçimi geri al"
                "ru" -> "Вернуть выделение"
                "uk" -> "Повернути виділення"
                "ar" -> "استعادة التحديد"
                "he" -> "שחזור בחירה"
                "fa" -> "بازیابی انتخاب"
                "el" -> "Επαναφορά επιλογής"
                else -> "Restore selection"
            }
            UndoLabelKind.RESTORE_SWIPED_WORD -> when (base) {
                "de" -> "Wischwort wiederherstellen"
                "fr" -> "Rétablir le mot glissé"
                "es" -> "Restaurar palabra deslizada"
                "it" -> "Ripristina parola trascinata"
                "pt" -> "Restaurar palavra deslizada"
                "nl" -> "Geveegd woord herstellen"
                "pl" -> "Przywróć przesunięte słowo"
                "tr" -> "Kaydırılan kelimeyi geri al"
                "ru" -> "Вернуть слово"
                "uk" -> "Повернути слово"
                "ar" -> "استعادة الكلمة الممسوحة"
                "he" -> "שחזור מילה שהוחלקה"
                "fa" -> "بازیابی کلمه کشیده‌شده"
                "el" -> "Επαναφορά λέξης"
                else -> "Restore swiped word"
            }
            UndoLabelKind.UNDO_SWIPE -> when (base) {
                "de" -> "Wischwort rückgängig"
                "fr" -> "Annuler le glissement"
                "es" -> "Deshacer deslizamiento"
                "it" -> "Annulla scorrimento"
                "pt" -> "Desfazer deslizamento"
                "nl" -> "Vegen ongedaan maken"
                "pl" -> "Cofnij przesunięcie"
                "tr" -> "Kaydırmayı geri al"
                "ru" -> "Отменить ввод жестом"
                "uk" -> "Скасувати жест"
                "ar" -> "تراجع عن السحب"
                "he" -> "ביטול החלקה"
                "fa" -> "واگرد کشیدن"
                "el" -> "Αναίρεση ολίσθησης"
                else -> "Undo swipe"
            }
            UndoLabelKind.UNDO_SUGGESTION -> when (base) {
                "de" -> "Vorschlag rückgängig"
                "fr" -> "Annuler la suggestion"
                "es" -> "Deshacer sugerencia"
                "it" -> "Annulla suggerimento"
                "pt" -> "Desfazer sugestão"
                "nl" -> "Suggestie ongedaan maken"
                "pl" -> "Cofnij sugestię"
                "tr" -> "Öneriyi geri al"
                "ru" -> "Отменить подсказку"
                "uk" -> "Скасувати підказку"
                "ar" -> "تراجع عن الاقتراح"
                "he" -> "ביטול הצעה"
                "fa" -> "واگرد پیشنهاد"
                "el" -> "Αναίρεση πρότασης"
                else -> "Undo suggestion"
            }
            UndoLabelKind.UNDO_AUTOCORRECT -> when (base) {
                "de" -> "Rückgängig: $detail"
                "fr" -> "Annuler : $detail"
                "es" -> "Deshacer: $detail"
                "it" -> "Annulla: $detail"
                "pt" -> "Desfazer: $detail"
                "nl" -> "Ongedaan maken: $detail"
                "pl" -> "Cofnij: $detail"
                "tr" -> "Geri al: $detail"
                "ru" -> "Отменить: $detail"
                "uk" -> "Скасувати: $detail"
                "ar" -> "تراجع: $detail"
                "he" -> "ביטול: $detail"
                "fa" -> "واگرد: $detail"
                "el" -> "Αναίρεση: $detail"
                else -> "Undo: $detail"
            }
            UndoLabelKind.RESTORE_CHARS -> when (base) {
                "de" -> if (n == 1) "Zeichen wiederherstellen" else "$n Zeichen wiederherstellen"
                "fr" -> if (n == 1) "Rétablir le caractère" else "Rétablir $n caractères"
                "es" -> if (n == 1) "Restaurar carácter" else "Restaurar $n caracteres"
                "it" -> if (n == 1) "Ripristina carattere" else "Ripristina $n caratteri"
                "pt" -> if (n == 1) "Restaurar caractere" else "Restaurar $n caracteres"
                "nl" -> if (n == 1) "Teken herstellen" else "$n tekens herstellen"
                "pl" -> if (n == 1) "Przywróć znak" else "Przywróć znaki ($n)"
                "tr" -> if (n == 1) "Karakteri geri al" else "$n karakteri geri al"
                "ru" -> if (n == 1) "Вернуть символ" else "Вернуть символы ($n)"
                "uk" -> if (n == 1) "Повернути символ" else "Повернути символи ($n)"
                "ar" -> if (n == 1) "استعادة حرف" else "استعادة $n أحرف"
                "he" -> if (n == 1) "שחזור תו" else "שחזור $n תווים"
                "fa" -> if (n == 1) "بازیابی نویسه" else "بازیابی $n نویسه"
                "el" -> if (n == 1) "Επαναφορά χαρακτήρα" else "Επαναφορά $n χαρακτήρων"
                else -> if (n == 1) "Restore character" else "Restore $n characters"
            }
            UndoLabelKind.RESTORE_WORDS -> when (base) {
                "de" -> if (n == 1) "Wort wiederherstellen" else "$n Wörter wiederherstellen"
                "fr" -> if (n == 1) "Rétablir le mot" else "Rétablir $n mots"
                "es" -> if (n == 1) "Restaurar palabra" else "Restaurar $n palabras"
                "it" -> if (n == 1) "Ripristina parola" else "Ripristina $n parole"
                "pt" -> if (n == 1) "Restaurar palavra" else "Restaurar $n palavras"
                "nl" -> if (n == 1) "Woord herstellen" else "$n woorden herstellen"
                "pl" -> if (n == 1) "Przywróć słowo" else "Przywróć słowa ($n)"
                "tr" -> if (n == 1) "Kelimeyi geri al" else "$n kelimeyi geri al"
                "ru" -> if (n == 1) "Вернуть слово" else "Вернуть слова ($n)"
                "uk" -> if (n == 1) "Повернути слово" else "Повернути слова ($n)"
                "ar" -> if (n == 1) "استعادة كلمة" else "استعادة $n كلمات"
                "he" -> if (n == 1) "שחזור מילה" else "שחזור $n מילים"
                "fa" -> if (n == 1) "بازیابی کلمه" else "بازیابی $n کلمه"
                "el" -> if (n == 1) "Επαναφορά λέξης" else "Επαναφορά $n λέξεων"
                else -> if (n == 1) "Restore word" else "Restore $n words"
            }
        }
    }
}
