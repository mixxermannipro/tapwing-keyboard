// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.data.SmartFieldType
import com.tapwing.keyboard.ime.SmartFieldDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmartFillConversationalCuesTest {

    private fun type(input: String) = SmartFieldDetector.detectConversationalIntent(input)?.fieldType

    @Test
    fun frenchCues() {
        assertEquals(SmartFieldType.EMAIL, type("Mon e-mail est "))
        assertEquals(SmartFieldType.PHONE, type("Mon numéro de téléphone est "))
        assertEquals(SmartFieldType.FULL_NAME, type("Je m'appelle "))
        assertEquals(SmartFieldType.STREET_ADDRESS, type("Mon adresse est "))
        assertEquals(SmartFieldType.CITY, type("J'habite à "))
        assertEquals(SmartFieldType.BIRTHDATE, type("Ma date de naissance est "))
        assertEquals(SmartFieldType.AGE, type("Mon âge est "))
        assertEquals(SmartFieldType.FULL_NAME, type("Cordialement\n"))
    }

    @Test
    fun spanishItalianPortugueseCues() {
        assertEquals(SmartFieldType.EMAIL, type("Mi correo es "))
        assertEquals(SmartFieldType.PHONE, type("Mi número de teléfono es "))
        assertEquals(SmartFieldType.FULL_NAME, type("Me llamo "))
        assertEquals(SmartFieldType.EMAIL, type("La mia email è "))
        assertEquals(SmartFieldType.PHONE, type("Il mio numero è "))
        assertEquals(SmartFieldType.FULL_NAME, type("Mi chiamo "))
        assertEquals(SmartFieldType.EMAIL, type("Meu e-mail é "))
        assertEquals(SmartFieldType.PHONE, type("Meu número é "))
        assertEquals(SmartFieldType.FULL_NAME, type("Me chamo "))
        assertEquals(SmartFieldType.STREET_ADDRESS, type("Meu endereço é "))
    }

    @Test
    fun dutchPolishTurkishCues() {
        assertEquals(SmartFieldType.EMAIL, type("Mijn e-mail is "))
        assertEquals(SmartFieldType.PHONE, type("Mijn telefoonnummer is "))
        assertEquals(SmartFieldType.FULL_NAME, type("Ik heet "))
        assertEquals(SmartFieldType.STREET_ADDRESS, type("Mijn adres is "))
        assertEquals(SmartFieldType.CITY, type("Ik woon in "))
        assertEquals(SmartFieldType.EMAIL, type("Mój adres e-mail to "))
        assertEquals(SmartFieldType.PHONE, type("Mój numer telefonu to "))
        assertEquals(SmartFieldType.FULL_NAME, type("Nazywam się "))
        assertEquals(SmartFieldType.BIRTHDATE, type("Data urodzenia: "))
        assertEquals(SmartFieldType.EMAIL, type("E-postam: "))
        assertEquals(SmartFieldType.PHONE, type("Telefon numaram "))
        assertEquals(SmartFieldType.FULL_NAME, type("Benim adım "))
        assertEquals(SmartFieldType.FULL_NAME, type("Met vriendelijke groeten\n"))
    }

    @Test
    fun partialValueAfterCueIsCaptured() {
        val intent = SmartFieldDetector.detectConversationalIntent("Mon e-mail est manuel@")
        assertEquals(SmartFieldType.EMAIL, intent?.fieldType)
        assertEquals("manuel@", intent?.partialTyped)
    }

    @Test
    fun unrelatedTextStillReturnsNull() {
        assertNull(type("Ich gehe heute einkaufen "))
        assertNull(type("Just a normal sentence "))
    }
}
