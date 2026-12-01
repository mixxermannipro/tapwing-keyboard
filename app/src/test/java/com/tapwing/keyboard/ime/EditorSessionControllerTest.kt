// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.tapwing.keyboard.data.SmartFieldType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorSessionControllerTest {

    @Test
    fun classifiesNormalTextPasswordEmailAndUrlFieldsAccurately() {
        val controller = EditorSessionController()

        controller.updateFromRaw(
            packageName = "com.example.chat",
            inputType = InputType.TYPE_CLASS_TEXT,
            imeOptions = EditorInfo.IME_ACTION_SEND
        )
        assertFalse(controller.snapshot.privateEditor)
        assertTrue(controller.snapshot.languageToolsAllowed)
        assertTrue(controller.snapshot.interactiveTypingAllowed)
        assertEquals(1L, controller.snapshot.generation)

        // Password field must be marked private and disable learning & smart fill
        controller.updateFromRaw(
            packageName = "com.example.bank",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            imeOptions = EditorInfo.IME_ACTION_DONE
        )
        assertTrue(controller.snapshot.privateEditor)
        assertFalse(controller.snapshot.languageToolsAllowed)
        assertFalse(controller.snapshot.interactiveTypingAllowed)
        assertEquals(SmartFieldType.NONE, controller.snapshot.smartFieldType)
        assertEquals(2L, controller.snapshot.generation)

        // NO_PERSONALIZED_LEARNING disables learning even on normal text fields
        controller.updateFromRaw(
            packageName = "com.example.browser",
            inputType = InputType.TYPE_CLASS_TEXT,
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        )
        assertTrue(controller.snapshot.privateEditor)
        assertFalse(controller.snapshot.languageToolsAllowed)

        // URL field allows interactive typing (suggestions/voice) without learning
        controller.updateFromRaw(
            packageName = "com.android.chrome",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            imeOptions = EditorInfo.IME_ACTION_GO
        )
        assertTrue(controller.snapshot.isUrlField)
        assertTrue(controller.snapshot.interactiveTypingAllowed)
        assertFalse(controller.snapshot.languageToolsAllowed)

        // Email field is detected cleanly
        controller.updateFromRaw(
            packageName = "com.example.mail",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            imeOptions = EditorInfo.IME_ACTION_NEXT
        )
        assertTrue(controller.snapshot.isEmailField)
    }

    @Test
    fun resetIncrementsGenerationAndRestoresPrivateDefault() {
        val controller = EditorSessionController()
        controller.updateFromRaw("com.example.app", InputType.TYPE_CLASS_TEXT, 0)
        val genBefore = controller.snapshot.generation
        controller.reset()
        assertEquals(genBefore + 1L, controller.snapshot.generation)
        assertTrue(controller.snapshot.privateEditor)
    }
}
